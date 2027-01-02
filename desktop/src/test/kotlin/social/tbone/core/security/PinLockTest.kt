package social.tbone.core.security

import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import social.tbone.core.settings.AppSettings
import social.tbone.core.store.DesktopDatabase
import social.tbone.core.store.SettingsStore
import social.tbone.desktop.app.AppCore
import java.io.File

/**
 * G0.3/F7: persistent PIN limiter schedule, idle-lock policy matrix,
 * AppSettings lock flows (throttled verify, duress setter, auto-lock clamp,
 * screen-time banking/grace), and the wipe-every-scope integration check.
 */
class PinLockTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private var db: DesktopDatabase? = null

    @After
    fun tearDown() {
        db?.close()
        db = null
    }

    private fun openStore(dir: File = tmp.root): SettingsStore {
        runCatching { DesktopDatabase.current().close() }
        val opened = DesktopDatabase.open(dir)
        db = opened
        return SettingsStore(opened)
    }

    // ── PinAttemptLimiter schedule ──────────────────────────────────────────

    @Test
    fun limiterGivesFourFreeFailuresThenDoublesFromThirtySeconds() {
        val store = openStore()
        val limiter = PinAttemptLimiter(store, "app")
        val t0 = 1_000_000L

        repeat(4) { limiter.failure(t0) }
        assertEquals(0L, limiter.remainingMillis(t0))

        limiter.failure(t0) // 5th
        assertEquals(30_000L, limiter.remainingMillis(t0))
        assertEquals(29_000L, limiter.remainingMillis(t0 + 1_000))

        limiter.failure(t0 + 30_000) // 6th, after serving the lockout
        assertEquals(60_000L, limiter.remainingMillis(t0 + 30_000))

        limiter.failure(t0 + 90_000) // 7th
        assertEquals(120_000L, limiter.remainingMillis(t0 + 90_000))
    }

    @Test
    fun limiterCapsAtFifteenMinutesAndSurvivesRestart() {
        val store = openStore()
        val limiter = PinAttemptLimiter(store, "app")
        var now = 2_000_000L
        var lastFailureAt = now
        repeat(20) {
            lastFailureAt = now
            limiter.failure(now)
            now += limiter.remainingMillis(now) + 1_000 // serve the lockout, then fail again
        }
        // The 20th failure happened at lastFailureAt and capped at 15 minutes.
        assertEquals(PinAttemptLimiter.MAX_DELAY_MS, limiter.remainingMillis(lastFailureAt))

        // A fresh limiter over the same store (i.e. an app restart) sees it.
        val afterRestart = PinAttemptLimiter(store, "app")
        assertEquals(
            limiter.remainingMillis(lastFailureAt),
            afterRestart.remainingMillis(lastFailureAt),
        )

        afterRestart.reset()
        assertEquals(0L, afterRestart.remainingMillis(now))
        assertEquals(0L, limiter.remainingMillis(lastFailureAt))
    }

    @Test
    fun limiterStateIsScopedByPrefix() {
        val store = openStore()
        val app = PinAttemptLimiter(store, "app")
        val toolbox = PinAttemptLimiter(store, "toolbox")
        val t0 = 3_000_000L
        repeat(5) { app.failure(t0) }
        assertTrue(app.remainingMillis(t0) > 0)
        assertEquals(0L, toolbox.remainingMillis(t0))
    }

    // ── AppLockPolicy ───────────────────────────────────────────────────────

    @Test
    fun idleLockPolicyMatrix() {
        val now = 10_000_000L
        fun call(
            pin: Boolean = true,
            locked: Boolean = false,
            signing: Boolean = false,
            timeout: Int = 5,
            last: Long = now - 6 * 60_000L,
        ) = AppLockPolicy.shouldIdleLock(pin, locked, signing, timeout, last, now)

        assertTrue(call()) // 6 min idle, 5 min timeout
        assertFalse(call(last = now - 4 * 60_000L)) // inside the window
        assertFalse(call(pin = false))
        assertFalse(call(locked = true))
        assertFalse(call(signing = true)) // never mid-sign
        assertFalse(call(timeout = 0)) // desktop "never"
        assertFalse(call(last = 0L)) // no activity stamped yet
        assertTrue(call(last = now - 5 * 60_000L)) // exactly at the deadline
    }

    // ── AppSettings flows ───────────────────────────────────────────────────

    @Test
    fun throttledVerifyLocksOutAndDuressStaysAvailable() {
        val store = openStore()
        val settings = AppSettings(store)
        settings.setPin("1234")
        assertTrue(settings.setDuressPin("9999"))

        repeat(5) { assertFalse(settings.verifyPinThrottled("0000")) }
        assertTrue(settings.pinRetryAfterMillis > 0)

        // Correct PIN is refused during lockout…
        assertFalse(settings.verifyPinThrottled("1234"))
        // …but duress is checked first and is never throttled.
        assertTrue(settings.isDuressPin("9999"))

        // Time passes (until-key moved into the past): correct PIN works and resets.
        store.putLong("app_pin_until", 0L)
        assertTrue(settings.verifyPinThrottled("1234"))
        assertEquals(0L, settings.pinRetryAfterMillis)
    }

    @Test
    fun duressPinCannotEqualUnlockPinAndClearsCleanly() {
        val store = openStore()
        val settings = AppSettings(store)
        settings.setPin("1234")

        assertFalse(settings.setDuressPin("1234")) // same as unlock PIN: refused
        assertFalse(settings.duressPinEnabled.value)
        assertFalse(settings.isDuressPin("1234"))

        assertTrue(settings.setDuressPin("7777"))
        assertTrue(settings.duressPinEnabled.value)
        assertTrue(settings.isDuressPin("7777"))
        assertFalse(settings.isDuressPin("1234"))

        assertTrue(settings.setDuressPin(null))
        assertFalse(settings.duressPinEnabled.value)
        assertFalse(settings.isDuressPin("7777"))
    }

    @Test
    fun autoLockMinutesDefaultsToFiveAndClamps() {
        val settings = AppSettings(openStore())
        assertEquals(5, settings.pinAutoLockMinutes.value)
        settings.setPinAutoLockMinutes(99)
        assertEquals(30, settings.pinAutoLockMinutes.value)
        settings.setPinAutoLockMinutes(-3)
        assertEquals(0, settings.pinAutoLockMinutes.value)
        settings.setPinAutoLockMinutes(12)
        assertEquals(12, settings.pinAutoLockMinutes.value)
    }

    @Test
    fun screenTimeBanksRollsOverAndHonoursGrace() {
        val store = openStore()
        val settings = AppSettings(store)
        settings.setScreenTimeMinutes(1) // 60 s/day

        // Disabled by default: never over the limit.
        settings.addScreenTimeSeconds(3_600, today = "2026-12-29")
        assertFalse(settings.isScreenTimeOverLimit(nowMs = 5_000L, today = "2026-12-29"))

        settings.setScreenTimeEnabled(true)
        assertTrue(settings.isScreenTimeOverLimit(nowMs = 5_000L, today = "2026-12-29"))

        // A new day starts a fresh bucket.
        assertEquals(0L, settings.screenTimeUsedSeconds("2026-12-30"))
        assertFalse(settings.isScreenTimeOverLimit(nowMs = 5_000L, today = "2026-12-30"))

        // Banking accumulates within the day.
        settings.addScreenTimeSeconds(30, today = "2026-12-30")
        assertEquals(30L, settings.screenTimeUsedSeconds("2026-12-30"))
        assertFalse(settings.isScreenTimeOverLimit(nowMs = 5_000L, today = "2026-12-30"))
        settings.addScreenTimeSeconds(30, today = "2026-12-30")
        assertTrue(settings.isScreenTimeOverLimit(nowMs = 5_000L, today = "2026-12-30"))

        // Parental grace overrides until it expires.
        settings.grantScreenTimeGrace(nowMs = 5_000L)
        assertFalse(settings.isScreenTimeOverLimit(nowMs = 6_000L, today = "2026-12-30"))
        assertTrue(
            settings.isScreenTimeOverLimit(
                nowMs = 5_000L + AppSettings.SCREEN_TIME_GRACE_MS + 1,
                today = "2026-12-30",
            ),
        )
    }

    // ── Wipe registry + AppCore.wipeAll integration ─────────────────────────

    @Test
    fun wipeScopeRegistryHasStableUniqueIds() {
        assertEquals(WipeScopes.ids.size, WipeScopes.ids.toSet().size)
        assertEquals(
            setOf("accounts", "events", "notes", "profiles", "settings", "media", "network", "logs"),
            WipeScopes.ids.toSet(),
        )
        assertTrue(WipeScopes.scopes.all { it.label.isNotBlank() })
    }

    @Test
    fun wipeAllClearsEveryScopeAndUnlocks() = runBlocking {
        runCatching { DesktopDatabase.current().close() }
        val dir = tmp.newFolder("wipe")
        val app = AppCore(dir)
        db = app.db

        // Seed each scope.
        app.settings.setPin("1234")
        app.settings.setDuressPin("9999")
        repeat(5) { app.settings.verifyPinThrottled("0000") } // limiter state present
        app.settings.setScreenTimeEnabled(true)
        app.settings.addScreenTimeSeconds(600)
        app.profiles.put("a".repeat(64), """{"name":"wipe-test"}""")
        val mediaFile = File(dir, "media/blob.bin").apply {
            parentFile.mkdirs()
            writeBytes(byteArrayOf(1, 2, 3))
        }
        assertTrue(app.settings.pinRetryAfterMillis > 0)
        assertTrue(app.settings.screenTimeUsedSeconds() >= 600)
        assertFalse(app.profiles.profile("a".repeat(64)) == null)

        app.wipeAll()

        // settings scope: PIN, duress, limiter, screen-time all gone.
        assertFalse(app.settings.hasPin())
        assertFalse(app.settings.pinEnabled.value)
        assertFalse(app.settings.duressPinEnabled.value)
        assertFalse(app.settings.isDuressPin("9999"))
        assertEquals(0L, app.settings.pinRetryAfterMillis)
        assertFalse(app.settings.screenTimeEnabled.value)
        assertEquals(0L, app.settings.screenTimeUsedSeconds())

        // profiles + media scopes.
        assertNull(app.profiles.profile("a".repeat(64)))
        assertFalse(mediaFile.exists())

        // App ends unlocked in fresh-install state.
        assertFalse(app.locked.value)
        assertEquals(LockReason.NONE, app.lockReason.value)
        Unit
    }
}
