package social.tbone.core.diagnostics

import java.util.concurrent.atomic.AtomicLong

/**
 * Process-lifetime startup/feed timing counters (F5 / G0.2) — desktop port of
 * upstream's `logging/StartupMetrics`, minus the Android/DI wiring.
 *
 * Deliberately cheap and bounded: atomic counters, a fixed-size sample ring,
 * nothing persisted, nothing transmitted. The rendered report contains only
 * counts, durations and fixed labels — no note content, no pubkeys, no relay
 * URLs, no file paths, no absolute timestamps. A test pins that property.
 */
class StartupMetrics {

    private data class Sample(val label: String, val millis: Long, val atMillis: Long)

    private val lock = Any()
    private val samples = ArrayDeque<Sample>()

    private val launches = AtomicLong(0)
    private val feedLoads = AtomicLong(0)
    private val feedSucceeded = AtomicLong(0)
    private val feedTimedOut = AtomicLong(0)

    /** Call once per process, as early as practicable. */
    fun onProcessStart() {
        launches.incrementAndGet()
    }

    /** Call when a feed load begins; pass the token to [feedFirstEvent]/[feedTimedOut]. */
    fun onFeedLoadStart(): Long {
        feedLoads.incrementAndGet()
        return System.currentTimeMillis()
    }

    /** A feed load settled because events arrived (EOSE path). */
    fun feedFirstEvent(startedAtMillis: Long) {
        feedSucceeded.incrementAndGet()
        record("first event", System.currentTimeMillis() - startedAtMillis)
    }

    /** A feed load ended because the settle watchdog fired, not because data arrived. */
    fun feedTimedOut(startedAtMillis: Long) {
        feedTimedOut.incrementAndGet()
        record("timed out", System.currentTimeMillis() - startedAtMillis)
    }

    private fun record(label: String, millis: Long) {
        if (millis < 0) return
        synchronized(lock) {
            samples.addLast(Sample(label, millis, System.currentTimeMillis()))
            while (samples.size > MAX_SAMPLES) samples.removeFirst()
        }
    }

    /** Human-readable performance block: timings and counts only. */
    fun report(nowMillis: Long = System.currentTimeMillis()): String = buildString {
        appendLine("performance (counts and timings only — no content, keys, relay paths or timestamps)")
        appendLine("process launches: ${launches.get()}")
        appendLine("feed loads: ${feedLoads.get()}")
        appendLine("first-event settled: ${feedSucceeded.get()}")
        appendLine("timed out: ${feedTimedOut.get()}")
        val aged = synchronized(lock) { samples.toList() }
        if (aged.isNotEmpty()) {
            appendLine("samples:")
            aged.forEach { s ->
                appendLine("- ${s.label}: ${s.millis} ms (${relativeAge(s.atMillis, nowMillis)})")
            }
        }
        val timedOut = feedTimedOut.get()
        appendLine(
            if (timedOut > 0L) {
                "verdict: $timedOut feed load(s) timed out — check relay connectivity/Tor state"
            } else {
                "verdict: no feed timeouts recorded"
            }
        )
    }.trimEnd()

    private fun relativeAge(atMillis: Long, nowMillis: Long): String {
        val deltaSec = ((nowMillis - atMillis) / 1000).coerceAtLeast(0)
        return when {
            deltaSec < 60 -> "${deltaSec}s ago"
            deltaSec < 3600 -> "${deltaSec / 60}m ago"
            else -> "${deltaSec / 3600}h ago"
        }
    }

    private companion object {
        const val MAX_SAMPLES = 20
    }
}
