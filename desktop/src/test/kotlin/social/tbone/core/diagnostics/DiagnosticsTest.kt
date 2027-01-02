package social.tbone.core.diagnostics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** F5 (G0.2): export assembly semantics + the no-identifiers property. */
class DiagnosticsTest {

    private val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)

    private fun line(atMs: Long, level: Char, msg: String): String =
        "${fmt.format(Date(atMs))} $level/Test: $msg"

    private val now = 1_700_000_000_000L

    @Test
    fun fileNameReflectsContents() {
        assertEquals(
            "tbone-diagnostics.txt",
            DiagnosticsReport.suggestedFileName(DiagnosticsOptions(includeLogs = true, includePerformance = true)),
        )
        assertEquals(
            "tbone-crashes.txt",
            DiagnosticsReport.suggestedFileName(
                DiagnosticsOptions(includeLogs = true, crashesOnly = true, includePerformance = false),
            ),
        )
        assertEquals(
            "tbone-logs.txt",
            DiagnosticsReport.suggestedFileName(DiagnosticsOptions(includeLogs = true, includePerformance = false)),
        )
        assertEquals(
            "tbone-performance.txt",
            DiagnosticsReport.suggestedFileName(DiagnosticsOptions(includeLogs = false, includePerformance = true)),
        )
    }

    @Test
    fun timeRangeDropsOlderLines() {
        val lines = listOf(
            line(now - 2 * 3_600_000L, 'I', "two hours old"),
            line(now - 30 * 60_000L, 'I', "thirty minutes old"),
        )
        val kept = DiagnosticsReport.filter(
            lines, DiagnosticsOptions(rangeMs = 3_600_000L), now,
        )
        assertEquals(1, kept.size)
        assertTrue(kept[0].contains("thirty minutes old"))
    }

    @Test
    fun crashesOnlyKeepsWarnErrorAndTheirStackTraces() {
        val lines = listOf(
            line(now, 'I', "routine info"),
            line(now, 'W', "relay failed"),
            "java.lang.RuntimeException: boom",
            "\tat social.tbone.Foo.bar(Foo.kt:42)",
            line(now, 'I', "routine again"),
            line(now, 'E', "fatal thing"),
        )
        val kept = DiagnosticsReport.filter(
            lines, DiagnosticsOptions(crashesOnly = true), now,
        )
        assertEquals(4, kept.size)
        assertTrue(kept.any { "relay failed" in it })
        assertTrue(kept.any { "boom" in it })
        assertTrue(kept.any { "fatal thing" in it })
        assertFalse(kept.any { "routine" in it })
    }

    @Test
    fun exportRedactsEvenRawInputLines() {
        val lines = listOf(
            line(now, 'W', "failed on wss://relay.example.com/private/path for ${"b".repeat(64)}"),
        )
        val out = DiagnosticsReport.build(lines, DiagnosticsOptions(), performance = null, nowMillis = now)
        assertTrue(out.contains("wss://relay.example.com"))
        assertFalse(out.contains("private/path"))
        assertFalse(out.contains("b".repeat(64)))
    }

    @Test
    fun performanceOnlyOmitsLogs() {
        val lines = listOf(line(now, 'I', "secret-ish log line"))
        val out = DiagnosticsReport.build(
            lines,
            DiagnosticsOptions(includeLogs = false, includePerformance = true),
            performance = "PERF-BLOCK",
            nowMillis = now,
        )
        assertTrue(out.contains("PERF-BLOCK"))
        assertFalse(out.contains("secret-ish log line"))
    }

    @Test
    fun metricsReportContainsNoIdentifiers() {
        val metrics = StartupMetrics()
        metrics.onProcessStart()
        metrics.feedFirstEvent(System.currentTimeMillis() - 812)
        metrics.feedTimedOut(System.currentTimeMillis() - 15_003)
        val report = metrics.report()
        assertTrue(report.contains("process launches: 1"))
        assertTrue(report.contains("first event:"))
        assertTrue(report.contains("812 ms") || report.contains("813 ms"))
        assertTrue(report.contains("timed out:"))
        assertFalse(Regex("[0-9a-f]{16,}").containsMatchIn(report))
        assertFalse(report.contains("wss://"))
        assertFalse(report.contains("/home"))
        assertFalse(report.contains("npub1"))
    }
}
