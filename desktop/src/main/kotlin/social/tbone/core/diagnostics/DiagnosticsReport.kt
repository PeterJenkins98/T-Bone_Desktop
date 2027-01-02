package social.tbone.core.diagnostics

import social.tbone.core.LogRedactor
import java.io.File
import java.text.SimpleDateFormat
import java.util.Locale

/**
 * Diagnostics export assembly (F5 / G0.2).
 *
 * Desktop adaptation of upstream's two-independent-toggles model
 * (`docs/privacy-diagnostics.md`): log content and the performance block are
 * included or excluded independently; `crashesOnly` narrows the log section
 * to WARN/ERROR lines (with their stack traces); a time range trims by the
 * timestamp prefix `Log` writes. There is no separate crash-recorder file on
 * desktop — crashes land in the same rotating log.
 *
 * Every emitted line passes through [LogRedactor] again at export time, even
 * though `Log` already redacts on write: the export path must stay safe even
 * if a future log sink writes raw text.
 */
data class DiagnosticsOptions(
    val includeLogs: Boolean = true,
    val crashesOnly: Boolean = false,
    val includePerformance: Boolean = true,
    /** 0 = all retained lines; otherwise only lines younger than this. */
    val rangeMs: Long = 0L,
)

object DiagnosticsReport {

    /** Upstream-style names: the filename says what the file contains. */
    fun suggestedFileName(options: DiagnosticsOptions): String = when {
        options.includeLogs && options.includePerformance -> "tbone-diagnostics.txt"
        options.includeLogs && options.crashesOnly -> "tbone-crashes.txt"
        options.includeLogs -> "tbone-logs.txt"
        options.includePerformance -> "tbone-performance.txt"
        else -> "tbone-diagnostics.txt"
    }

    fun buildFromFiles(
        files: List<File>,
        options: DiagnosticsOptions,
        performance: String?,
        nowMillis: Long = System.currentTimeMillis(),
    ): String {
        val lines = files.flatMap { f ->
            runCatching { f.readLines(Charsets.UTF_8) }.getOrDefault(emptyList())
        }
        return build(lines, options, performance, nowMillis)
    }

    fun build(
        logLines: List<String>,
        options: DiagnosticsOptions,
        performance: String?,
        nowMillis: Long = System.currentTimeMillis(),
    ): String = buildString {
        appendLine("T-Bone Desktop diagnostics")
        appendLine(
            "contents: " + listOfNotNull(
                if (options.includeLogs) "logs" else null,
                if (options.includePerformance) "performance" else null,
            ).joinToString(" + ").ifBlank { "nothing selected" }
        )
        if (options.includePerformance && !performance.isNullOrBlank()) {
            appendLine()
            appendLine("== performance ==")
            appendLine(performance)
        }
        if (options.includeLogs) {
            val kept = filter(logLines, options, nowMillis)
            appendLine()
            appendLine("== logs${if (options.crashesOnly) " (warn/error only)" else ""} ==")
            if (kept.isEmpty()) {
                appendLine("(no log lines in range)")
            } else {
                kept.forEach { appendLine(it) }
            }
        }
    }.trimEnd().plus("\n")

    /**
     * Drops lines outside the time range and (for [DiagnosticsOptions.crashesOnly])
     * anything that is not a WARN/ERROR entry or its stack-trace continuation.
     * Redacts survivors.
     */
    fun filter(lines: List<String>, options: DiagnosticsOptions, nowMillis: Long): List<String> {
        val out = mutableListOf<String>()
        var keepingContinuation = false
        for (raw in lines) {
            val ts = parseTimestamp(raw)
            if (options.rangeMs > 0 && ts != null && ts < nowMillis - options.rangeMs) {
                keepingContinuation = false
                continue
            }
            if (options.crashesOnly) {
                val isEntry = ts != null
                if (isEntry) {
                    val crash = CRASH_LEVEL.containsMatchIn(raw)
                    keepingContinuation = crash
                    if (crash) out.add(LogRedactor.redact(raw))
                } else if (keepingContinuation) {
                    out.add(LogRedactor.redact(raw))
                }
            } else {
                out.add(LogRedactor.redact(raw))
            }
        }
        return out
    }

    private val TS_PREFIX = Regex("""^(\d{4}-\d{2}-\d{2} \d{2}:\d{2}:\d{2}\.\d{3})""")
    private val CRASH_LEVEL = Regex(""" [EW]/""")

    fun parseTimestamp(line: String): Long? {
        val m = TS_PREFIX.find(line) ?: return null
        return runCatching {
            SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US).parse(m.groupValues[1])?.time
        }.getOrNull()
    }
}
