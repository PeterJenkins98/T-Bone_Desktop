package social.tbone.core.backup

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import social.tbone.core.Log
import social.tbone.core.store.DesktopDatabase
import social.tbone.core.store.LocalCrypto
import social.tbone.core.store.Tx
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.Arrays

/** What an import actually restored vs. skipped (desktop has no attachment
 *  store or calendar yet — skipped records are counted, never silent). */
data class BackupImportSummary(
    val notesRestored: Int,
    val foldersRestored: Int,
    val attachmentsSkipped: Int,
    val calendarEventsSkipped: Int,
)

/**
 * Encrypted backups for the desktop port (roadmap F3), adapted from upstream
 * `backup/EncryptedBackupRepository`. Same envelope, same manifest JSON, same
 * length-prefixed attachment records — so backups move between Android and
 * desktop. Mechanism differences, stated plainly:
 *
 * - Storage is SQLite-over-JDBC (`notes`/`note_folders`) instead of Room, and
 *   the vault key comes from a [LocalCrypto] master-key backend instead of
 *   Android Keystore. Imported notes are re-encrypted under *this* install's
 *   key, exactly as upstream re-encrypts under the target device's Keystore.
 * - Desktop has no note attachments, calendar, folder-pins or home layout
 *   yet: exports write those lists empty/null; imports validate them, read
 *   attachment records through (authenticating every byte), count them in
 *   [BackupImportSummary] and skip restoring them.
 * - Import *replaces* the vault (never merges), inside one transaction: any
 *   failure — wrong passphrase, truncation, bad tag, invalid relation —
 *   rolls back to the pre-import vault untouched.
 */
class EncryptedBackupRepository(
    private val db: DesktopDatabase,
    private val crypto: LocalCrypto,
) {
    private val json = Json {
        encodeDefaults = true
        explicitNulls = true
        ignoreUnknownKeys = true
    }

    /** Writes one consistent vault snapshot to [dest] via a sibling temp file. */
    suspend fun exportTo(dest: File, passphrase: String): Unit = withContext(Dispatchers.IO) {
        require(passphrase.isNotBlank()) { "Enter a backup passphrase." }
        // One read snapshot: notes/folders cannot drift apart mid-export.
        val manifest = db.read { createManifest() }
        validateManifest(manifest)
        val manifestBytes = json.encodeToString(manifest).toByteArray(Charsets.UTF_8)
        try {
            require(manifestBytes.size <= MAX_MANIFEST_BYTES) { "The backup manifest is too large." }
            dest.parentFile?.mkdirs()
            val tmp = File(dest.parentFile ?: File("."), dest.name + ".tmp")
            try {
                tmp.outputStream().buffered().use { rawOutput ->
                    EncryptedBackupCrypto.newEncryptingStream(rawOutput, passphrase).use { encrypted ->
                        DataOutputStream(encrypted).use { output ->
                            output.writeInt(manifestBytes.size)
                            output.write(manifestBytes)
                            // No attachment records: desktop has no attachment store yet.
                        }
                    }
                }
                moveIntoPlace(tmp, dest)
            } finally {
                if (tmp.exists()) tmp.delete()
            }
        } finally {
            Arrays.fill(manifestBytes, 0)
        }
        Log.i("Backup", "exported ${manifest.notes.size} note(s), ${manifest.folders.size} folder(s) to ${dest.absolutePath}")
    }

    /**
     * Authenticates and validates the entire file before the replacement
     * transaction commits. Any failure leaves the current vault untouched.
     */
    suspend fun importFrom(source: File, passphrase: String): BackupImportSummary = withContext(Dispatchers.IO) {
        require(passphrase.isNotBlank()) { "Enter the backup passphrase." }
        var summary: BackupImportSummary? = null

        source.inputStream().buffered().use { rawInput ->
            val decrypted = EncryptedBackupCrypto.newDecryptingStream(rawInput, passphrase)
            DataInputStream(decrypted).use { input ->
                val manifestSize = input.readInt()
                require(manifestSize in 1..MAX_MANIFEST_BYTES) { "The backup manifest is invalid or damaged." }
                val manifestBytes = ByteArray(manifestSize)
                input.readFully(manifestBytes)
                val manifest = try {
                    json.decodeFromString<BackupManifest>(String(manifestBytes, Charsets.UTF_8))
                } catch (e: SerializationException) {
                    throw IllegalArgumentException("The backup contents are invalid or damaged.", e)
                } finally {
                    Arrays.fill(manifestBytes, 0)
                }
                validateManifest(manifest)

                db.transaction {
                    // Replace, never merge: all IDs, order and folder links in
                    // the restored snapshot remain exactly as they were backed up.
                    exec("DELETE FROM notes")
                    exec("DELETE FROM note_folders")

                    manifest.folders.forEach { folder ->
                        update(
                            """
                            INSERT INTO note_folders(id, name, pinned, sortOrder, createdAt, updatedAt)
                            VALUES(?, ?, ?, ?, ?, ?)
                            """.trimIndent(),
                            // Backup timestamps are millis (Android); desktop DB is seconds.
                            listOf(folder.id, folder.name, folder.pinned, folder.sortOrder, folder.createdAt / 1000, folder.updatedAt / 1000),
                        )
                    }

                    manifest.notes.forEach { note ->
                        val (ciphertext, iv) = crypto.encryptSplit(note.text.toByteArray(Charsets.UTF_8))
                        val (titleCiphertext, titleIv) =
                            crypto.encryptSplit(note.title.toByteArray(Charsets.UTF_8))
                        update(
                            """
                            INSERT INTO notes(id, ciphertext, iv, createdAt, updatedAt, kind, pinned, sortOrder,
                                              folderId, titleCiphertext, titleIv)
                            VALUES(?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                            """.trimIndent(),
                            listOf(
                                note.id, ciphertext, iv, note.createdAt / 1000, note.updatedAt / 1000,
                                note.kind, note.pinned, note.sortOrder, note.folderId,
                                titleCiphertext, titleIv,
                            ),
                        )
                    }

                    // Attachment records are read through (and discarded):
                    // consuming them authenticates the stream to the end, and
                    // desktop reports the skip instead of pretending to restore.
                    manifest.attachments.forEach { descriptor ->
                        val size = input.readLong()
                        require(size == descriptor.size && size in 0..MAX_ATTACHMENT_BYTES) {
                            "An attachment in the backup has an invalid size."
                        }
                        val bytes = ByteArray(size.toInt())
                        try {
                            input.readFully(bytes)
                        } finally {
                            Arrays.fill(bytes, 0)
                        }
                    }

                    // Reading to authenticated EOF is essential: GCM verifies
                    // the passphrase and every byte here. Trailing plaintext is
                    // rejected, and a bad tag aborts/rolls back the transaction.
                    require(input.read() == -1) { "Unexpected data after the backup contents." }
                }

                summary = BackupImportSummary(
                    notesRestored = manifest.notes.size,
                    foldersRestored = manifest.folders.size,
                    attachmentsSkipped = manifest.attachments.size,
                    calendarEventsSkipped = manifest.calendarEvents.size,
                )
            }
        }

        val done = summary ?: error("backup import produced no result")
        if (done.attachmentsSkipped > 0 || done.calendarEventsSkipped > 0) {
            Log.w(
                "Backup",
                "import skipped ${done.attachmentsSkipped} attachment(s) and " +
                    "${done.calendarEventsSkipped} calendar event(s) — desktop cannot store them yet",
            )
        }
        Log.i(
            "Backup",
            "imported ${done.notesRestored} note(s), ${done.foldersRestored} folder(s) from ${source.absolutePath}",
        )
        done
    }

    private fun Tx.createManifest(): BackupManifest {
        val folders = query("SELECT id, name, pinned, sortOrder, createdAt, updatedAt FROM note_folders") { rs ->
            val out = ArrayList<BackupFolder>()
            while (rs.next()) {
                out.add(
                    BackupFolder(
                        id = rs.getString("id"),
                        name = rs.getString("name"),
                        pinned = rs.getInt("pinned") == 1,
                        sortOrder = rs.getDouble("sortOrder"),
                        // Desktop DB stores seconds; the backup format (Android) uses millis.
                        createdAt = rs.getLong("createdAt") * 1000,
                        updatedAt = rs.getLong("updatedAt") * 1000,
                    )
                )
            }
            out
        }
        val notes = query(
            """
            SELECT id, ciphertext, iv, createdAt, updatedAt, kind, pinned, sortOrder, folderId,
                   titleCiphertext, titleIv
            FROM notes
            """.trimIndent()
        ) { rs ->
            val out = ArrayList<BackupNote>()
            while (rs.next()) {
                // A note that will not decrypt fails the export loudly: writing
                // a backup with a silent hole in it would be worse than none.
                val text = crypto.decryptSplit(rs.getBytes("ciphertext"), rs.getBytes("iv"))
                    .toString(Charsets.UTF_8)
                val titleCipher = rs.getBytes("titleCiphertext")
                val titleIv = rs.getBytes("titleIv")
                val title = if (titleCipher == null || titleIv == null) {
                    ""
                } else {
                    crypto.decryptSplit(titleCipher, titleIv).toString(Charsets.UTF_8)
                }
                out.add(
                    BackupNote(
                        id = rs.getString("id"),
                        kind = rs.getString("kind") ?: "note",
                        text = text,
                        title = title,
                        createdAt = rs.getLong("createdAt") * 1000,
                        updatedAt = rs.getLong("updatedAt") * 1000,
                        pinned = rs.getInt("pinned") == 1,
                        sortOrder = rs.getDouble("sortOrder"),
                        folderId = rs.getString("folderId"),
                        folderPinned = false, // no folder-pin column on desktop yet
                    )
                )
            }
            out
        }
        return BackupManifest(
            formatVersion = BACKUP_FORMAT_VERSION,
            notes = notes,
            folders = folders,
            attachments = emptyList(),
            calendarEvents = emptyList(),
            homeLayout = null,
        )
    }

    private fun validateManifest(manifest: BackupManifest) {
        require(manifest.formatVersion == BACKUP_FORMAT_VERSION) { "This backup format version is not supported." }
        require(manifest.notes.size <= MAX_RECORDS && manifest.folders.size <= MAX_RECORDS &&
            manifest.attachments.size <= MAX_RECORDS && manifest.calendarEvents.size <= MAX_RECORDS
        ) { "The backup contains too many records." }

        val folderIds = manifest.folders.map { it.id }
        val noteIds = manifest.notes.map { it.id }
        val attachmentIds = manifest.attachments.map { it.id }
        val eventIds = manifest.calendarEvents.map { it.id }
        require(folderIds.size == folderIds.toSet().size) { "The backup contains duplicate folder IDs." }
        require(noteIds.size == noteIds.toSet().size) { "The backup contains duplicate note IDs." }
        require(attachmentIds.size == attachmentIds.toSet().size) { "The backup contains duplicate attachment IDs." }
        require(eventIds.size == eventIds.toSet().size) { "The backup contains duplicate event IDs." }

        val validFolderIds = folderIds.toSet()
        val validNoteIds = noteIds.toSet()
        manifest.folders.forEach { requireValidId(it.id) }
        manifest.notes.forEach { note ->
            requireValidId(note.id)
            require(note.kind == "note" || note.kind == "checklist") { "The backup contains an unknown note type." }
            require(note.folderId == null || note.folderId in validFolderIds) {
                "A note refers to a folder that is not in the backup."
            }
            require(!note.folderPinned || note.folderId != null) {
                "A note pinned in a folder must refer to a folder in the backup."
            }
        }
        manifest.attachments.forEach { attachment ->
            requireValidId(attachment.id)
            require(attachment.noteId in validNoteIds) { "An attachment refers to a note that is not in the backup." }
            require(attachment.kind.isNotBlank() && attachment.mime.isNotBlank()) { "An attachment descriptor is invalid." }
            require(attachment.size in 0..MAX_ATTACHMENT_BYTES) { "An attachment is too large to restore safely." }
        }
        manifest.calendarEvents.forEach { event ->
            requireValidId(event.id)
            // Upstream RepeatUnit names (calendar/CalendarRepository.kt).
            require(event.repeatUnit in REPEAT_UNITS) { "The backup contains an unknown calendar recurrence." }
            require(event.repeatInterval >= 0) { "A calendar recurrence interval is invalid." }
        }
        manifest.homeLayout?.let { raw ->
            require(raw.length <= MAX_HOME_LAYOUT_CHARS) { "The backup contains an oversized home layout." }
        }
    }

    private fun requireValidId(id: String) {
        require(id.length in 1..160 && id.all { it.isLetterOrDigit() || it in "-_." }) {
            "The backup contains an invalid record ID."
        }
    }

    private fun moveIntoPlace(tmp: File, dest: File) {
        try {
            Files.move(tmp.toPath(), dest.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } catch (e: AtomicMoveNotSupportedException) {
            Files.move(tmp.toPath(), dest.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    private companion object {
        const val BACKUP_FORMAT_VERSION = 1
        const val MAX_MANIFEST_BYTES = 32 * 1024 * 1024
        const val MAX_ATTACHMENT_BYTES = 64L * 1024L * 1024L
        const val MAX_RECORDS = 50_000
        const val MAX_HOME_LAYOUT_CHARS = 256 * 1024
        val REPEAT_UNITS = setOf("NONE", "DAYS", "WEEKS", "MONTHS", "YEARS")
    }
}
