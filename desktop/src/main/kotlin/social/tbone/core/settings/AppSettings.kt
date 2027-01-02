package social.tbone.core.settings

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import social.tbone.core.security.PinAttemptLimiter
import social.tbone.core.store.SettingsStore

enum class ThemeMode(val prefValue: String, val label: String) {
    LIGHT("light", "LIGHT"),
    DARK("dark", "DARK"),
    CREAM("cream", "CREAM"),
    ;

    val isDark: Boolean get() = this == DARK

    companion object {
        fun fromPref(v: String?): ThemeMode = entries.firstOrNull { it.prefValue == v } ?: DARK
    }
}

enum class ImageLoadMode(val prefValue: String, val label: String) {
    OFF("off", "OFF"),
    ON("on", "ON"),
    LOW("low", "LOW"),
    ;

    companion object {
        fun fromPref(v: String?): ImageLoadMode = entries.firstOrNull { it.prefValue == v } ?: ON
    }
}

enum class AvatarMode(val prefValue: String, val label: String) {
    INITIAL("initial", "INITIAL"),
    LOW("low", "LOW"),
    REGULAR("regular", "REGULAR"),
    ;

    companion object {
        fun fromPref(v: String?): AvatarMode = entries.firstOrNull { it.prefValue == v } ?: REGULAR
    }
}

/**
 * Where Tor comes from when [AppSettings.torEnabled] is on. Desktop extension
 * (upstream Android only has the on/off + kill-switch booleans, because Orbot
 * is a separate app): BUNDLED means the app manages its own tor process;
 * PROXY means "use a Tor the user already runs" (127.0.0.1:8118/9050/9150).
 */
enum class TorMode(val prefValue: String, val label: String) {
    BUNDLED("bundled", "BUNDLED"),
    PROXY("proxy", "PROXY"),
    ;

    companion object {
        fun fromPref(v: String?): TorMode = entries.firstOrNull { it.prefValue == v } ?: BUNDLED
    }
}

/**
 * Typed app settings — desktop port of upstream's `AppSettings`.
 *
 * Upstream exposed each preference as a `StateFlow` over DataStore. The port
 * keeps that surface (so screen code reads the same way) but backs it with the
 * SQLite `prefs` table through [SettingsStore]. Every key name is upstream's.
 */
class AppSettings(private val store: SettingsStore) {

    // ── Appearance ────────────────────────────────────────────────────────────
    private val _themeMode = MutableStateFlow(ThemeMode.fromPref(store.getString(KEY_THEME_MODE)))
    val themeMode: StateFlow<ThemeMode> = _themeMode.asStateFlow()

    private val _accentColor = MutableStateFlow(store.getString(KEY_ACCENT_COLOR))
    val accentColor: StateFlow<String?> = _accentColor.asStateFlow()

    // ── Privacy / transport ───────────────────────────────────────────────────
    private val _torEnabled = MutableStateFlow(store.getBoolean(KEY_TOR, false))
    val torEnabled: StateFlow<Boolean> = _torEnabled.asStateFlow()

    private val _torExplicitlySet = MutableStateFlow(store.getBoolean(KEY_TOR_SET, false))
    val torExplicitlySet: StateFlow<Boolean> = _torExplicitlySet.asStateFlow()

    /**
     * Upstream's `tor_kill_switch` key. On Android it defaults off and only
     * gates the Blossom-upload preflight (its UI says so plainly). On desktop
     * the app routes relays+media itself, so the switch is network-wide here:
     * when Tor is on but no proxy answers, connecting is refused instead of
     * silently falling back to the clearnet. Turning it off restores an
     * explicit, labelled clearnet fallback.
     *
     * Default (user correction, 2026-12-29): ON only when Tor is actually
     * configured on this device, OFF otherwise — AppCore seeds the persisted
     * value via [seedTorKillSwitchDefault] at start-up. Until seeded (or for
     * a standalone AppSettings) the unseeded default is off.
     */
    private val _torKillSwitch = MutableStateFlow(store.getBoolean(KEY_TOR_KILL_SWITCH, false))
    val torKillSwitch: StateFlow<Boolean> = _torKillSwitch.asStateFlow()

    private val _torMode = MutableStateFlow(TorMode.fromPref(store.getString(KEY_TOR_MODE)))
    val torMode: StateFlow<TorMode> = _torMode.asStateFlow()

    /** Show OS desktop notifications for new in-app activity (F6). Default on;
     *  a no-op notifier is used where the platform has none. */
    private val _osNotifications = MutableStateFlow(store.getBoolean(KEY_OS_NOTIFICATIONS, true))
    val osNotifications: StateFlow<Boolean> = _osNotifications.asStateFlow()

    /** Ask before opening http(s) links in the browser (F4; upstream
     *  `confirm_external_links`, default off there too). */
    private val _confirmExternalLinks = MutableStateFlow(store.getBoolean(KEY_CONFIRM_LINKS, false))
    val confirmExternalLinks: StateFlow<Boolean> = _confirmExternalLinks.asStateFlow()

    /** Add a ["client","T-Bone"] tag to signed events (F4; upstream
     *  `client_tag_enabled`, default on there too; never on PoW events). */
    private val _clientTagEnabled = MutableStateFlow(store.getBoolean(KEY_CLIENT_TAG, true))
    val clientTagEnabled: StateFlow<Boolean> = _clientTagEnabled.asStateFlow()

    // ── Media ─────────────────────────────────────────────────────────────────
    private val _imageLoadMode = MutableStateFlow(ImageLoadMode.fromPref(store.getString(KEY_IMAGE_MODE)))
    val imageLoadMode: StateFlow<ImageLoadMode> = _imageLoadMode.asStateFlow()

    private val _avatarMode = MutableStateFlow(AvatarMode.fromPref(store.getString(KEY_AVATAR_MODE)))
    val avatarMode: StateFlow<AvatarMode> = _avatarMode.asStateFlow()

    /** Media-cache size preset (F4; see [CachePreset]). Default BALANCED,
     *  mirroring upstream's `DEFAULT_CACHE_PRESET`. */
    private val _cachePreset = MutableStateFlow(CachePreset.fromPref(store.getString(KEY_CACHE_PRESET)))
    val cachePreset: StateFlow<CachePreset> = _cachePreset.asStateFlow()

    // ── Content filtering ─────────────────────────────────────────────────────
    private val _blockedPubkeys = MutableStateFlow(store.getStringSet(KEY_BLOCKED))
    val blockedPubkeys: StateFlow<Set<String>> = _blockedPubkeys.asStateFlow()

    private val _hideNsfw = MutableStateFlow(store.getBoolean(KEY_HIDE_NSFW, false))
    val hideNsfw: StateFlow<Boolean> = _hideNsfw.asStateFlow()

    private val _bleepWords = MutableStateFlow(store.getStringSet(KEY_BLEEP))
    val bleepWords: StateFlow<Set<String>> = _bleepWords.asStateFlow()

    private val _hideWords = MutableStateFlow(store.getStringSet(KEY_HIDE_WORDS))
    val hideWords: StateFlow<Set<String>> = _hideWords.asStateFlow()

    // ── Notifications / app lock ──────────────────────────────────────────────
    private val _lastViewedNotificationsAt = MutableStateFlow(store.getLong(KEY_LAST_NOTIF, 0L))
    val lastViewedNotificationsAt: StateFlow<Long> = _lastViewedNotificationsAt.asStateFlow()

    private val _pinEnabled = MutableStateFlow(store.getBoolean(KEY_PIN_ENABLED, false))
    val pinEnabled: StateFlow<Boolean> = _pinEnabled.asStateFlow()

    private val _duressPinEnabled = MutableStateFlow(store.getBoolean(KEY_DURESS_ENABLED, false))
    val duressPinEnabled: StateFlow<Boolean> = _duressPinEnabled.asStateFlow()

    /**
     * Idle auto-lock timeout in minutes (G0.3; upstream `pin_auto_lock_minutes`,
     * default 5). Desktop deviation, stated: upstream's value is a
     * background/foreground grace (1–30); a desktop window has no such
     * lifecycle, so the value is an *idle* timeout and 0 additionally means
     * "never" here.
     */
    private val _pinAutoLockMinutes = MutableStateFlow(
        store.getInt(KEY_PIN_AUTO_LOCK, DEFAULT_PIN_AUTO_LOCK_MINUTES).coerceIn(0, 30),
    )
    val pinAutoLockMinutes: StateFlow<Int> = _pinAutoLockMinutes.asStateFlow()

    /** Persistent wrong-PIN throttle (G0.3); prefix "app" (Toolbox gets its own at G6.1). */
    val pinAttemptLimiter = PinAttemptLimiter(store, "app")

    /** Milliseconds until another PIN attempt is allowed (0 = now). */
    val pinRetryAfterMillis: Long get() = pinAttemptLimiter.remainingMillis()

    // ── Screen time (parental daily limit; upstream ScreenTimeManager) ──────
    private val _screenTimeEnabled = MutableStateFlow(store.getBoolean(KEY_ST_ENABLED, false))
    val screenTimeEnabled: StateFlow<Boolean> = _screenTimeEnabled.asStateFlow()

    private val _screenTimeMinutes = MutableStateFlow(
        store.getInt(KEY_ST_MINUTES, DEFAULT_SCREEN_TIME_MINUTES).coerceIn(1, 24 * 60),
    )
    val screenTimeMinutes: StateFlow<Int> = _screenTimeMinutes.asStateFlow()

    private val _notificationEnabledTypes = MutableStateFlow(store.getStringSet(KEY_NOTIF_TYPES))
    val notificationEnabledTypes: StateFlow<Set<String>> = _notificationEnabledTypes.asStateFlow()

    // Setters (write-through, mirroring upstream's setters) ────────────────────

    fun setThemeMode(mode: ThemeMode) {
        store.putString(KEY_THEME_MODE, mode.prefValue); _themeMode.value = mode
    }

    fun setAccentColor(hex: String?) {
        store.putString(KEY_ACCENT_COLOR, hex); _accentColor.value = hex
    }

    fun setTorEnabled(enabled: Boolean) {
        store.putBoolean(KEY_TOR, enabled)
        store.putBoolean(KEY_TOR_SET, true)
        _torEnabled.value = enabled
        _torExplicitlySet.value = true
    }

    fun setTorKillSwitch(enabled: Boolean) {
        store.putBoolean(KEY_TOR_KILL_SWITCH, enabled)
        _torKillSwitch.value = enabled
    }

    /**
     * Seeds the kill-switch default once, before the user has ever chosen:
     * ON when Tor is configured on this device ([torConfigured]), otherwise
     * left off *without persisting* — so installing/providing a tor binary
     * later still seeds ON at the next start. A persisted user choice is
     * never overwritten.
     */
    fun seedTorKillSwitchDefault(torConfigured: Boolean) {
        if (store.has(KEY_TOR_KILL_SWITCH)) return
        if (torConfigured) setTorKillSwitch(true)
    }

    fun setTorMode(mode: TorMode) {
        store.putString(KEY_TOR_MODE, mode.prefValue)
        _torMode.value = mode
    }

    fun setOsNotifications(enabled: Boolean) {
        store.putBoolean(KEY_OS_NOTIFICATIONS, enabled)
        _osNotifications.value = enabled
    }

    fun setConfirmExternalLinks(enabled: Boolean) {
        store.putBoolean(KEY_CONFIRM_LINKS, enabled)
        _confirmExternalLinks.value = enabled
    }

    fun setClientTagEnabled(enabled: Boolean) {
        store.putBoolean(KEY_CLIENT_TAG, enabled)
        _clientTagEnabled.value = enabled
    }

    fun setCachePreset(preset: CachePreset) {
        store.putString(KEY_CACHE_PRESET, preset.prefValue)
        _cachePreset.value = preset
    }

    fun setImageLoadMode(mode: ImageLoadMode) {
        store.putString(KEY_IMAGE_MODE, mode.prefValue); _imageLoadMode.value = mode
    }

    fun setAvatarMode(mode: AvatarMode) {
        store.putString(KEY_AVATAR_MODE, mode.prefValue); _avatarMode.value = mode
    }

    fun setBlocked(pubkeys: Set<String>) {
        store.putStringSet(KEY_BLOCKED, pubkeys); _blockedPubkeys.value = pubkeys
    }

    fun block(pubkey: String) = setBlocked(_blockedPubkeys.value + pubkey)
    fun unblock(pubkey: String) = setBlocked(_blockedPubkeys.value - pubkey)
    fun isBlocked(pubkey: String) = pubkey in _blockedPubkeys.value

    fun setHideNsfw(hide: Boolean) {
        store.putBoolean(KEY_HIDE_NSFW, hide); _hideNsfw.value = hide
    }

    fun setBleepWords(words: Set<String>) {
        store.putStringSet(KEY_BLEEP, words); _bleepWords.value = words
    }

    fun setHideWords(words: Set<String>) {
        store.putStringSet(KEY_HIDE_WORDS, words); _hideWords.value = words
    }

    fun setLastViewedNotificationsAt(ts: Long) {
        store.putLong(KEY_LAST_NOTIF, ts); _lastViewedNotificationsAt.value = ts
    }

    fun setNotificationEnabledTypes(types: Set<String>) {
        store.putStringSet(KEY_NOTIF_TYPES, types); _notificationEnabledTypes.value = types
    }

    /** Sets or clears the lock-screen PIN. Only a salted hash is stored, as upstream. */
    fun setPin(pin: String?) {
        if (pin.isNullOrBlank()) {
            store.remove(KEY_PIN_HASH); store.putBoolean(KEY_PIN_ENABLED, false)
            _pinEnabled.value = false
        } else {
            store.putString(KEY_PIN_HASH, PinHash.hash(pin))
            store.putBoolean(KEY_PIN_ENABLED, true)
            _pinEnabled.value = true
            pinAttemptLimiter.reset()
        }
    }

    fun verifyPin(pin: String): Boolean {
        val stored = store.getString(KEY_PIN_HASH) ?: return false
        return PinHash.verify(pin, stored)
    }

    /**
     * Throttled verification (G0.3): refuses while a lockout is running,
     * counts failures into the persistent limiter, resets on success.
     * Callers must check [isDuressPin] first — duress is never throttled.
     */
    fun verifyPinThrottled(pin: String): Boolean {
        if (pinAttemptLimiter.remainingMillis() > 0L) return false
        val ok = verifyPin(pin)
        if (ok) pinAttemptLimiter.reset() else pinAttemptLimiter.failure()
        return ok
    }

    fun hasPin(): Boolean = store.getString(KEY_PIN_HASH) != null

    fun setPinAutoLockMinutes(minutes: Int) {
        val safe = minutes.coerceIn(0, 30)
        store.putInt(KEY_PIN_AUTO_LOCK, safe)
        _pinAutoLockMinutes.value = safe
    }

    /** True when the entered PIN matches the duress PIN (wipe instead of unlock). */
    fun isDuressPin(pin: String): Boolean {
        if (!_duressPinEnabled.value) return false
        val stored = store.getString(KEY_DURESS_HASH) ?: return false
        return PinHash.verify(pin, stored)
    }

    /**
     * Sets or clears the duress PIN. Returns false (and changes nothing) when
     * [pin] equals the unlock PIN — upstream's rule, so the two can never be
     * confused at the lock screen.
     */
    fun setDuressPin(pin: String?): Boolean {
        if (pin.isNullOrBlank()) {
            store.remove(KEY_DURESS_HASH)
            store.putBoolean(KEY_DURESS_ENABLED, false)
            _duressPinEnabled.value = false
            return true
        }
        if (verifyPin(pin)) return false
        store.putString(KEY_DURESS_HASH, PinHash.hash(pin))
        store.putBoolean(KEY_DURESS_ENABLED, true)
        _duressPinEnabled.value = true
        return true
    }

    // ── Screen-time storage (banked seconds per local date) ─────────────────

    fun setScreenTimeEnabled(enabled: Boolean) {
        store.putBoolean(KEY_ST_ENABLED, enabled)
        _screenTimeEnabled.value = enabled
    }

    fun setScreenTimeMinutes(minutes: Int) {
        val safe = minutes.coerceIn(1, 24 * 60)
        store.putInt(KEY_ST_MINUTES, safe)
        _screenTimeMinutes.value = safe
    }

    /** Seconds banked for [today] (0 when the stored bucket is a previous day). */
    fun screenTimeUsedSeconds(today: String = todayString()): Long =
        if (store.getString(KEY_ST_DATE) == today) store.getLong(KEY_ST_USED, 0L) else 0L

    /** Banks elapsed seconds into today's bucket, rolling over at midnight. */
    fun addScreenTimeSeconds(seconds: Long, today: String = todayString()) {
        if (seconds <= 0L) return
        val base = screenTimeUsedSeconds(today)
        store.putString(KEY_ST_DATE, today)
        store.putLong(KEY_ST_USED, base + seconds)
    }

    fun screenTimeGraceUntil(): Long = store.getLong(KEY_ST_GRACE_UNTIL, 0L)

    /** Grants the upstream 30-minute grace after a parental (correct-PIN) unlock. */
    fun grantScreenTimeGrace(nowMs: Long = System.currentTimeMillis()) {
        store.putLong(KEY_ST_GRACE_UNTIL, nowMs + SCREEN_TIME_GRACE_MS)
    }

    fun isScreenTimeOverLimit(
        nowMs: Long = System.currentTimeMillis(),
        today: String = todayString(),
    ): Boolean {
        if (!_screenTimeEnabled.value) return false
        if (nowMs < screenTimeGraceUntil()) return false
        return screenTimeUsedSeconds(today) >= _screenTimeMinutes.value * 60L
    }

    /**
     * Re-reads the lock-related flows after a raw store wipe (`clearAll`
     * bypasses these setters), so in-memory state matches the empty store.
     */
    fun refreshLockStateFromStore() {
        _pinEnabled.value = store.getBoolean(KEY_PIN_ENABLED, false)
        _duressPinEnabled.value = store.getBoolean(KEY_DURESS_ENABLED, false)
        _pinAutoLockMinutes.value =
            store.getInt(KEY_PIN_AUTO_LOCK, DEFAULT_PIN_AUTO_LOCK_MINUTES).coerceIn(0, 30)
        _screenTimeEnabled.value = store.getBoolean(KEY_ST_ENABLED, false)
        _screenTimeMinutes.value =
            store.getInt(KEY_ST_MINUTES, DEFAULT_SCREEN_TIME_MINUTES).coerceIn(1, 24 * 60)
    }

    private fun todayString(): String = java.time.LocalDate.now().toString()

    companion object {
        const val KEY_THEME_MODE = "theme_mode"
        const val KEY_ACCENT_COLOR = "accent_color"
        const val KEY_TOR = "tor_enabled"
        const val KEY_TOR_KILL_SWITCH = "tor_kill_switch"
        const val KEY_TOR_MODE = "tor_mode"
        const val KEY_OS_NOTIFICATIONS = "os_notifications"
        const val KEY_CONFIRM_LINKS = "confirm_external_links"
        const val KEY_CLIENT_TAG = "client_tag_enabled"
        const val KEY_CACHE_PRESET = "cache_preset"
        const val KEY_TOR_SET = "tor_explicitly_set"
        const val KEY_IMAGE_MODE = "image_load_mode"
        const val KEY_AVATAR_MODE = "avatar_mode"
        const val KEY_BLOCKED = "blocked_pubkeys"
        const val KEY_HIDE_NSFW = "hide_nsfw"
        const val KEY_BLEEP = "bleep_words"
        const val KEY_HIDE_WORDS = "hide_words"
        const val KEY_LAST_NOTIF = "last_viewed_notifications_at"
        const val KEY_NOTIF_TYPES = "notification_enabled_types"
        const val KEY_PIN_ENABLED = "pin_enabled"
        const val KEY_PIN_HASH = "pin_hash"
        const val KEY_DURESS_ENABLED = "duress_pin_enabled"
        const val KEY_DURESS_HASH = "duress_pin_hash"
        const val KEY_PIN_AUTO_LOCK = "pin_auto_lock_minutes"
        const val KEY_ST_ENABLED = "screen_time_enabled"
        const val KEY_ST_MINUTES = "screen_time_minutes"
        const val KEY_ST_DATE = "screen_time_date"
        const val KEY_ST_USED = "screen_time_used_seconds"
        const val KEY_ST_GRACE_UNTIL = "screen_time_grace_until"
        const val DEFAULT_PIN_AUTO_LOCK_MINUTES = 5
        const val DEFAULT_SCREEN_TIME_MINUTES = 120
        const val SCREEN_TIME_GRACE_MS = 30L * 60L * 1000L
    }
}

/**
 * PIN hashing for the desktop app lock.
 *
 * Upstream stored a hash produced on-device (the Android build used a salted
 * SHA-256 of the PIN). The desktop port uses PBKDF2-HMAC-SHA256 with a random
 * salt and 120k iterations, stored as `pbkdf2$<iterations>$<saltB64>$<hashB64>`.
 */
object PinHash {
    private const val ITERATIONS = 120_000
    private const val KEY_LEN = 32

    fun hash(pin: String): String {
        val salt = ByteArray(16).also { java.security.SecureRandom().nextBytes(it) }
        val dk = pbkdf2(pin, salt, ITERATIONS)
        return "pbkdf2$$ITERATIONS$${b64(salt)}$${b64(dk)}"
    }

    fun verify(pin: String, stored: String): Boolean {
        val parts = stored.split('$')
        if (parts.size != 4 || parts[0] != "pbkdf2") return false
        val iterations = parts[1].toIntOrNull() ?: return false
        val salt = runCatching { java.util.Base64.getDecoder().decode(parts[2]) }.getOrNull() ?: return false
        val expected = runCatching { java.util.Base64.getDecoder().decode(parts[3]) }.getOrNull() ?: return false
        val actual = pbkdf2(pin, salt, iterations)
        return java.security.MessageDigest.isEqual(actual, expected)
    }

    private fun pbkdf2(pin: String, salt: ByteArray, iterations: Int): ByteArray {
        val spec = javax.crypto.spec.PBEKeySpec(pin.toCharArray(), salt, iterations, KEY_LEN * 8)
        return javax.crypto.SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            .generateSecret(spec).encoded
    }

    private fun b64(b: ByteArray) = java.util.Base64.getEncoder().encodeToString(b)
}
