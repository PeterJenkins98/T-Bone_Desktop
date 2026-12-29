package social.tbone.core.store

import social.tbone.core.Log
import social.tbone.core.platform.PathLookup
import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.KeyGenerator

/**
 * Where the 32-byte AES master key behind [LocalCrypto] lives.
 *
 * Upstream Android keeps the equivalent key in the Android Keystore
 * (hardware-backed where available). A JVM desktop app has no portable
 * equivalent, so the port offers backends behind this interface:
 *
 * - [FileMasterKeyStore] — the original desktop behaviour: raw key in
 *   `storage.key`, mode 0600, beside the database. Weaker than a keyring
 *   (any process running as you can read it), and stated as such in-app.
 * - [SecretServiceMasterKeyStore] — the key (base64) in the freedesktop
 *   Secret Service (gnome-keyring / KWallet on Linux) via `secret-tool`.
 *   The plaintext key never touches disk; the keyring daemon guards it.
 *   Windows/macOS backends can be added as further implementations
 *   (Credential Manager / Keychain) without touching callers.
 *
 * Selection rule ([MasterKeyStores.defaultFor]): an existing file key always
 * wins (upgrades must not orphan existing encrypted data); the keyring is
 * chosen for fresh data directories when available; otherwise the file.
 * Moving an existing install is an explicit, verified migration
 * ([MasterKeyStores.migrateFileToSecretService]) — never automatic.
 */
interface MasterKeyStore {
    /** Stable backend id: "file" or "secret-service". */
    val id: String

    /** Human-readable label for the Settings screen. */
    val label: String

    /** True when a key is already stored (must not create one). */
    fun exists(): Boolean

    /** The 32-byte master key, generated and persisted on first use. */
    fun loadOrCreate(): ByteArray
}

/** The original desktop backend: `storage.key` (0600) in the data directory. */
class FileMasterKeyStore(private val dataDir: File) : MasterKeyStore {

    override val id = "file"
    override val label = "key file in data dir (0600)"

    val keyFile: File = File(dataDir, "storage.key")

    override fun exists(): Boolean = keyFile.isFile && keyFile.length() == KEY_BYTES.toLong()

    fun loadExistingOrNull(): ByteArray? =
        if (exists()) runCatching { keyFile.readBytes() }.getOrNull()?.takeIf { it.size == KEY_BYTES } else null

    override fun loadOrCreate(): ByteArray {
        if (keyFile.isFile && keyFile.length() == KEY_BYTES.toLong()) {
            return keyFile.readBytes()
        }
        // Legacy behaviour preserved: a missing/corrupt-sized file is replaced
        // with a fresh key. (Migration code paths use loadExistingOrNull and
        // never reach this branch for an existing install.)
        val kg = KeyGenerator.getInstance("AES")
        kg.init(256)
        val generated = kg.generateKey().encoded
        keyFile.parentFile?.mkdirs()
        keyFile.writeBytes(generated)
        restrictPermissions(keyFile)
        Log.i("MasterKeyStore", "Generated new at-rest encryption key: ${keyFile.absolutePath}")
        return generated
    }

    fun delete(): Boolean = runCatching { keyFile.delete() }.getOrDefault(false)

    companion object {
        const val KEY_BYTES = 32

        fun restrictPermissions(f: File) {
            runCatching {
                Files.setPosixFilePermissions(f.toPath(), PosixFilePermissions.fromString("rw-------"))
            }.onFailure { Log.w("MasterKeyStore", "could not set 0600 on ${f.name}: ${it.message}") }
        }
    }
}

/**
 * Secret Service backend via libsecret's `secret-tool` (ships with
 * gnome-keyring on Debian/Ubuntu: `sudo apt install libsecret-tools`).
 *
 * Attributes scope the secret per data directory, so two installs (e.g. a
 * test workspace and the real one) never share a key by accident:
 * `service=tbone-desktop, data_dir=<canonical abs path>`.
 *
 * Availability is probed once per process: `secret-tool` on PATH and a
 * lookup that exits 0 (found) or 1 (not found, service up). Exit 2+ or a
 * spawn failure means no usable session bus/keyring (headless, CI) and the
 * file backend is used instead — silently, but logged, with the Settings
 * label reflecting the truth.
 */
class SecretServiceMasterKeyStore(private val dataDir: File) : MasterKeyStore {

    override val id = "secret-service"
    override val label = "system keyring (Secret Service)"

    private val dataDirAttr: String = dataDir.absoluteFile.canonicalPath

    override fun exists(): Boolean = runCatching { lookupKeyOrNull() != null }.getOrDefault(false)

    override fun loadOrCreate(): ByteArray {
        lookupKeyOrNull()?.let { return it }
        check(isAvailable()) {
            "System keyring (Secret Service) is unavailable: install libsecret-tools and run inside a desktop session."
        }
        val generated = ByteArray(32).also { SecureRandom().nextBytes(it) }
        storeKey(generated)
        Log.i("MasterKeyStore", "Generated new at-rest encryption key in system keyring for $dataDirAttr")
        return generated
    }

    /** The stored key, or null when none exists yet. Throws on corrupt/unreadable entries. */
    fun lookupKeyOrNull(): ByteArray? {
        val (code, out) = runTool(lookupCommand(dataDirAttr), stdin = null)
        return when (code) {
            0 -> {
                val raw = runCatching { Base64.getDecoder().decode(out.trim()) }.getOrElse {
                    throw IllegalStateException("System keyring entry for T-Bone Desktop is corrupt (not base64). Refusing to rotate it silently.")
                }
                check(raw.size == 32) {
                    "System keyring entry for T-Bone Desktop has ${raw.size} bytes, expected 32. Refusing to rotate it silently."
                }
                raw
            }
            1 -> null // not found — service answered, nothing stored yet
            else -> throw IllegalStateException("secret-tool lookup failed (exit $code): ${out.trim().lines().lastOrNull() ?: ""}")
        }
    }

    fun storeKey(key: ByteArray) {
        require(key.size == 32) { "master key must be 32 bytes" }
        val (code, out) = runTool(storeCommand(dataDirAttr), stdin = Base64.getEncoder().encodeToString(key) + "\n")
        check(code == 0) { "secret-tool store failed (exit $code): ${out.trim().lines().lastOrNull() ?: ""}" }
    }

    fun clear() {
        val (code, _) = runTool(clearCommand(dataDirAttr), stdin = null)
        check(code == 0) { "secret-tool clear failed (exit $code)" }
    }

    companion object {
        const val SERVICE = "tbone-desktop"
        const val LABEL = "T-Bone Desktop storage key"
        private const val TOOL_TIMEOUT_MS = 15_000L

        fun lookupCommand(dataDirAttr: String): List<String> =
            listOf("secret-tool", "lookup", "service", SERVICE, "data_dir", dataDirAttr)

        fun storeCommand(dataDirAttr: String): List<String> =
            listOf("secret-tool", "store", "--label=$LABEL", "service", SERVICE, "data_dir", dataDirAttr)

        fun clearCommand(dataDirAttr: String): List<String> =
            listOf("secret-tool", "clear", "service", SERVICE, "data_dir", dataDirAttr)

        @Volatile
        private var availableCache: Boolean? = null

        /**
         * True when `secret-tool` exists and the session Secret Service
         * answers. Probed once per process (a locked keyring prompts via the
         * agent on first use; re-probing every LocalCrypto call would be
         * wasteful and could prompt repeatedly).
         */
        fun isAvailable(): Boolean {
            availableCache?.let { return it }
            val result = runCatching {
                PathLookup.find("secret-tool") != null && runTool(lookupCommand("probe"), stdin = null, timeoutMs = 5_000).first in 0..1
            }.getOrDefault(false)
            availableCache = result
            Log.i("MasterKeyStore", "Secret Service available: $result")
            return result
        }

        /** Test hook: forget the cached probe. */
        internal fun resetAvailabilityCacheForTest() {
            availableCache = null
        }

        private fun runTool(command: List<String>, stdin: String?, timeoutMs: Long = TOOL_TIMEOUT_MS): Pair<Int, String> {
            val proc = ProcessBuilder(command)
                .redirectErrorStream(true)
                .start()
            stdin?.let { data ->
                proc.outputStream.use { it.write(data.toByteArray(Charsets.UTF_8)) }
            } ?: proc.outputStream.close()
            val out = StringBuilder()
            val drain = Thread {
                runCatching { proc.inputStream.bufferedReader().forEachLine { out.append(it).append('\n') } }
            }.apply { isDaemon = true; start() }
            val exited = proc.waitFor(timeoutMs, java.util.concurrent.TimeUnit.MILLISECONDS)
            if (!exited) {
                proc.destroyForcibly()
                throw IllegalStateException("${command.first()} timed out after ${timeoutMs}ms")
            }
            drain.join(1_000)
            return proc.exitValue() to out.toString()
        }
    }
}

object MasterKeyStores {

    /**
     * Backend for [dataDir]: existing file key ⇒ file (never orphan data);
     * fresh dir + keyring available ⇒ secret service; else file.
     * [secretAvailable] is injectable for deterministic tests.
     */
    fun defaultFor(
        dataDir: File,
        secretAvailable: () -> Boolean = { SecretServiceMasterKeyStore.isAvailable() },
    ): MasterKeyStore {
        val file = FileMasterKeyStore(dataDir)
        if (file.exists()) return file
        return if (secretAvailable()) SecretServiceMasterKeyStore(dataDir) else file
    }

    /** Settings-visible truth about where the key is, without loading key material. */
    fun describeFor(
        dataDir: File,
        secretAvailable: () -> Boolean = { SecretServiceMasterKeyStore.isAvailable() },
    ): String {
        val file = FileMasterKeyStore(dataDir)
        val secret = SecretServiceMasterKeyStore(dataDir)
        val keyringUp = runCatching { secretAvailable() }.getOrDefault(false)
        return when {
            keyringUp && secret.exists() -> "encryption key: system keyring (Secret Service)"
            file.exists() -> if (keyringUp) {
                "encryption key: key file in data dir (0600); system keyring available, migration pending"
            } else {
                "encryption key: key file in data dir (0600); no system keyring detected — see docs/PARITY.md"
            }
            keyringUp -> "encryption key: system keyring (Secret Service)"
            else -> "encryption key: key file in data dir (0600) — weaker than Android Keystore, see docs/PARITY.md"
        }
    }

    /**
     * Explicit one-way migration file → keyring. The file copy is deleted
     * only after the keyring copy is written AND read back equal; if the
     * keyring already holds a different key the migration refuses (deleting
     * either copy could orphan the encrypted columns).
     */
    fun migrateFileToSecretService(dataDir: File): Result<Unit> = runCatching {
        val file = FileMasterKeyStore(dataDir)
        val key = file.loadExistingOrNull()
            ?: return Result.success(Unit) // nothing in a file to migrate
        val secret = SecretServiceMasterKeyStore(dataDir)
        check(SecretServiceMasterKeyStore.isAvailable()) {
            "System keyring (Secret Service) is unavailable; file key kept as-is."
        }
        val existing = secret.lookupKeyOrNull()
        if (existing != null) {
            check(existing.contentEquals(key)) {
                "The system keyring already holds a different key for this data directory. " +
                    "Refusing to overwrite it or delete the file key — resolve manually first."
            }
        } else {
            secret.storeKey(key)
            val verify = secret.lookupKeyOrNull()
            check(verify != null && verify.contentEquals(key)) {
                "Keyring write could not be verified; file key kept as-is."
            }
        }
        check(file.delete()) { "Key migrated to keyring but the old key file could not be deleted." }
        Log.i("MasterKeyStore", "migrated encryption key from file to system keyring for ${dataDir.absolutePath}")
    }
}
