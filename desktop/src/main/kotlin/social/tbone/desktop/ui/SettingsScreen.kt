package social.tbone.desktop.ui

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import social.tbone.core.net.Transport
import social.tbone.core.settings.AvatarMode
import social.tbone.core.settings.CachePreset
import social.tbone.core.settings.SettingsCatalog
import social.tbone.core.settings.ImageLoadMode
import social.tbone.core.settings.OrbotHelper
import social.tbone.core.settings.ThemeMode
import social.tbone.core.settings.ThemeMode.CREAM
import social.tbone.core.settings.ThemeMode.DARK
import social.tbone.core.settings.ThemeMode.LIGHT
import social.tbone.core.settings.TorMode
import social.tbone.desktop.app.AppCore
import social.tbone.desktop.app.DesktopUx
import social.tbone.desktop.app.DiagnosticsDialog
import social.tbone.desktop.app.NotifKind
import social.tbone.desktop.app.launchAction

/**
 * Settings — port of upstream's `SettingsScreen`, restricted to the settings that
 * mean something on a desktop, with the Android-only ones called out instead of
 * silently missing.
 *
 * A search field (F4, via SettingsCatalog) filters sections by keyword —
 * searching never unlocks PIN-gated controls.
 *
 * Sections kept: appearance (light/dark/cream + accent), media (inline images,
 * avatar style), privacy (Tor/proxy status, app lock PIN), content filters
 * (blocked pubkeys, NSFW, hidden and bleeped words), relays (add/remove, publish
 * NIP-65), notifications, account (signer type, key state), and data (wipe,
 * cache, log path, version/build info).
 */
@Composable
fun SettingsScreen(app: AppCore, onLock: () -> Unit) {
    val theme by app.settings.themeMode.collectAsState()
    val accent by app.settings.accentColor.collectAsState()
    val tor by app.settings.torEnabled.collectAsState()
    val torKill by app.settings.torKillSwitch.collectAsState()
    val torMode by app.settings.torMode.collectAsState()
    val osNotifications by app.settings.osNotifications.collectAsState()
    val notifTypes by app.settings.notificationEnabledTypes.collectAsState()
    val imageMode by app.settings.imageLoadMode.collectAsState()
    val avatarMode by app.settings.avatarMode.collectAsState()
    val blocked by app.settings.blockedPubkeys.collectAsState()
    val hideNsfw by app.settings.hideNsfw.collectAsState()
    val hideWords by app.settings.hideWords.collectAsState()
    val bleepWords by app.settings.bleepWords.collectAsState()
    val account by app.accounts.activeAccount.collectAsState()
    val relayStatuses by app.relayStatuses.collectAsState()
    val transport by app.transportStatus.collectAsState()
    val cachePreset by app.settings.cachePreset.collectAsState()
    val confirmLinks by app.settings.confirmExternalLinks.collectAsState()
    val clientTag by app.settings.clientTagEnabled.collectAsState()
    val pinAutoLock by app.settings.pinAutoLockMinutes.collectAsState()
    val duressOn by app.settings.duressPinEnabled.collectAsState()
    val stEnabled by app.settings.screenTimeEnabled.collectAsState()
    val stMinutes by app.settings.screenTimeMinutes.collectAsState()

    var newRelay by remember { mutableStateOf("") }
    var newBlock by remember { mutableStateOf("") }
    var newHide by remember { mutableStateOf("") }
    var newBleep by remember { mutableStateOf("") }
    var pinEntry by remember { mutableStateOf("") }
    var duressEntry by remember { mutableStateOf("") }
    var message by remember { mutableStateOf<String?>(null) }
    var confirmWipe by remember { mutableStateOf(false) }
    var backupPass by remember { mutableStateOf("") }
    var settingsQuery by remember { mutableStateOf("") }
    var showDiagnostics by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(18.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("SETTINGS", style = Type.title, color = colors.text)
            Spacer(Modifier.width(16.dp))
            BoneTextField(settingsQuery, { settingsQuery = it }, Modifier.width(260.dp), placeholder = "search settings…")
            Spacer(Modifier.weight(1f))
            message?.let { Text(it, style = Type.metaDim, color = colors.textDim) }
        }
        Rule()
        // F5 diagnostics dialog (mounted here so section search-filtering can't hide it).
        if (showDiagnostics) {
            DiagnosticsDialog(app, onMessage = { message = it }) { showDiagnostics = false }
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(18.dp)) {

            // ── Appearance ────────────────────────────────────────────────────
            if (SettingsCatalog.matches(SettingsCatalog.APPEARANCE, settingsQuery)) {
            SectionLabel("appearance")
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(LIGHT, DARK, CREAM).forEach { m ->
                    BoneButton(m.label, primary = theme == m) { app.settings.setThemeMode(m) }
                }
                Spacer(Modifier.width(10.dp))
                SectionLabel("accent", Modifier.align(Alignment.CenterVertically))
                Spacer(Modifier.width(8.dp))
                listOf("#7FDE6B", "#82C8FF", "#E89A4A", "#D96A5A", "#C79BFF").forEach { hex ->
                    val c = parseHexColor(hex)!!
                    Box(
                        Modifier
                            .width(26.dp)
                            .height(26.dp)
                            .background(c)
                            .clickable { app.settings.setAccentColor(hex) }
                    )
                }
                BoneButton("reset") { app.settings.setAccentColor(null) }
            }
            Spacer(Modifier.height(16.dp))
            }

            // ── Media ─────────────────────────────────────────────────────────
            if (SettingsCatalog.matches(SettingsCatalog.MEDIA, settingsQuery)) {
            SectionLabel("media")
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                SectionLabel("inline images", Modifier.width(120.dp))
                ImageLoadMode.entries.forEach { m ->
                    BoneButton(m.label, primary = imageMode == m) { app.settings.setImageLoadMode(m) }
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                SectionLabel("avatars", Modifier.width(120.dp))
                AvatarMode.entries.forEach { m ->
                    BoneButton(m.label, primary = avatarMode == m) { app.settings.setAvatarMode(m) }
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                SectionLabel("cache preset", Modifier.width(120.dp))
                CachePreset.entries.forEach { p ->
                    BoneButton(p.shortLabel, primary = cachePreset == p) { app.settings.setCachePreset(p) }
                }
            }
            Spacer(Modifier.height(6.dp))
            Text(
                "${cachePreset.summary} · ${cachePreset.approxTotalLabel} total budget. " +
                    "Oldest cached images are evicted first when the cap is exceeded.",
                style = Type.caption, color = colors.textMute,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                "Animated (GIF) avatars are not supported on desktop: the JVM image " +
                    "pipeline decodes still frames only, so animation is shown as a still.",
                style = Type.caption, color = colors.textMute,
            )
            Spacer(Modifier.height(16.dp))
            }

            // ── Privacy ───────────────────────────────────────────────────────
            if (SettingsCatalog.matches(SettingsCatalog.PRIVACY, settingsQuery)) {
            SectionLabel("privacy")
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                BoneButton(if (tor) "tor: on" else "tor: off", primary = tor) {
                    app.settings.setTorEnabled(!tor)
                }
                Spacer(Modifier.width(10.dp))
                BoneButton("probe proxy") {
                    app.scope.launch {
                        val probe = Transport.detectProxy()
                        message = if (probe == null) "no local proxy on 8118/9050/9150"
                        else "found ${probe.kind} on 127.0.0.1:${probe.port}"
                    }
                }
                Spacer(Modifier.width(12.dp))
                Text(transport.ifBlank { "transport unknown" }, style = Type.metaDim, color = colors.textDim)
            }
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                BoneButton(if (torKill) "kill switch: on" else "kill switch: off", primary = torKill) {
                    app.settings.setTorKillSwitch(!torKill)
                }
                Spacer(Modifier.width(10.dp))
                BoneButton("tor source: ${torMode.label.lowercase()}") {
                    val next = if (torMode == TorMode.BUNDLED) TorMode.PROXY else TorMode.BUNDLED
                    app.settings.setTorMode(next)
                    message = if (next == TorMode.BUNDLED) {
                        "tor source: bundled (app-managed tor process)"
                    } else {
                        "tor source: proxy (a Tor you run yourself)"
                    }
                }
            }
            Spacer(Modifier.height(6.dp))
            Text(
                "Bundled mode starts the app's own tor process (install one via your distro, " +
                    "e.g. `sudo apt install tor`, or drop a binary at <data-dir>/tor/tor). Proxy " +
                    "mode uses a Tor you run: 127.0.0.1:8118 (HTTP CONNECT, no DNS leak) or " +
                    "9050/9150 (SOCKS). With the kill switch on (the default when Tor is " +
                    "configured on this device; off by default when it isn't), Tor-on with no proxy " +
                    "answering blocks relay and media traffic — it never silently falls back " +
                    "to the clearnet. Switch it off and the status row says FALLBACK when that happens.",
                style = Type.caption, color = colors.textMute,
            )
            Spacer(Modifier.height(4.dp))
            Text(app.masterKeyBackendLabel, style = Type.caption, color = colors.textMute)
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                BoneButton(if (confirmLinks) "confirm links: on" else "confirm links: off", primary = confirmLinks) {
                    app.settings.setConfirmExternalLinks(!confirmLinks)
                }
                BoneButton(if (clientTag) "client tag: on" else "client tag: off", primary = clientTag) {
                    app.settings.setClientTagEnabled(!clientTag)
                }
            }
            Spacer(Modifier.height(6.dp))
            Text(
                "Confirm links asks before opening http(s) links in your browser. " +
                    "The client tag adds a [\"client\",\"T-Bone\"] tag to notes you publish " +
                    "(never on proof-of-work notes, whose tags are part of the proof).",
                style = Type.caption, color = colors.textMute,
            )
            Spacer(Modifier.height(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                SectionLabel("app lock pin", Modifier.width(120.dp))
                BoneTextField(pinEntry, { pinEntry = it }, Modifier.width(160.dp), placeholder = "4+ digits")
                Spacer(Modifier.width(8.dp))
                BoneButton("set") {
                    if (pinEntry.length >= 4) {
                        app.settings.setPin(pinEntry)
                        pinEntry = ""
                        message = "PIN set — the lock screen appears on next start and via 'lock'."
                    } else message = "PIN must be at least 4 characters"
                }
                Spacer(Modifier.width(6.dp))
                BoneButton("clear") { app.settings.setPin(null); message = "PIN cleared" }
                Spacer(Modifier.width(6.dp))
                if (app.settings.hasPin()) BoneButton("lock now") { onLock() }
            }
            Spacer(Modifier.height(6.dp))
            Text(
                "The PIN is stored as PBKDF2-HMAC-SHA256 (120k iterations, random salt). " +
                    "It gates the UI on this machine; it is not a disk-encryption substitute. " +
                    "Wrong PINs are throttled persistently (30s doubling to 15min after 5 tries) " +
                    "so a restart cannot shed the lockout.",
                style = Type.caption, color = colors.textMute,
            )
            Spacer(Modifier.height(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                SectionLabel("auto-lock after idle", Modifier.width(150.dp))
                BoneButton("−") { app.settings.setPinAutoLockMinutes(pinAutoLock - 1) }
                Spacer(Modifier.width(6.dp))
                Text(
                    if (pinAutoLock == 0) "never" else "$pinAutoLock min",
                    style = Type.caption, color = colors.text,
                )
                Spacer(Modifier.width(6.dp))
                BoneButton("+") { app.settings.setPinAutoLockMinutes(pinAutoLock + 1) }
                Spacer(Modifier.width(10.dp))
                Text(
                    "desktop idle timer (upstream locks on backgrounding; the window has no such lifecycle)",
                    style = Type.caption, color = colors.textMute,
                )
            }
            Spacer(Modifier.height(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                SectionLabel("duress pin", Modifier.width(120.dp))
                BoneTextField(duressEntry, { duressEntry = it }, Modifier.width(160.dp), placeholder = "4+ digits")
                Spacer(Modifier.width(8.dp))
                BoneButton("set") {
                    when {
                        duressEntry.length < 4 -> message = "duress PIN must be at least 4 characters"
                        app.settings.setDuressPin(duressEntry) -> {
                            duressEntry = ""
                            message = "duress PIN set — entering it at the lock screen wipes this install. It must differ from the unlock PIN."
                        }
                        else -> message = "duress PIN must differ from the unlock PIN"
                    }
                }
                Spacer(Modifier.width(6.dp))
                if (duressOn) BoneButton("clear") {
                    app.settings.setDuressPin(null)
                    message = "duress PIN cleared"
                }
                Spacer(Modifier.width(10.dp))
                Text(
                    if (duressOn) "active — wipes all local data when entered" else "not set",
                    style = Type.caption, color = colors.textMute,
                )
            }
            Spacer(Modifier.height(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                SectionLabel("screen time", Modifier.width(120.dp))
                BoneButton(if (stEnabled) "limit: on" else "limit: off", primary = stEnabled) {
                    app.settings.setScreenTimeEnabled(!stEnabled)
                }
                Spacer(Modifier.width(6.dp))
                BoneButton("−") { app.settings.setScreenTimeMinutes(stMinutes - 15) }
                Spacer(Modifier.width(6.dp))
                Text("${stMinutes} min/day", style = Type.caption, color = colors.text)
                Spacer(Modifier.width(6.dp))
                BoneButton("+") { app.settings.setScreenTimeMinutes(stMinutes + 15) }
            }
            Spacer(Modifier.height(6.dp))
            Text(
                "daily use allowance, banked while unlocked; at the limit the app locks and " +
                    "the parental PIN grants a 30-minute grace. used today: " +
                    "${app.settings.screenTimeUsedSeconds() / 3600}h ${(app.settings.screenTimeUsedSeconds() % 3600) / 60}m",
                style = Type.caption, color = colors.textMute,
            )
            Spacer(Modifier.height(16.dp))
            }

            // ── Content filters ───────────────────────────────────────────────
            if (SettingsCatalog.matches(SettingsCatalog.CONTENT_FILTERS, settingsQuery)) {
            SectionLabel("content filters")
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                BoneButton(if (hideNsfw) "nsfw: hidden" else "nsfw: shown", primary = hideNsfw) {
                    app.settings.setHideNsfw(!hideNsfw)
                }
                Spacer(Modifier.width(10.dp))
                Text("hides notes carrying a NIP-36 content-warning tag", style = Type.caption, color = colors.textMute)
            }
            Spacer(Modifier.height(10.dp))
            WordListEditor(
                label = "blocked pubkeys",
                values = blocked,
                placeholder = "npub or hex",
                onAdd = { raw ->
                    val pk = social.tbone.desktop.app.normalisePubkeyInput(raw)
                    if (pk != null) app.settings.block(pk) else message = "not a valid pubkey"
                },
                onRemove = { app.settings.unblock(it) },
            )
            WordListEditor(
                label = "hidden words (note removed)",
                values = hideWords,
                placeholder = "word",
                onAdd = { app.settings.setHideWords(hideWords + it.lowercase()) },
                onRemove = { app.settings.setHideWords(hideWords - it) },
            )
            WordListEditor(
                label = "bleeped words (masked)",
                values = bleepWords,
                placeholder = "word",
                onAdd = { app.settings.setBleepWords(bleepWords + it.lowercase()) },
                onRemove = { app.settings.setBleepWords(bleepWords - it) },
            )
            Spacer(Modifier.height(16.dp))
            }

            // ── Relays ────────────────────────────────────────────────────────
            if (SettingsCatalog.matches(SettingsCatalog.RELAYS, settingsQuery)) {
            SectionLabel("relays (nip-65)")
            Spacer(Modifier.height(8.dp))
            account?.relays?.forEach { url ->
                Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier
                            .width(6.dp)
                            .height(6.dp)
                            .background(
                                // Same always-green/red rule as the sidebar lights.
                                when (relayStatuses[url]) {
                                    social.tbone.core.nostr.relay.RelayStatus.CONNECTED -> colors.ok
                                    social.tbone.core.nostr.relay.RelayStatus.CONNECTING -> colors.danger
                                    social.tbone.core.nostr.relay.RelayStatus.DISCONNECTED -> colors.danger
                                    null -> colors.textMute
                                }
                            )
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(url, style = Type.metaDim, color = colors.textDim, modifier = Modifier.weight(1f))
                    BoneButton("remove") {
                        app.scope.launchAction { app.removeRelay(url); Result.success(Unit) }
                    }
                }
            }
            if (account?.relays.isNullOrEmpty()) {
                Text("Using the built-in default relays.", style = Type.caption, color = colors.textMute)
            }
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                BoneTextField(newRelay, { newRelay = it }, Modifier.weight(1f), placeholder = "wss://relay.example")
                Spacer(Modifier.width(8.dp))
                BoneButton("add relay") {
                    if (newRelay.startsWith("wss://") || newRelay.startsWith("ws://")) {
                        app.scope.launchAction { app.addRelay(newRelay.trim()); Result.success(Unit) }
                        newRelay = ""
                    } else message = "relay must start with wss:// or ws://"
                }
                Spacer(Modifier.width(8.dp))
                BoneButton("publish list") {
                    app.scope.launchAction {
                        app.publishRelayList().map { message = "published NIP-65 relay list" }
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
            }

            // ── Notifications ─────────────────────────────────────────────────
            if (SettingsCatalog.matches(SettingsCatalog.NOTIFICATIONS, settingsQuery)) {
            SectionLabel("notification types")
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                NotifKind.entries.forEach { k ->
                    // Must be the collected state, not .value: a raw StateFlow
                    // read doesn't subscribe this composition, so the buttons
                    // looked dead until some other flow (e.g. the OS toggle)
                    // happened to recompose the screen.
                    val enabled = notifTypes
                    val active = enabled.isEmpty() || k.label in enabled
                    BoneButton(k.label, primary = active) {
                        val next = if (enabled.isEmpty()) NotifKind.entries.map { it.label }.toSet() - k.label
                        else if (k.label in enabled) enabled - k.label else enabled + k.label
                        app.settings.setNotificationEnabledTypes(next)
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                BoneButton(if (osNotifications) "os notifications: on" else "os notifications: off", primary = osNotifications) {
                    app.settings.setOsNotifications(!osNotifications)
                }
                Spacer(Modifier.width(10.dp))
                Text(
                    "mirror new activity to OS notifications while the app runs (no push server, nothing while closed)",
                    style = Type.caption, color = colors.textMute,
                )
            }
            Spacer(Modifier.height(16.dp))
            }

            // ── Account / signer ──────────────────────────────────────────────
            if (SettingsCatalog.matches(SettingsCatalog.ACCOUNT, settingsQuery)) {
            SectionLabel("account")
            Spacer(Modifier.height(8.dp))
            if (account == null) {
                Text("No active account.", style = Type.metaDim, color = colors.textMute)
            } else {
                Text("pubkey  ${account!!.pubkey}", style = Type.metaDim, color = colors.textDim)
                Spacer(Modifier.height(4.dp))
                Text(
                    "signer  ${app.signerKindLabel.value ?: "unknown"}  ·  " +
                        if (app.accounts.hasPrivateKey(account!!.pubkey)) "key material present" else "no key material (read-only)",
                    style = Type.metaDim, color = colors.textDim,
                )
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    account!!.relays.let { }
                    BoneButton("remove account") {
                        app.scope.launchAction { app.removeAccount(account!!.pubkey); Result.success(Unit) }
                    }
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    "Amber Desktop signs via NIP-46 — add it as an nsecBunker account with " +
                        "its bunker:// URI. (NIP-55 is Amber's Android-only IPC and isn't " +
                        "used on desktop.)",
                    style = Type.caption, color = colors.textMute,
                )
            }
            Spacer(Modifier.height(16.dp))
            }

            // ── Data ──────────────────────────────────────────────────────────
            if (SettingsCatalog.matches(SettingsCatalog.DATA, settingsQuery)) {
            SectionLabel("data")
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                BoneButton("clear image cache") {
                    app.media.clearCache()
                    message = "image cache cleared"
                }
                Spacer(Modifier.width(6.dp))
                Text("${app.media.cacheSizeBytes() / 1024} KB on disk", style = Type.caption, color = colors.textMute)
                Spacer(Modifier.width(12.dp))
                BoneButton("share diagnostics…") { showDiagnostics = true }
                Spacer(Modifier.width(12.dp))
                BoneButton("open data folder") { DesktopUx.openInFileManager(app.dataDir) }
                Spacer(Modifier.width(12.dp))
                BoneButton(if (confirmWipe) "click again to WIPE" else "wipe all data") {
                    if (confirmWipe) {
                        app.scope.launchAction { app.wipeAll(); Result.success(Unit) }
                        confirmWipe = false
                        message = "all local data wiped"
                    } else confirmWipe = true
                }
            }
            Spacer(Modifier.height(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                BoneTextField(backupPass, { backupPass = it }, Modifier.width(220.dp), placeholder = "backup passphrase")
                Spacer(Modifier.width(8.dp))
                BoneButton("export backup") {
                    val pass = backupPass
                    app.scope.launch(Dispatchers.IO) {
                        val dest = DesktopUx.chooseSaveFile("Export backup", "tbone-backup.tbbackup") ?: return@launch
                        app.exportBackup(dest, pass).fold(
                            onSuccess = { message = "encrypted backup exported to ${dest.name}" },
                            onFailure = { message = "export failed: ${it.message}" },
                        )
                        backupPass = ""
                    }
                }
                Spacer(Modifier.width(8.dp))
                BoneButton("import backup") {
                    val pass = backupPass
                    app.scope.launch(Dispatchers.IO) {
                        val src = DesktopUx.chooseOpenFile("Import backup") ?: return@launch
                        app.importBackup(src, pass).fold(
                            onSuccess = { s ->
                                val skipped = s.attachmentsSkipped + s.calendarEventsSkipped
                                message = "backup imported: ${s.notesRestored} note(s), ${s.foldersRestored} folder(s)" +
                                    if (skipped > 0) {
                                        " (skipped $skipped attachment/calendar record(s) — not supported on desktop yet)"
                                    } else {
                                        ""
                                    }
                            },
                            onFailure = { message = "import failed: ${it.message}" },
                        )
                        backupPass = ""
                    }
                }
            }
            Spacer(Modifier.height(6.dp))
            Text(
                "Backups use the same encrypted T-Bone format as Android (notes + folders, " +
                    "passphrase-protected) and re-encrypt under this install's key on import. " +
                    "Import replaces the current vault.",
                style = Type.caption, color = colors.textMute,
            )
            Spacer(Modifier.height(16.dp))
            }

            if (SettingsCatalog.matching(settingsQuery).isEmpty()) {
                Text("no settings match \u201c$settingsQuery\u201d", style = Type.metaDim, color = colors.textMute)
                Spacer(Modifier.height(8.dp))
            }

            // ── About ─────────────────────────────────────────────────────────
            if (SettingsCatalog.matches(SettingsCatalog.ABOUT, settingsQuery)) {
            SectionLabel("about")
            Spacer(Modifier.height(8.dp))
            Text(
                "T-Bone Desktop 0.4.0 — a Compose Multiplatform port tracking upstream T-Bone 0.6.4 " +
                    "(MIT). Upstream lineage: daomah/bony → T-Bone (social.tbone) → this port.",
                style = Type.caption, color = colors.textMute,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                "Data directory: ${app.dataDir.absolutePath}",
                style = Type.caption, color = colors.textMute,
            )
            Spacer(Modifier.height(24.dp))
            }
        }
    }
}

@Composable
private fun WordListEditor(
    label: String,
    values: Set<String>,
    placeholder: String,
    onAdd: (String) -> Unit,
    onRemove: (String) -> Unit,
) {
    var entry by remember { mutableStateOf("") }
    Column(Modifier.padding(vertical = 6.dp)) {
        SectionLabel(label)
        Spacer(Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            BoneTextField(entry, { entry = it }, Modifier.width(280.dp), placeholder = placeholder)
            Spacer(Modifier.width(8.dp))
            BoneButton("add") {
                if (entry.isNotBlank()) {
                    onAdd(entry.trim())
                    entry = ""
                }
            }
            Spacer(Modifier.width(12.dp))
            Text("${values.size} entr${if (values.size == 1) "y" else "ies"}", style = Type.caption, color = colors.textMute)
        }
        if (values.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            values.take(12).forEach { v ->
                Row(Modifier.padding(vertical = 1.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(v, style = Type.caption, color = colors.textDim)
                    Spacer(Modifier.width(8.dp))
                    Text("remove", style = Type.caption, color = colors.danger, modifier = Modifier.clickable { onRemove(v) })
                }
            }
        }
    }
}
