package social.tbone.core.settings

/**
 * Media-cache storage presets (F4 completeness audit).
 *
 * Tier names and photo-cache budgets mirror upstream's `CachePreset`.
 * Desktop differences, stated honestly: there is one on-disk media cache
 * (no separate avatar/video tiers and no Coil RAM budgets), so the preset
 * governs that directory's size cap — oldest files are evicted first when
 * the cap is exceeded. RAM/profile/event limits belong to Phase 2/3 work.
 */
enum class CachePreset(
    val prefValue: String,
    val label: String,
    val shortLabel: String,
    val approxTotalLabel: String,
    val summary: String,
    val mediaDiskBytes: Long,
) {
    ULTRA_LIGHT(
        prefValue = "ultra_light",
        label = "Ultra-Light",
        shortLabel = "light",
        approxTotalLabel = "~60 MB",
        summary = "35 MB media cache · oldest files evicted first",
        mediaDiskBytes = 35L * 1024 * 1024,
    ),
    COMPACT(
        prefValue = "compact",
        label = "Compact",
        shortLabel = "compact",
        approxTotalLabel = "~150 MB",
        summary = "80 MB media cache · oldest files evicted first",
        mediaDiskBytes = 80L * 1024 * 1024,
    ),
    BALANCED(
        prefValue = "balanced",
        label = "Balanced",
        shortLabel = "balanced",
        approxTotalLabel = "~450 MB",
        summary = "250 MB media cache · oldest files evicted first",
        mediaDiskBytes = 250L * 1024 * 1024,
    ),
    PERFORMANCE(
        prefValue = "performance",
        label = "Performance",
        shortLabel = "perf",
        approxTotalLabel = "~1.2 GB",
        summary = "600 MB media cache · oldest files evicted first",
        mediaDiskBytes = 600L * 1024 * 1024,
    ),
    TURBO(
        prefValue = "turbo",
        label = "Turbo",
        shortLabel = "turbo",
        approxTotalLabel = "~3.0 GB",
        summary = "1.5 GB media cache · oldest files evicted first",
        mediaDiskBytes = 1_500L * 1024 * 1024,
    );

    companion object {
        fun fromPref(raw: String?): CachePreset =
            entries.firstOrNull { it.prefValue.equals(raw?.trim(), ignoreCase = true) } ?: BALANCED
    }
}
