# Full-parity roadmap: T-Bone Desktop → Android parity

Status: APPROVED PLAN (decisions 2026-12-29) — **superseded for sequencing by
`DEPENDENCY-ROADMAP-0.6.4.md` (2026-12-29)**; decisions D1–D4, the F1–F4 designs
below, and §9's honest-impossible list still stand. F1–F4 + F6 + LinkCleaner
have since landed (HEAD `97453e5`, 115 tests, 1 skipped); local `main` is 5
commits ahead of `origin/main` and is held unpushed pending explicit go-ahead.
Next slices per the dependency plan: F5 diagnostics (G0.2), then F7 PIN
hardening (G0.3).
Baseline pinned: Android `toddsmith456/T-Bone-` at `08e73db`
(Release 0.6.4, versionCode 80). Desktop HEAD at plan time: `ffcbd47`
(ported from Android v0.3.36, `9c350e3cc0b68818f62cb2360176d4f9957df981`).
Test platform: **x86_64 Debian 13 (trixie)** — the environment this work is
developed and verified in. Portability rule: platform-specific mechanisms live
behind interfaces (`core/net`, `core/store` backends, `core/platform`) so new
OSes are new backends, not rewrites of shared logic.

"Full parity" means: every Android feature has a desktop equivalent with the
desktop UI (sidebar/window/keyboard), **except** a short, explicit
honest-impossible list (§8) where the Android mechanism has no desktop peer and
we ship the closest honest equivalent instead of faking it. That matches the
existing `docs/PARITY.md` philosophy: surface gaps in the app's own text.

## 0. Decision log (2026-12-29)

| # | Decision | Choice |
|---|---|---|
| D1 | Parity baseline | **Pin to Android 0.6.4 (`08e73db`)**. Later upstream releases are separate changelog-diffed sync tasks. |
| D2 | First milestone | **Foundations first** (new Phase 1 below): Tor, key storage, backups, settings search, diagnostics, OS notifications. |
| D3 | Platforms | Test/ship target **x86_64 Debian trixie**; keep the code portable to other desktop OSes (interfaces + per-OS backends, no Linux-only APIs in shared core). |
| D4 | Tor + keyring ambition | **Invest early**: bundled/managed Tor binary **and** Secret Service keyring, both with honest fallbacks. |

Revised order: Phase 0 (baseline audit) → **Phase 1 Foundations (pulled forward)** →
Phase 2 Feeds → Phase 3 Core social → Phase 4 Media → Phase 5 Toolbox →
Phase 6 Offline AI → Phase 7 Theming → Phase 8 Packaging.

## 1. Where we are (verified 2026-12-29)

| | Android 0.6.4 | Desktop today |
|---|---|---|
| Kotlin files | 382 main + 156 test | 58 main + 6 test files (55 tests) |
| Top packages | ui 145, nostr 27, db 20, media 17, settings 16, lists 14, notes 11, ai 11, account 11, security 9, toolbox 8, home 8 … | core/{nostr,signer,store,settings} + desktop/{app,ui} |
| DB tables | 20 entities | 6 tables: schema_meta, events, profiles, notes, note_folders, prefs |
| Feed tabs | FOLLOWS / CLOCK / SUGGESTED / GLOBAL + custom tabs | HOME / GLOBAL only |
| Sidebar routes | full nav graph | Home, Notifications, Notes, Search, Settings, Thread, Profile |
| Present & real | — | NIP-01/02/10/18/19/25/27/42/44/46(code)/65/88, multi-account, local + nsecBunker signers, encrypted Notes (basic), PIN + duress PIN (PBKDF2), relay pool w/ publish ACKs, threads, profiles, search, notifications (in-app), themes LIGHT/DARK/CREAM + accent |

Verified absent on desktop (grep = 0 files): bookmarks, geohash, calendar,
wallet/zaps, audio/podcasts, toolbox, Youniversal, backups, decoy vault.

## 2. Principles for the port

1. **Port logic, adapt mechanism.** Domain code is adapted from the named
   upstream file; Android-only mechanisms (Room, DataStore, Keystore, Hilt,
   Coil, ExoPlayer, LiteRT, AlarmManager, FCM) are replaced with desktop
   mechanisms, reason commented at the change site.
2. **No fake parity.** Amber, push, FLAG_SECURE screenshot-blocking cannot be
   honestly claimed on Linux/JVM. See §8.
3. **Fail closed where safety is promised.** If the UI says Tor is on, traffic
   must not silently use the clearnet (see Phase 1, F1 — this was a real bug).
4. **Encryption shape preserved.** AES-256-GCM everywhere; plaintext never hits
   disk/logs; keys zeroed after use; key-backend migration never auto-deletes
   the only copy of a key.
5. **Tests travel with features.** JUnit4 style; headless-safe; platform
   integrations (Tor process, keyring, notifications) get capability probes so
   tests skip cleanly on machines without them.
6. **Pin, then sync.** Baseline is a pinned commit (D1). Re-baselining is a
   deliberate, diffed task — "done" must stay meaningful.

## 3. Phase 0 — Baseline sync audit (0.3.36 → 0.6.4)

Audit `CHANGELOG.md` 0.3.37…0.6.4 and back-port changes affecting already-ported
surfaces: protocol/NIP fixes, feed behaviour, settings keys, security fixes.
Foundation-relevant fixes are pulled into Phase 1 directly. Deliverable: updated
baseline note in `docs/PARITY.md` + regression tests per behaviour fix. The 55
existing tests stay green throughout.

## 4. Phase 1 — Foundations (FIRST MILESTONE, D2/D4)

Android refs: `settings/AppSettings.kt`, `settings/search/*`, `security/*`,
`backup/*`, `updates/*`, `logging/*`, `util/LinkCleaner.kt`,
`docs/privacy-diagnostics.md`, `media/blossom/BlossomUploader.kt` (kill-switch
preflight). Desktop seams verified: `core/net/Transport.kt`,
`core/store/DesktopDatabase.kt` (`LocalCrypto`), `desktop/app/AppCore.kt`.

### F1. Tor: managed process + kill switch (fail closed)
- **Bug fixed first**: today Tor-on + no proxy ⇒ `Transport.buildClient`
  silently builds a clearnet client (Settings text even admits it, while
  `Transport.kt` comments promise the opposite). Android has `tor_kill_switch`
  (upstream `AppSettings.kt:37`, default off, gates Blossom preflight via
  `shouldBlockUploadPreflight` — its own UI admits "not a network-wide kill
  switch").
- Desktop design (stronger, stated plainly): `tor_enabled` + `tor_kill_switch`
  (new, upstream key name, **default ON**) + `tor_mode` (`bundled` | `proxy`,
  new desktop key). Tor on + kill switch on + no proxy ⇒ relays **and** media
  refuse to connect (fail-closed `ProxySelector`); status text says exactly
  that. Kill switch off ⇒ explicit clearnet fallback, labelled as such.
- **Bundled/managed Tor** (`core/net/TorManager.kt`): locate binary
  (`TBONE_TOR_BIN` env → `<dataDir>/tor/tor` drop-in → `tor` on PATH;
  `.exe` aware), generate torrc (ephemeral SOCKS + control ports, cookie auth,
  `ClientOnly`, `AutomapHostsOnResolve`, data dir under app data), start/stop
  process, poll control-port bootstrap to 100%, expose SOCKS endpoint to
  `Transport`. `proxy` mode keeps today's probe of a user-run Tor
  (8118/9050/9150) and never spawns anything.
- Single OkHttp factory in `Transport` (`resolveMode(...)` pure function →
  `Clearnet | Proxied | Blocked`); delete dead duplicate builders in
  `RelayConnection`. All traffic (relays, media fetch, later Blossom/updates)
  goes through it. Shipping a signed tor binary inside the `.deb` is packaging
  work in Phase 8; the manager + system-tor path make it testable on trixie now.
- Acceptance: tor on + kill on + nothing listening ⇒ no clearnet connection
  attempts, UI says blocked; with tor installed ⇒ app-managed tor bootstraps
  and relays connect via SOCKS; unit tests for resolve matrix, torrc
  generation, binary discovery, fail-closed selector, fake-tor lifecycle.

### F2. Key storage: Secret Service keyring backend
- Today: raw 32-byte AES key in `storage.key` (0600), read by
  `LocalCrypto.forDatabase` (8 call sites). Honest but weaker than Keystore.
- New `MasterKeyStore` interface (`core/store`): `FileMasterKeyStore`
  (current behaviour, unchanged) + `SecretServiceMasterKeyStore` via
  `secret-tool` (libsecret; attributes `service=tbone-desktop`,
  `data_dir=<abs path>`; key base64 on stdin/stdout). Availability probe:
  binary present + session bus answers (lookup exit 0/1). Selection
  (`MasterKeyStores.defaultFor`): keyring when available **for new data
  dirs**; existing file-key installs keep working untouched. Explicit
  `migrateFileToSecretService()` (verify-after-write; file deleted only on
  verified success) + Settings surface showing which backend holds the key.
  Windows/macOS backends later = new implementations of the same interface (D3).
- Acceptance: existing `PersistenceTest`/`KeyHandlingTest` green unchanged
  (file fallback); keyring round-trip test skips cleanly without a session
  bus; no path silently rotates an existing key.

### F3. Encrypted backups (portable envelope)
- Port `backup/EncryptedBackupCrypto.kt` (pure javax.crypto; `TBBACKUP` v1,
  PBKDF2-HMAC-SHA256 600k, AES-256-GCM, header as AAD) to `core/backup/` —
  **format-compatible with Android backups** by design. Desktop repository:
  export/import notes vault + folders (+ attachments, calendar/bookmarks/decoy
  as those phases land); import re-encrypts under the target install's keys.
- Acceptance: round-trip tests incl. wrong-passphrase and truncated-file
  failures; backup created on desktop decrypts with the spec parameters.

### F4. Settings completeness + search
- Port `settings/search/*` catalog model; desktop Settings gains search
  (jump-to-control; PIN-gated sections stay gated). Audit desktop settings vs
  upstream keys (video, cache presets, write-account-switcher style, confirm
  external links…); content-filter editor behind parental PIN gate (Phase 5
  security work supplies the gate mechanics).

### F5. Diagnostics + logging parity
- Share-logs dialog (time-range + crash-only filters), performance diagnostics
  export kept separate from crash logs (0.6.3), startup metrics. Honour
  `docs/privacy-diagnostics.md` redactions. Desktop `Log.kt` already files
  UTF-8 logs under `<dataDir>/logs`.

### F6. OS desktop notifications
- In-app inbox exists; add OS notifications while running/minimized via a
  `core/platform` notifier (Linux: `notify-send`/D-Bus; other OSes later).
  No push server, ever. Notifications while the app is fully closed remain
  impossible — stated in-app, same honesty rule as FCM today.

### F7. PIN hardening + duress scope
- Attempt limiter w/ backoff (`PinAttemptLimiter` logic), idle auto-lock
  (desktop analogue of background timeout), separate Toolbox PIN (Phase 5),
  Screen Time limits, duress wipe extended to parity scope (`DataWiper` steps).

### F8. LinkCleaner + Update Center (desktop edition)
- Tracking-param stripping on pasted/shared links (`util/LinkCleaner.kt` port).
- GitHub Releases check for new `.deb` releases w/ SHA-256 verify, link-out
  install (never silent self-replace); respected Tor routing via F1 transport.

## 5. Phase 2 — Feeds parity

Refs: `docs/FEEDS.md`, `feed/SuggestedFollows.kt`, `home/*`, `ui/feed/*`, `ui/home/*`.
Clock feed (1–24h anchored, collapsed picker, persisted, rewind-keeps /
fast-forward-drops semantics); Suggested (1,346-account asset, 150-author
slices, reveal at EOSE); custom home tabs (people lists / relays / hashtags /
polls backings, add-reorder-hide persisted); offline follow-list mode; Feed
Viewer; per-feed scroll restoration. Acceptance: 4 built-ins + ≥1 custom tab of
each backing type live; layout persists; Clock semantics unit-tested.

## 6. Phase 3 — Core social completeness

Refs: `lists/*`, `reactions/*`, `ui/lists|bookmarks|hashtag|search|profile`.
DM conversation UI over stored encrypted DMs (scope decision: NIP-17 proper vs
NIP-44 UI at kickoff); relay-list editor UI (NIP-65 read/write + live status);
bookmarks (local encrypted + NIP-51 sync); list management incl. offline
follow/block + list file import/export; emoji reactions w/ optimistic rollback;
NIP-56 reports / NIP-09 UI / profile pins; share cards; hashtag feeds; NIP-50
search where relays support it (honest unsupported state); NIP-88 poll
end-to-end verification. Acceptance: every item reachable in UI, live or
truthfully failing — no dead buttons.

## 7. Phase 4 — Media pipeline

Refs: `docs/BLOSSOM.md`, `media/blossom/*`, `media/*`, `ui/media/*`, `ui/audio/*`.
Blossom BUD-11 (kind 24242) port — near-verbatim OkHttp logic, multi-server
failover, single signing, per-post server chips, Beaver Mode (kind-10063);
desktop `MediaProcessor` (true MIME of on-disk bytes, file picker); video
player + modes (On tap/Preload/Autoplay) — **library decision at kickoff**
(JavaFX Media vs VLCJ vs GStreamer-J bindings; Compose Desktop has none built
in); fullscreen image viewer + animated avatars; dedicated Audio Tool
(Player/Library/Discover, playlists+queue, shared session) and podcasts
(encrypted progress, ±15s/±30s, speed); recoverable original-audio uploads
reusing Blossom. Kill-switch preflight (upstream semantics) applies to uploads
via F1. Acceptance: live Blossom photo post end-to-end; podcast progress
survives restart; no forever-hanging uploads.

## 8. Phase 5 — Toolbox

Refs: `ui/toolbox/*` (26 files), `toolbox/*`, `notes/*`, `calendar/*`,
`nostr/geohash/*`, `wallet/*`, `tokens/*`. Entirely absent today; sidebar route
behind Toolbox PIN (F7). Shell+lock first; notes advanced (checklists, nested
folders, attachments) + Decoy vault; bookmarks vault side; Voice Recorder
(javax.sound + anonymizer effects); Geohash channels (pinned rooms, badges);
private Calendar (encrypted, recurrence, in-app+OS reminders); Wallet tool
(NIP-57 zap hand-off w/ BOLT-11 amount verify — never claim payment; NIP-A3
payment targets); Daily Claimable Tokens "steak" (8701/8702/38701, NIP-13 PoW,
leaderboards). Acceptance: plaintext spot-checks (DB/WAL clean), Toolbox PIN
locks whole section.

## 9. Honest-impossible list (Android mechanism → desktop disposition)

| Android feature | Why not identical | Desktop disposition |
|---|---|---|
| Amber NIP-55 signer | NIP-55 is Android intent IPC (Amber Desktop doesn't use it either) | **Amber Desktop ships** (greenart7c3, Compose for Desktop) as a **NIP-46 bunker** — reachable via the existing `NsecBunkerSigner`; remaining work is live interop verification, not new protocol code |
| Android Keystore (hardware) | No portable Linux JVM equivalent guarantee | F2: Secret Service keyring when available, else AES-GCM 0600 file — stated in-app |
| FCM / UnifiedPush | No Google (by design); no desktop push infra | F6 OS notifications while running; in-app inbox |
| Orbot app integration | Orbot is an Android app | F1: managed/bundled tor or user proxy; never silently clearnet when Tor is on |
| FLAG_SECURE screenshot blocking | No Wayland/X11 equivalent | Documented non-feature |
| Stealth launcher-icon swap | No such desktop API | Stealth window title/icon subset (Phase 5/F7 era) |
| LiteRT AI models | Android-only runtime | Phase 6: ONNX Runtime equivalents |
| APK Update Center | No APKs on desktop | F8: `.deb` release check + checksum verify |
| Baseline Profiles / native secp | Android perf tooling | N/A; BouncyCastle secp256k1 already |
| Background execution (closed app) | Desktop apps don't run when closed | Stated in-app; polling while running only |

## 10. Phase 6 — Offline AI NSFW filter

Refs: `ai/*` (11). ONNX Runtime JVM; MobileNetV2 + Marqo ViT-384 cascade,
SHA-256-verified model install (GitHub/local), HMAC-keyed scan cache,
tap-to-reveal veils. Main risk: TFLite→ONNX model availability — fallback is a
reduced model set, stated in-app. 100% offline.

## 11. Phase 7 — Youniversal theming & polish

Refs: `dev/youniversal/theme/*` (19), `ui/theme/*`, `docs/YOUNIVERSAL-POLISH.md`.
Youniversal looks (Light/Dark/Cream/**Automatic** via OS scheme query), custom
accents, corner roundness, text scaling, typography options; desktop icon-theme
variants for the 18 launcher icons (representative set); accessibility pass
(focus order, shortcut audit, icon-control labels).

## 12. Phase 8 — Packaging & release parity

Refs: `docs/RELEASE.md` (upstream discipline). Now: `.deb` validated on
trixie x86_64. Parity work: bundle the tor binary into the package (F1 drop-in
path or app-image-relative path, per-arch directories — the portable layout D3
requires); AppImage/RPM via CI matrix; per-OS CI only if Windows/macOS is ever
adopted (jpackage builds host-OS only); version single-source-of-truth +
checksums/signing workflow mirroring upstream release gating.

## 13. Sizing & sequencing

Dependency order, each phase independently shippable behind a green suite:
P0 S/M · **P1 L** (F1 M, F2 M, F3 S/M, F4 M, F5 S/M, F6 S, F7 M, F8 S/M) ·
P2 L · P3 L · P4 XL (Blossom M, video L, audio XL) · P5 XL · P6 L · P7 M–L · P8 M.
All-in: months of work. Remaining open decisions are per-phase kickoff items
only: video library (P4), DM scope (P3), tor binary packaging route (P8,
manager lands in P1). D1–D4 above are settled.

First implementation slice (**landed**): **F1 + F2** — kill-switch fail-closed
transport, TorManager lifecycle, MasterKeyStore backends — with tests, on
Debian trixie x86_64 (79 tests green modulo 1 headless skip). Next: F3
encrypted backups (TBBACKUP-compatible envelope), then F4 settings search.
