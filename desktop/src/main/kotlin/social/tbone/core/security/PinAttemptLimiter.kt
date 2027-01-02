package social.tbone.core.security

import social.tbone.core.store.SettingsStore

/**
 * Persistent PIN retry throttle (F7 / G0.3) — port of upstream's
 * `security/PinAttemptLimiter` logic, backed by the settings store instead
 * of Android SharedPreferences.
 *
 * First four failures are free (typos happen); from the fifth, the delay
 * doubles from 30 s (30 s, 60 s, 120 s, 240 s, 480 s) capped at 15 minutes:
 *
 *     delay(failures) = min(30s << min(failures - 5, 5), 15min)   for failures >= 5
 *
 * State is persisted per [prefix] so a restart cannot shed the lockout, and
 * so the Toolbox PIN (G6.1) can reuse the same limiter with its own prefix.
 * Callers must check the duress PIN *before* consulting this limiter
 * (upstream invariant): a duress entry must work even during a lockout.
 */
class PinAttemptLimiter(
    private val store: SettingsStore,
    private val prefix: String,
) {
    private val failuresKey = "${prefix}_pin_failures"
    private val untilKey = "${prefix}_pin_until"

    fun remainingMillis(now: Long = System.currentTimeMillis()): Long =
        (store.getLong(untilKey, 0L) - now).coerceIn(0L, MAX_DELAY_MS)

    fun failure(now: Long = System.currentTimeMillis()) {
        val failures = (store.getInt(failuresKey, 0) + 1).coerceAtMost(MAX_FAILURES)
        val delay = if (failures < FREE_FAILURES) 0L else {
            (BASE_DELAY_MS shl (failures - FREE_FAILURES).coerceAtMost(MAX_SHIFT))
                .coerceAtMost(MAX_DELAY_MS)
        }
        store.putInt(failuresKey, failures)
        store.putLong(untilKey, now + delay)
    }

    fun reset() {
        store.remove(failuresKey)
        store.remove(untilKey)
    }

    companion object {
        const val FREE_FAILURES = 5
        const val MAX_FAILURES = 30
        const val BASE_DELAY_MS = 30_000L
        const val MAX_DELAY_MS = 15L * 60L * 1000L
        private const val MAX_SHIFT = 5
    }
}
