package social.tbone.core.security

/** Why the app is currently locked (drives the lock-screen copy). */
enum class LockReason {
    NONE,

    /** Explicit lock (sidebar, startup with a PIN set). */
    MANUAL,

    /** Idle timeout elapsed (desktop analogue of upstream background timeout). */
    IDLE_TIMEOUT,

    /** Daily screen-time allowance used up (G0.3). */
    SCREEN_TIME,
}

/**
 * Pure lock-decision predicates (G0.3), kept free of Android lifecycle and
 * Compose so the matrix is unit-testable headlessly. The desktop has no
 * foreground/background lifecycle to key off (upstream's
 * `BackgroundPinTimeout` does), so the honest desktop analogue is an idle
 * timer: no pointer/key activity for [AppLockPolicy.shouldIdleLock]'s
 * timeout, and never while a signing operation is in flight.
 */
object AppLockPolicy {

    fun shouldIdleLock(
        pinEnabled: Boolean,
        locked: Boolean,
        signingInProgress: Boolean,
        timeoutMinutes: Int,
        lastActivityMs: Long,
        nowMs: Long,
    ): Boolean {
        if (!pinEnabled || locked || signingInProgress) return false
        if (timeoutMinutes <= 0) return false // 0 = never (desktop extension)
        if (lastActivityMs <= 0L) return false
        return nowMs - lastActivityMs >= timeoutMinutes * 60_000L
    }
}
