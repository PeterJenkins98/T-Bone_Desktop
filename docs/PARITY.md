# Parity and deviations: T-Bone Desktop vs. T-Bone 0.6.4 (upstream `08e73db`)

This file exists because "parity" is a claim that has to be checkable. Below is what
was ported directly, what was re-implemented because the Android mechanism does not
exist on a Linux desktop, and what is **not** implemented. Anything in the second and
third groups is also surfaced in the app itself, in user-visible text, rather than
left for the user to discover.

Baseline: Android `toddsmith456/T-Bone-` at `08e73db` (Release 0.6.4, pinned by
decision D1 in `PARITY-ROADMAP-0.6.4.md`). The port began against v0.3.36
(`9c350e3c`) and was re-baselined to 0.6.4 during the foundations work; feature
sequencing now lives in `DEPENDENCY-ROADMAP-0.6.4.md`. The upstream tree was
not modified; it is used read-only as the reference implementation.

## Where the logic lives

Upstream's domain code was adapted rather than called across a boundary. Each desktop
source file names the upstream file it came from, and the *reason* for any structural
change is in a comment at the change site.

| Area | Upstream (Android) | Desktop | Nature of the port |
|---|---|---|---|
| Event model / NIP-01 serialisation | `nostr/Event.kt` | `core/nostr/Event.kt` | Direct port; added a regression fix in the verified-event cache (below) |
| secp256k1 / BIP-340 | BouncyCastle + `nostr/Crypto.kt` | `core/nostr/Crypto.kt` | Direct port, same library |
| NIP-19 bech32 + TLV | `nostr/Nip19.kt` | `core/nostr/Nip19.kt` | Direct port; TLV parsing bug fixed (below) |
| NIP-44 v2 | `nostr/Nip44.kt` | `core/nostr/Nip44.kt` | Direct port |
| Relay pool / NIP-42 | `nostr/relay/*` | `core/nostr/relay/*` | Direct port; OkHttp instead of OkHttp-on-Android |
| Local signer | `signer/LocalKeySigner` (Keystore) | `core/signer/LocalKeySigner` (file key) | **Mechanism replaced** — see "Key storage" |
| NsecBunker / NIP-46 | `signer/NsecBunkerSigner` | `core/signer/NsecBunkerSigner` | Direct port; **live-verified against Amber Desktop** over public relays and its local `ws://127.0.0.1` relay (after the transport + NIP-44 fixes below); unit-tested against a fake bunker |
| Notes (encrypted) | Room + `NotesCrypto` | `core/store/NotesStore` + SQLite JDBC | **Mechanism replaced**, same crypto shape |
| Settings | DataStore<Preferences> | `core/settings/AppSettings` over a `prefs` table | Mechanism replaced, same keys/semantics |
| Theme / palette | Compose `BonyColors` global mutable | `ui/Theme.kt` `ThemeColors` via CompositionLocal | Mechanism replaced; values identical |
| Encrypted backups (F3) | `backup/EncryptedBackupRepository` — TBBACKUP v1, PBKDF2-HMAC-SHA256 (600k) + AES-256-GCM, one manifest + attachment records | `core/backup/*` — **same format, byte-compatible** | Direct port; desktop DB timestamps are seconds vs Android millis, converted at the boundary. Desktop exports notes+folders (attachments/calendar are read-through and counted as skipped on import — the desktop has no such stores yet); import replaces the vault atomically in one transaction |
| OS notifications (F6) | FCM/UnifiedPush push | `core/platform/Notifier` — Linux `notify-send` while the app runs, nothing while closed | Mechanism replaced honestly: no push server, no background daemon. Live-only (post-EOSE, ≤2 min old) so history replay never spams; governed by a Settings toggle |
| Link cleaning (F8) | `util/LinkCleaner` strips tracker query params (UTMs, fbclid/gclid/…) | `core/util/LinkCleaner` applied in `DesktopUx.openExternal` | Direct port at the single browser-open choke point; host/path/fragment untouched |
| Settings completeness + search (F4) | `settings/search/*` catalog, `CachePreset`, `ClientTaggingSigner`, `confirm_external_links` | `core/settings/SettingsCatalog` + search field in `SettingsScreen`; `CachePreset` caps the on-disk media cache (35 MB–1.5 GB, oldest-evicted, LRU by mtime); `core/signer/ClientTaggingSigner` appends `["client","T-Bone"]` around both signers (never on PoW `nonce` events); confirm-links gate in `DesktopUx.openExternal` | Search is section filtering only — it never unlocks PIN-gated controls. The write-account-switcher style pref is deferred to the Phase-3 composer work (the desktop composer has no account-switcher control yet) |
| Diagnostics + redaction (F5) | `logging/StartupMetrics`, `LogRepository` share dialog, `docs/privacy-diagnostics.md` (redaction recommended there, not yet applied upstream) | `core/diagnostics/StartupMetrics` + `DiagnosticsReport`; `core/LogRedactor` applied at log-write **and** export; Settings → "share diagnostics…" dialog with independent logs/crashes-only/performance toggles + time range | **Stronger than upstream, stated plainly:** redaction is enforced in code, not just advised in docs. Desktop has no separate crash-recorder file — WARN/ERROR lines in the rotating log are the crash section. Performance block is counts/timings only, pinned by test |

## Key storage (the biggest honest difference)

| | Upstream (Android) | Desktop |
|---|---|---|
| Private key at rest | Android Keystore, hardware-backed where available | AES-256-GCM blob in `storage.key`, mode `0600`, in the app data directory |
| Key material exposure to a local attacker with your user account | Keystore-gated | readable if the process runs as you and can read your files |
| Resistance to disk theft / backup exfiltration | Keystore is not in the app sandbox | `0600` file, so a stolen disk without your login is not enough, but it is not hardware-backed |

This is a real reduction in protection and it is stated in the app, on the Settings
screen and in the onboarding step where the key is created, in those words. There is
no Linux equivalent of the Android Keystore available to a JVM desktop application
without a TPM integration that would have to be written, tested, and shipped per
distribution — so the port does not pretend to have one.

What is preserved: the plaintext private key is never written to disk or to logs, is
only decrypted into a short-lived array that is zeroed after use, and the signer
refuses to sign after `wipe()`. Tests cover all of that
(`KeyHandlingTest`, `LocalCrypto` self-test).

**0.6.4 foundations update:** the master key now loads through a `MasterKeyStore`
backend (`core/store/MasterKeyStore.kt`). Fresh installs on a desktop with a
session Secret Service (gnome-keyring/KWallet via `secret-tool`) keep the key in
the system keyring instead of a file; existing file-key installs are **never**
switched implicitly, and file→keyring migration is an explicit, verified
operation. The table above still describes the file backend honestly for
installs that use it, and the Settings screen names the backend in use.

## Features that cannot exist on the desktop target

| Feature | Status | What the user sees |
|---|---|---|
| **Amber (NIP-55)** external signer | NIP-55 is Android intent/IPC — not applicable on desktop (Amber Desktop doesn't use it either) | **Amber Desktop exists** (same team, Compose for Desktop, Win/macOS/Linux) and works as a **NIP-46 bunker** — connect via the NSECBUNKER sign-in (`core/signer/NsecBunkerSigner`; live-verified against Amber Desktop, including a local `ws://127.0.0.1` bunker relay). There is deliberately no separate Amber onboarding card: it would open the identical nsecBunker flow |
| **Push notifications** (FCM | UnifiedPush) | Server push not implemented; no desktop equivalent exists | In-app bell, plus **0.6.4 foundations update (F6):** live activity is mirrored to OS desktop notifications (Linux `notify-send`) while the app runs, behind a Settings toggle. Nothing is notified while the app is closed — there is no push server and no background daemon |
| **`Orbot` integration** | Not portable — Orbot is an Android app exposing a local SOCKS port | **0.6.4 foundations update:** app-managed tor process (`TorManager`, bundled mode) or user-run proxy (proxy mode), Settings probe kept. Tor-on + kill switch on + no proxy answers ⇒ relays and media are **blocked**, never silently sent over the clearnet; the kill-switch-off fallback is labelled in the status row. **Default (user correction 2026-12-29):** the kill switch defaults **on only when Tor is configured on the device** (PROXY mode, or a resolvable tor binary) and **off when it isn't** — seeded once at startup, never overwriting a persisted user choice |
| Animated (GIF) avatars | JVM image pipeline decodes a single frame | Settings states animation degrades to a still |
| Followers count | Upstream composes it from local state + relay queries | Shown as `?` when unknown rather than inventing a number |

## Deliberate behavioural additions (not in upstream)

- **PIN lock (G0.3/F7)**: upstream's lock screen is Android-lifecycle driven (lock on
  background). A desktop window has no equivalent lifecycle event, so the port locks
  on launch, via an explicit sidebar control, and after an idle timeout
  (`pin_auto_lock_minutes`, default 5, 0 = never — stated deviation from upstream's
  1–30 background grace); it never locks mid-sign, and locking disconnects relays
  and managed Tor. Wrong PINs hit a persistent exponential-backoff limiter
  (4 free tries, then 30 s doubling to a 15-minute cap; a restart cannot shed it).
  Screen Time (daily allowance, midnight rollover, 30-minute parental grace on
  correct-PIN unlock) is ported. PIN storage was upgraded from a
  salted SHA-256 to PBKDF2-HMAC-SHA256 (120k iterations, random salt); the reasoning
  and the honest scope ("gates the UI on this machine, not a disk-encryption
  substitute") are on the Settings screen, not just in this file.
- **Duress PIN**: entering it wipes local data instead of unlocking — checked before
  the attempt limiter, so it works during a lockout. Setting it (Settings → privacy)
  rejects duress == unlock PIN, as upstream. The wipe is driven by the
  `core/security/WipeScopes` registry (accounts, events, notes, profiles, settings,
  media, network, logs), which is the checklist new stores must join. This mirrors
  upstream's intent while making the desktop trigger path explicit.

## Bugs found and fixed during the port (documented because they change behaviour)

1. **Verified-event cache could launder a forged signature.** The cache was keyed by
   event id and consulted *before* checking the signature, so any event reusing an
   id that had been verified once was reported valid with any signature at all. It is
   now keyed by `(id, sig)` and only short-circuits verification when the presented
   signature is the one that was actually checked. Covered by
   `CryptoEventTest.forgedSignatureIsRejectedEvenWhenTheIdIsAlreadyVerified`.
2. **NIP-19 `nevent` / `nprofile` never resolved.** The TLV walker advanced past the
   type byte before reading the length, so the type-0 entry was never matched and
   every `nevent1…` / `nprofile1…` input returned null. Fixed and covered by
   `Nip19Test` (including relay-hint and author entries, and a truncated payload).
3. **Theme switching left stale colours.** The palette was provided through
   `staticCompositionLocalOf`, which does not propagate updates, so switching
   DARK → CREAM repainted the shell but left earlier panes in the old palette. Now
   `compositionLocalOf`.
4. **Schema version was written under a second key name** (`schemaVersion` vs the
   queried `schema_version`), so version detection always came back empty.
5. **Publish results were discarded.** `["OK", <id>, <accepted>, <message>]` frames were
   parsed and multiplexed, but no code consumed them, so a note a relay *rejected*
   (blocked, auth-required, rate-limited) looked identical to one it accepted. Relay
   acknowledgements are now tracked per event id and relay URL, logged, and shown in
   the composer as "accepted by N relays" or the rejection reason in full.
6. **The composer advertised `ctrl+enter` but nothing was bound to it.** The label was
   present, the shortcut was not. Now wired to the same submit path as the POST button.
7. **Log files were written in the platform charset.** `FileWriter` defaulted to ASCII
   under the container locale, so every non-ASCII character in a log line (an ellipsis
   in a truncated id, a note's Japanese content) became `?` in the file users are asked
   to attach to bug reports. Now explicit UTF-8.
8. **A missing font bundle crashed the app with a raw AWT dialog.** If `resources/main`
   was absent from the classpath, Skiko threw during the first measure pass and the user
   got an unactionable error box. The faces are now probed first; the app falls back to
   the platform monospace family and logs a warning instead of dying.
9. **`jpackage` shipped a runtime image without `java.sql`**, so the *installed* app
   died at startup (`NoClassDefFoundError: java/sql/DriverManager`) while the dev
   build-tree run worked fine. Fixed by pinning the JDK module set — this one is worth
   flagging because it only ever appears in the packaged artifact.
10. **NIP-44 key derivation deviated from spec.** The conversation key ran a full
    HKDF where the spec uses HKDF-Extract only, and the message keys used the
    nonce as HKDF salt with `info="nip44-v2"` where the spec uses HKDF-Expand
    with the nonce as info. Self-consistent — our own encrypt/decrypt
    round-tripped — so it only surfaced against other implementations: Amber
    Desktop (Quartz) logged "Decryption failed" for our NIP-46 connect requests,
    and DM interop with spec-compliant clients was likewise broken. Fixed to
    match spec/upstream and covered by known-answer vectors from an independent
    implementation (`Nip44Test`).

## Known gaps (not fixed, listed so they are not mistaken for working)

- **Encrypted DM history** is stored but the desktop UI has no conversation list yet;
  only the thread/notification surfaces that reference DMs.
- **Relay list management**: Settings can add/remove relays and publish the
  NIP-65 list, but the full editor (read/write markers, import/export,
  conflict handling, per-relay detail) is not built yet (goal G2.4).
- **Zaps**: NIP-57 receipts are recognised and displayed as counts; there is no zap
  sending flow (no wallet integration), which matches upstream's read-only treatment
  but should be stated plainly.
- **NIP-46 (NsecBunker)** — verified live against **Amber Desktop**
  (greenart7c3) publishing its `bunker://` URI to this app, over both public
  relays and Amber's local relay (`ws://127.0.0.1:7777`, which bypasses the
  Tor proxy by design). Getting there took the transport fixes and the
  NIP-44 spec fix documented above; the connect step allows 120 s for
  in-bunker approval of a first connection.
- **Tor**: the app can now *manage* a tor process (bundled mode; binary from
  `$TBONE_TOR_BIN`, `<data-dir>/tor/tor`, or PATH) behind a fail-closed kill
  switch — but no tor binary is packaged into the `.deb` yet (packaging phase),
  and there is no onion-only relay mode.
- **Packaging**: CI builds `.deb` (x86_64 + arm64), `.rpm` and a portable tarball
  per release tag. AppImage is not built; Windows/macOS targets are deliberately
  absent (jpackage builds host-OS only); no tor binary is bundled yet (G9.2).
- **Backup attachments/calendar**: encrypted backups import Android vaults fully
  for notes and folders, but attachment bytes and calendar events are validated,
  authenticated, then skipped and counted in the import summary (and the
  Settings message) — the desktop has no attachment/calendar stores yet.
  Desktop-exported backups therefore contain notes and folders only.
