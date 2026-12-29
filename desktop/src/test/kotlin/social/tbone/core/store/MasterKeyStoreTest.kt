package social.tbone.core.store

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions

/**
 * Master key backends (roadmap F2). The file backend must behave exactly as
 * the pre-keyring code did (existing tests cover the consumers); the Secret
 * Service backend is exercised only where a session keyring answers, and
 * skips cleanly everywhere else (CI, containers).
 */
class MasterKeyStoreTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun fileStoreRoundTripsAcrossInstances() {
        val dir = tmp.newFolder("data")
        val first = FileMasterKeyStore(dir).loadOrCreate()
        assertEquals(32, first.size)
        assertTrue(FileMasterKeyStore(dir).exists())
        val second = FileMasterKeyStore(dir).loadOrCreate()
        assertArrayEquals(first, second)
        assertArrayEquals(first, FileMasterKeyStore(dir).loadExistingOrNull())
    }

    @Test
    fun fileStoreIs0600WherePosixAvailable() {
        val dir = tmp.newFolder("data")
        FileMasterKeyStore(dir).loadOrCreate()
        val perms = runCatching {
            Files.getPosixFilePermissions(File(dir, "storage.key").toPath())
        }.getOrNull()
        assumeTrue("POSIX permissions unavailable on this filesystem", perms != null)
        assertEquals(PosixFilePermissions.fromString("rw-------"), perms)
    }

    @Test
    fun selectionKeepsFileBackendForExistingInstalls() {
        val dir = tmp.newFolder("data")
        FileMasterKeyStore(dir).loadOrCreate() // simulate a pre-keyring install
        // Even with a keyring available, existing installs must not switch
        // backends implicitly — that would orphan the encrypted columns.
        assertEquals("file", MasterKeyStores.defaultFor(dir) { true }.id)
        assertEquals("file", MasterKeyStores.defaultFor(dir) { false }.id)
    }

    @Test
    fun selectionUsesKeyringForFreshDirsOnlyWhenAvailable() {
        val fresh = tmp.newFolder("fresh")
        assertEquals("secret-service", MasterKeyStores.defaultFor(fresh) { true }.id)
        assertEquals("file", MasterKeyStores.defaultFor(fresh) { false }.id)
    }

    @Test
    fun describeForReportsTheFileBackendHonestly() {
        val dir = tmp.newFolder("data")
        FileMasterKeyStore(dir).loadOrCreate()
        val label = MasterKeyStores.describeFor(dir) { false }
        assertTrue(label.contains("key file"))
        assertTrue(label.contains("0600"))
    }

    @Test
    fun localCryptoAcrossInstancesSharingAFileStore() {
        val dir = tmp.newFolder("data")
        val dbFile = File(dir, "tbone.db")
        val a = LocalCrypto.forDatabase(dbFile, FileMasterKeyStore(dir))
        val blob = a.encrypt("canary".toByteArray())
        val b = LocalCrypto.forDatabase(dbFile, FileMasterKeyStore(dir))
        assertArrayEquals("canary".toByteArray(), b.decrypt(blob))
    }

    @Test
    fun secretToolCommandsCarryPerDirectoryAttributes() {
        val attr = "/home/user/.config/t-bone-desktop"
        val lookup = SecretServiceMasterKeyStore.lookupCommand(attr)
        assertEquals(listOf("secret-tool", "lookup"), lookup.take(2))
        assertTrue(lookup.contains("service") && lookup.contains("tbone-desktop"))
        assertTrue(lookup.contains("data_dir") && lookup.contains(attr))

        val store = SecretServiceMasterKeyStore.storeCommand(attr)
        assertEquals("store", store[1])
        assertTrue(store.any { it.startsWith("--label=") })

        assertEquals("clear", SecretServiceMasterKeyStore.clearCommand(attr)[1])
    }

    @Test
    fun secretServiceRoundTripWhenAvailable() {
        assumeTrue(
            "needs secret-tool + a session Secret Service (gnome-keyring/KWallet)",
            SecretServiceMasterKeyStore.isAvailable()
        )
        val dir = tmp.newFolder("keyringdata")
        val store = SecretServiceMasterKeyStore(dir)
        try {
            assertFalse(store.exists())
            val created = store.loadOrCreate()
            assertEquals(32, created.size)
            assertTrue(store.exists())
            assertArrayEquals(created, SecretServiceMasterKeyStore(dir).loadOrCreate())
        } finally {
            runCatching { store.clear() }
            assertFalse("clear() must remove the test secret", store.exists())
        }
    }
}
