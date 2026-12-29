package social.tbone.core.backup

import kotlinx.serialization.Serializable

/**
 * Plaintext payload model inside the authenticated encrypted backup envelope.
 * Ported from upstream `backup/BackupManifest.kt` — same JSON shape, so
 * Android and desktop backups inter-operate. Desktop notes have no
 * attachments, calendar, folder-pins or home layout yet (Toolbox/feed phases);
 * those lists are written empty / null and, on import, counted and skipped
 * rather than silently dropped.
 */
@Serializable
data class BackupManifest(
    val formatVersion: Int,
    val notes: List<BackupNote>,
    val folders: List<BackupFolder>,
    val attachments: List<BackupAttachment>,
    val calendarEvents: List<BackupCalendarEvent>,
    /**
     * The home-tab layout, as the same JSON the layout editor exports.
     * Absent in backups made before home feeds existed; restoring one of those
     * leaves whatever layout the device already has. Desktop does not restore
     * this yet (no custom tabs) — it is validated and ignored, never applied.
     */
    val homeLayout: String? = null,
)

@Serializable
data class BackupNote(
    val id: String,
    /** "note" or "checklist". */
    val kind: String,
    val text: String,
    val title: String,
    val createdAt: Long,
    val updatedAt: Long,
    val pinned: Boolean,
    val sortOrder: Double,
    val folderId: String?,
    /** Pin state scoped to the note's folder. Missing in pre-folder-pin backups.
     *  Desktop has no folder-pin column yet: exported as false, imported values
     *  are dropped (validated, NOT applied — stated here so nobody relies on it). */
    val folderPinned: Boolean = false,
)

@Serializable
data class BackupFolder(
    val id: String,
    val name: String,
    val pinned: Boolean,
    val sortOrder: Double,
    val createdAt: Long,
    val updatedAt: Long,
)

/** Attachment bytes follow the manifest as length-prefixed binary records. */
@Serializable
data class BackupAttachment(
    val id: String,
    val noteId: String,
    val kind: String,
    val mime: String,
    val size: Long,
    val createdAt: Long,
)

@Serializable
data class BackupCalendarEvent(
    val id: String,
    val title: String,
    val description: String,
    val startMillis: Long,
    val endMillis: Long,
    val allDay: Boolean,
    val createdAt: Long,
    val updatedAt: Long,
    val repeatUnit: String,
    val repeatInterval: Int,
    val repeatEndMillis: Long?,
)
