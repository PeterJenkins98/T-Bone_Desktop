package social.tbone.core.backup

import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import social.tbone.core.store.DesktopDatabase
import social.tbone.core.store.FileMasterKeyStore
import social.tbone.core.store.LocalCrypto
import social.tbone.core.store.NoteKind
import social.tbone.core.store.NotesStore
import java.io.DataOutputStream
import java.io.File

/**
 * Desktop backup repository (F3): export→wipe→import round trip, wrong-
 * passphrase atomicity, and an Android-shaped fixture (attachment record +
 * calendar event present) proving cross-format parsing with honest skips.
 */
class EncryptedBackupRepositoryTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private var db: DesktopDatabase? = null

    @After
    fun tearDown() {
        runCatching { DesktopDatabase.current().close() }
        db = null
    }

    private class Vault(val db: DesktopDatabase, val notes: NotesStore, val repo: EncryptedBackupRepository)

    /** Opens a vault in [dir] (closing any previous singleton first, as PersistenceTest does). */
    private fun openVault(dir: File): Vault {
        runCatching { DesktopDatabase.current().close() }
        val database = DesktopDatabase.open(dir).also { db = it }
        val crypto = LocalCrypto.forDatabase(database.file, FileMasterKeyStore(dir))
        val notes = NotesStore(database, crypto)
        return Vault(database, notes, EncryptedBackupRepository(database, crypto))
    }

    @Test
    fun exportWipeImportRestoresTheVault() = runBlocking {
        val dirA = tmp.newFolder("a")
        val a = openVault(dirA)
        a.notes.load()
        a.notes.createFolder("Field notes")
        val folderId = a.notes.folders.value.single().id
        val note = a.notes.create(NoteKind.NOTE, "Trip plan", "pack the tent", folderId)
        a.notes.save(note.copy(pinned = true))

        val backupFile = File(tmp.root, "vault.tbbackup")
        a.repo.exportTo(backupFile, "correct horse battery staple")
        assertTrue(backupFile.isFile && backupFile.length() > 41)

        // Fresh install, different data dir + different local key.
        val dirB = tmp.newFolder("b")
        val b = openVault(dirB)
        b.notes.load()
        val summary = b.repo.importFrom(backupFile, "correct horse battery staple")
        b.notes.load()

        assertEquals(1, summary.notesRestored)
        assertEquals(1, summary.foldersRestored)
        assertEquals(0, summary.attachmentsSkipped)
        assertEquals(0, summary.calendarEventsSkipped)

        val restored = b.notes.notes.value.single()
        assertEquals(note.id, restored.id)
        assertEquals("Trip plan", restored.title)
        assertEquals("pack the tent", restored.text)
        assertEquals(NoteKind.NOTE, restored.kind)
        assertTrue(restored.pinned)
        assertEquals(folderId, restored.folderId)
        assertEquals("Field notes", b.notes.folders.value.single().name)
    }

    @Test
    fun wrongPassphraseImportFailsAndLeavesVaultUntouched() = runBlocking {
        val dirA = tmp.newFolder("a")
        val a = openVault(dirA)
        a.notes.load()
        a.notes.create(NoteKind.NOTE, "Keep me", "precious body")
        val backupFile = File(tmp.root, "vault.tbbackup")
        a.repo.exportTo(backupFile, "right passphrase")

        try {
            a.repo.importFrom(backupFile, "wrong passphrase")
            fail("wrong passphrase must fail")
        } catch (e: Exception) {
            // GCM authentication failure surfaces as IOException from the stream.
        }
        a.notes.load()
        assertEquals(1, a.notes.notes.value.size)
        assertEquals("precious body", a.notes.notes.value.single().text)
    }

    @Test
    fun androidShapedBackupImportsWithHonestSkips() = runBlocking {
        // Hand-built exactly as upstream writes it: int-prefixed manifest JSON
        // (millis timestamps), then one length-prefixed attachment record.
        val manifestJson = """
            {"formatVersion":1,"notes":[{"id":"note-1","kind":"checklist","text":"- [ ] milk","title":"Groceries","createdAt":1700000000000,"updatedAt":1700000100000,"pinned":true,"sortOrder":2.5,"folderId":"folder-1","folderPinned":true}],"folders":[{"id":"folder-1","name":"Home","pinned":false,"sortOrder":1.0,"createdAt":1700000000000,"updatedAt":1700000000000}],"attachments":[{"id":"att-1","noteId":"note-1","kind":"image","mime":"image/jpeg","size":4,"createdAt":1700000200000}],"calendarEvents":[{"id":"evt-1","title":"Dentist","description":"","startMillis":1700003600000,"endMillis":1700007200000,"allDay":false,"createdAt":1700000000000,"updatedAt":1700000000000,"repeatUnit":"WEEKS","repeatInterval":2,"repeatEndMillis":null}],"homeLayout":null}
        """.trimIndent()
        val manifestBytes = manifestJson.toByteArray(Charsets.UTF_8)
        val backupFile = File(tmp.root, "android.tbbackup")
        backupFile.outputStream().buffered().use { raw ->
            EncryptedBackupCrypto.newEncryptingStream(raw, "android pass").use { encrypted ->
                DataOutputStream(encrypted).use { out ->
                    out.writeInt(manifestBytes.size)
                    out.write(manifestBytes)
                    out.writeLong(4)
                    out.write(byteArrayOf(1, 2, 3, 4))
                }
            }
        }

        val vault = openVault(tmp.newFolder("fresh"))
        vault.notes.load()
        val summary = vault.repo.importFrom(backupFile, "android pass")
        vault.notes.load()

        assertEquals(1, summary.notesRestored)
        assertEquals(1, summary.foldersRestored)
        assertEquals(1, summary.attachmentsSkipped)
        assertEquals(1, summary.calendarEventsSkipped)

        val note = vault.notes.notes.value.single()
        assertEquals(NoteKind.CHECKLIST, note.kind)
        assertEquals("Groceries", note.title)
        assertEquals("- [ ] milk", note.text)
        assertEquals("folder-1", note.folderId)
        assertEquals("Home", vault.notes.folders.value.single().name)
        // Millis converted to the desktop DB's seconds at the boundary.
        assertEquals(1700000000L, note.createdAt)
    }
}
