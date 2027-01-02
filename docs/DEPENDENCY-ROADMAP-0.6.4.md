# Dependency-ordered parity plan — T-Bone Desktop → Android 0.6.4

Status: **canonical sequencing plan, revised 2026-12-29.** This supersedes the
*ordering* in `PARITY-ROADMAP-0.6.4.md` (its decisions D1–D4, F1–F4 designs and
honest-impossible list still stand). The old roadmap named features in a
plausible order; this plan names the **prerequisite goals those features stand
on** and forbids starting a feature before its entry criteria are met.

Baseline: Android `toddsmith456/T-Bone-` pinned at `08e73db` (v0.6.4).
Desktop HEAD at revision time: `97453e5` (local `main`, **5 commits ahead of
`origin/main`, unpushed**), 70 main Kotlin files, 17 test files,
**115 tests / 1 skipped / 0 failures**.

## How to read this plan

- **Goal** = a shippable slice with its own acceptance gate. Goals are ordered
  by dependency, not by visibility. A flashy feature is always *last* in its
  chain.
- **Depends on** = goals that must be *done* (code + tests + truthful UI)
  before the goal starts. "Mostly done" does not count where the missing part
  is the part the dependent feature needs.
- **Core landed** (used below) means the mechanism exists and is tested, but
  completion items remain — usually because a dependent store/feature does not
  exist yet. Those completion items are re-listed as goals where they belong.
- Every feature goal carries the same travelling obligations (see G1.6):
  settings key + search-catalog entry, backup/wipe decision, log-redaction
  check, tests. No exceptions, no "we'll add settings later".

## Sequence rules (the "no jumping ahead" contract)

1. **No UI route without a backing repository/state.** Buttons that cannot
   work yet are not shipped; the honest interim is absence or an explanatory
   surface, never a dead control.
2. **No settings toggle without behaviour + search entry.** The F4 catalog
   (`SettingsCatalog`) is the registry; new prefs join it in the same commit
   as the behaviour they control.
3. **No new DB table without migration + wipe + backup decisions.** Schema
   versioning (G1.1) comes before the table-adding phases.
4. **No new signed-event feature without the publish pipeline** (G1.2):
   account-context checks, ACK tracking, optimistic-update rollback.
5. **No Toolbox feature before the lock framework** (G0.3/G6.1), and no decoy/
   wallet surface before its wipe semantics are defined.
6. **No media upload/playback feature before the library spike** (G5.4) and
   the processor (G5.3) exist. Upstream's Android mechanisms (Coil, ExoPlayer,
   Media3, Android MediaStore) do not transfer; the desktop choices must be
   proven on Debian trixie first.
7. **No "complete" claim for backups/updates/packaging until their dependent
   stores/artifacts exist** (G6.13, G9.x) — F3 and F8 are explicitly *core
   landed, completion gated*.

## Where we actually are (verified against HEAD `97453e5`)

| Area | State |
|---|---|
| Protocol core | NIP-01/02/10/18/19/25/27/42/44(spec-fixed)/46(live-verified vs Amber Desktop)/65/88 present. Missing kinds: 16, 1111, 1063, 10001, 10003, 30003, 10063, 10133, 9734/9735, 8701/8702/38701, 30063/3063/32267 (G2.1) |
| Signers | Local key + nsecBunker, wrapped by `ClientTaggingSigner` (F4). Amber Desktop = NIP-46 bunker; duplicate onboarding card removed. NIP-55 correctly unsupported |
| Transport/Tor | F1 core landed: fail-closed kill switch, TorManager (bundled/proxy), loopback bypass. **Open:** real-network Tor verification, tor binary packaging |
| Key storage | F2 core landed: file + Secret Service backends, explicit migration. **Open:** live keyring-session verification |
| Backups | F3 core landed: TBBACKUP v1, notes+folders, Android-compatible. **Open:** attachments/calendar/bookmarks/decoy (stores don't exist — G6.13) |
| Settings | F4 framework landed: search catalog, cache preset (enforced), confirm-links, client tag. Per-feature prefs land with their features |
| OS notifications / LinkCleaner | F6 + F8-link-cleaning landed |
| Feeds | HOME (follows) + GLOBAL with settle/outbox model. No Clock, Suggested, custom tabs, Feed Viewer, offline-list mode, per-feed scroll restore |
| Social | publish/reply/quote/repost/like/delete/poll-vote/follow/profile-edit exist at basic level. No general lists, bookmarks, pins, reports, emoji picker, share cards, DM UI |
| Media | Inline still images + disk cache + save. Video = placeholder. No Blossom, playback, uploads, audio, podcasts |
| Notes/Toolbox | Basic encrypted notes/folders/checklists (one-item-per-line) exist outside a Toolbox. No attachments, decoy vault, calendar, voice, geohash, wallet, tokens, Toolbox PIN/shell |
| AI / theming | No NSFW AI. Themes = LIGHT/DARK/CREAM + accent; no Automatic, shapes, text scale, Youniversal, icon variants |
| Packaging | CI builds .deb (x86_64+arm64), .rpm, tarball for v0.4.0. No AppImage, no bundled tor, version string hardcoded in several places |

## Dependency map (critical chains)

```text
F5 diagnostics ──────────────► everything (debuggability substrate)
F7 PIN hardening ────────────► Toolbox shell, decoy vault, content-filter gate
DB schema discipline (G1.1) ─► lists, bookmarks, calendar, decoy, geohash, tokens, AI cache
Publish pipeline (G1.2) ─────► lists sync, bookmarks sync, pins, reports, wallet, tokens
Lists (G2.2) ────────────────► Clock/Suggested sources, custom tabs, offline follows, mute sync
Feed slots (G3.2) ───────────► Clock, Suggested, custom tabs, Feed Viewer
MediaProcessor (G5.3) ───────► Blossom, composer uploads, note attachments, share cards, AI
Playback spike (G5.4) ───────► inline video, inline audio, Audio Tool/podcasts
Blossom core (G5.7) ─────────► Beaver Mode, per-post server chips, composer uploads
Image pipeline (G5.2) ───────► avatars, AI NSFW veils
Stores (G6.3/G6.5/G4.5) ─────► backup completion (G6.13)
Release metadata (G9.1) ─────► Update Center (G9.4)
```

---

## Layer 0 — Finish the foundations (closeout, not new features)

### G0.1 Baseline feature registry refresh — ✅ done 2026-12-29
- **Goal:** one table mapping every Android 0.6.4 feature → desktop status
  (done / core-landed / absent / honest-impossible), with the owning goal ID
  from this plan. `PARITY.md`'s header still says "v0.3.36 baseline" and a few
  rows predate F1–F4 (e.g. RPM/AppImage, NIP-46 verification) — correct them.
- **Gate:** every row in `docs/PARITY.md` and this plan agrees with HEAD.

### G0.2 F5 — Diagnostics, log redaction, startup metrics — ✅ done 2026-12-29
- **Why first:** every later network/media feature needs trustworthy,
  privacy-safe logs to debug against real relays and devices.
- Port upstream `docs/privacy-diagnostics.md` semantics: export dialog with
  **time-range + crash-only + performance-only** toggles (independent, as
  upstream), redaction **at the log site** (relay URLs → host only, no pubkey/
  event-id prefixes, no paths/content) inside `core/Log.kt`, in-memory startup/
  feed metrics with a test that fails if identifiers leak.
- **Depends on:** nothing. **Blocks:** confident work on G2–G9.

### G0.3 F7 (app-lock core) — PIN attempt limiter, auto-lock, duress scope ✅ done 2026-12-29

- Landed: persistent `core/security/PinAttemptLimiter` (4 free tries, then
  30s→15min doubling, restart-proof, per-prefix for G6.1 reuse); duress checked
  before the limiter (upstream invariant). Idle auto-lock via
  `core/security/AppLockPolicy` + AppCore lock watcher (AWT activity bridge in
  `Main`; never mid-sign; 0 = never; lock disconnects relays/Tor, unlock
  reconnects). `WipeScopes` registry drives `AppCore.wipeAll` (8 scopes;
  notes/profiles rows are now actually deleted — they previously survived a
  wipe). Screen Time: banked daily allowance, midnight rollover, 30-min
  parental grace — settings + lock behaviour. Duress PIN gained a setter
  (rejects duress == unlock PIN) and Settings UI. **Deviation, stated:**
  upstream's auto-lock is a background grace; desktop's is an idle timeout.
- Persistent exponential-backoff limiter (port `PinAttemptLimiter` logic to
  the settings store; duress check must precede the limiter gate, as upstream).
- Idle auto-lock timer (desktop analogue of `BackgroundPinTimeout`): lock after
  N minutes idle / on window close-to-tray semantics if adopted; never while a
  signer operation is in flight.
- Duress PIN: reject duress == unlock PIN; wipe scope must match what stores
  exist *today* and grow by checklist as G4/G6 stores land (single wipe-scopes
  registry, tested).
- Screen Time limits: settings + lock behaviour only here; the settings UI
  enters via the F4 catalog.
- **Blocks:** G6.1 (Toolbox PIN reuses this framework with a separate PIN
  namespace), the PIN-gated content-filter editor.

### G0.4 Foundations verification debts
- Real Tor bootstrap over the network via TorManager (bundled mode) — relays
  connect through SOCKS, kill-switch-off fallback labelled.
- Real Secret Service session (gnome-keyring/KWallet): store/retrieve/migrate
  round-trip on a live session bus; headless skip stays.
- Packaged-app smoke test on a clean trixie install (the `java.sql` class of
  bug only appears in the packaged artifact).
- **Gate:** F1/F2 claims in PARITY.md say "verified" only after these pass.

### G0.5 Release/version metadata contract (feeds G9.4)
- Single source of truth for the desktop version (today `0.4.0` is hardcoded
  in `build.gradle.kts` ×2, `release.yml` ×several, About text). One property
  file read by Gradle, CI and the in-app About line.
- Define the asset/checksum contract the Update Center will consume
  (naming, `.sha256` sidecars, release-notes source) — checker UI comes at G9.4,
  after packaging (Layer 9) stabilises it.

**Layer 0 gate:** suite green; diagnostics export proved redaction-safe;
PIN limiter/auto-lock proved; F1/F2 live-verified or explicitly downgraded in
PARITY.md.

---

## Layer 1 — Shared platform substrate (everything stands on this)

### G1.1 DB schema versioning & migration discipline
- Formal `schema_version` bumps with ordered migrations + migration tests
  (today: `CREATE TABLE IF NOT EXISTS` in `DesktopDatabase.migrate()` — fine
  for 6 tables, not for the ~10 more coming).
- Conventions: account-scoping column where data is per-account, encrypted-blob
  columns for private stores (mirror `NotesStore`), indexes for feed queries.
- **Blocks:** G2.2, G4.5, G6.3–G6.8, G7.3.

### G1.2 Publish/sign pipeline hardening
- One path for all signed events: account-context check (active account ==
  signer pubkey at publish time), `ClientTaggingSigner` (done), publish with
  ACK collection (exists in `RelayPool`), **optimistic UI + rollback on
  rejection**, replaceable-event newest-wins handling.
- Current state is close (`publishNote/react/repost/votePoll/deleteEvent/
  setFollowing` exist) but each caller hand-rolls success handling; unify
  before lists/bookmarks/pins/reports/wallet/tokens multiply the callers.
- **Blocks:** G2.2 sync, G4.3–G4.8, G6.10, G6.11.

### G1.3 Navigation, open-targets & scroll-state architecture
- Extend `Route` beyond the current 7 cases: generic event/profile/hashtag/
  list/media targets, `nostr:` URI resolution (NIP-21), back-stack and
  per-surface scroll restoration.
- **Blocks:** G3.7 (hashtag tabs), G4.9, G6.9, every "open" action in G4/G5.

### G1.4 Account/composer identity substrate
- Composer account-switcher control (sidebar switching exists; the write-side
  control does not) **+ `WriteAccountSwitcherStyle` pref** (AVATAR /
  PROFILE_NAME / THREE_WORD_HASH) — the piece F4 deliberately deferred.
  `Phrase.wordsFor(pubkey, 3)` already exists.
- Account-switch cleanup audit: feed, notifications, media requests, signer
  and pending publishes must not bleed across accounts.
- **Blocks:** G5.8 per-post Blossom chips, G4.2, multi-account correctness
  everywhere.

### G1.5 Platform file/IO services
- Native open/save dialogs (exist), plus: bounded reads (size caps everywhere
  a file/URL body enters), content-hash staging area, true-MIME sniffing from
  bytes (not extensions), temp-file lifecycle tied to cache presets.
- **Blocks:** G5.3, G6.3 attachments, list import/export (G2.2), share cards.

### G1.6 Travelling obligations (applies to every goal below)
Each feature lands with: AppSettings key(s) → `SettingsCatalog` keywords →
backup inclusion decision → wipe-scope entry → log-redaction audit → tests
(unit + known-answer/interop where protocol is involved).

**Layer 1 gate:** migration test from a v0.4.0-shaped DB passes; publish
pipeline used by all existing actions; composer account switcher shipped.

---

## Layer 2 — Social-graph substrate (lists, relays, identity)

### G2.1 Protocol surface expansion
Add missing kinds + parsers/serializers: 16 (generic repost), 1111 (NIP-22
comments), 1063 (NIP-94 file metadata), 10001 (pin list), 10003/30003
(bookmarks), 10063 (Blossom servers), 10133 (payment targets), 9734/9735
(zaps), 8701/8702/38701 (tokens), 30063/3063/32267 (NIP-82 releases — only if
G9.4 needs in-app release metadata; otherwise skip with a note).
Unknown kinds must already be inert (they are) — this goal makes them *handled*.

### G2.2 Lists repository (local + online + offline)
- Port `lists/ListModels`, `OfflineListRepository`, `RelayListFetcher`,
  `ListFileFormat`: encrypted local lists, online fetch/publish with
  newest-wins conflict rules, offline-only mode, import/export files.
- **Depends on:** G1.1, G1.2, G1.5. **Blocks:** G2.3, G3.5, G3.6-people,
  G4.5 sync, G4.6, Feed Viewer people sources.

### G2.3 Follow/mute/block reconciliation
- One repository reconciling kind-3 follows, kind-10000 mute list and today's
  local `blockedPubkeys` (upstream `MuteListRepository` semantics incl. legacy
  migration), with the offline lists from G2.2 as the local-only layer.
- **Blocks:** G3.5 offline follows, trustworthy G4.8 moderation UI.

### G2.4 Relay configuration model & editor
- Promote today's basic add/remove/publish in Settings to the full model:
  read/write markers (NIP-65), per-relay live status, fetch-latest/publish
  with conflict handling, relay-list file import/export (`RelayFileFormat`).
- **Depends on:** G1.2, G2.2 patterns. **Blocks:** G3.6-relay tabs, G5.8
  Beaver Mode (same published-list mechanics), G6.8 geohash relays.

### G2.5 Identity presentation completion
- QR **Verify Identity** screen (npub QR; needs a QR-encoder decision — small
  pure-Kotlin encoder or ZXing; spike is part of the goal).
- Avatar rendering modes wired to the existing `AvatarMode` pref (today the
  setting exists; note cards show initials). Actual picture fetching/caching
  rides on G5.2.
- **Depends on:** G1.3 routes (profile), G5.2 for picture avatars.

**Layer 2 gate:** a list can be created offline, synced, imported, exported,
and drives a feed source — proven before any feed consumes it.

---

## Layer 3 — Feed engine (refactor first, new feeds second)

Current `FeedService` is a single HOME/GLOBAL state machine. Upstream split
this into planner/slots/layout; the desktop needs the same decomposition
before Clock/Suggested/custom tabs can exist without spaghetti.

### G3.1 FeedSource + HomeLayout model & persistence
Port `home/FeedSource`, `HomeLayout`, `HomeLayoutCodec`, repository:
built-ins + custom slots (people/relay/hashtag/polls), reorder/hide/add/remove,
JSON export/import. Persisted per account.
**Depends on:** G1.1, G2.2 (people sources resolve against lists).

### G3.2 Slot runtime & subscription lifecycle
Port `FeedSlotEngine`/`SlotRuntime`/`FeedPlanner` concepts: per-slot buffer →
settle-at-EOSE → flush, exclusive subscription bookkeeping on tab switch,
account-switch teardown, scroll-state retention per slot.
**Depends on:** G3.1, G1.3. **Blocks:** G3.3–G3.7, G6.9.

### G3.3 Clock feed
1–24 h anchored window over the follow set (online or offline per G3.5),
collapsed hour picker, persisted choice, rewind-keeps/fast-forward-drops,
post-anchor rejection. Semantics unit-tested (upstream `docs/FEEDS.md`).
**Depends on:** G3.2, G2.3.

### G3.4 Suggested feed
Ship the curated roster asset (1,346 accounts), 150-author slices, merged
single reveal at final EOSE. **Depends on:** G3.2. Independent of lists.

### G3.5 Follows offline mode + Global completion
Follows tab honouring the offline list (G2.2/G2.3); Global gains upstream's
buffered "load new"/older paging behaviour.

### G3.6 Custom home tabs
One source type at a time, each gated on its substrate: **People** (G2.2) →
**Relay** (G2.4) → **Hashtag** (G1.3/G4.9) → **Polls** (G4.1 engagement).
Tab editor UI (add/reorder/hide) lands with the first source type.

### G3.7 Hashtag feed surface
Route + feed over `#t` tags (also serves G4.9 search). **Depends on:** G1.3, G3.2.

**Layer 3 gate:** four built-ins + one custom tab of each available backing
type live; layout survives restart and account switch; Clock semantics tested.

---

## Layer 4 — Core social completeness

Existing basics (like/reply/repost/quote/copy/delete/poll-vote) are the floor,
completing them is the layer. Order matters inside the layer:

### G4.1 Engagement cache & subscriptions
Viewport-batched reaction/reply/repost/poll-response subscriptions with a
persistent engagement cache (port `reactions/*` repositories), per-card flows,
optimistic updates with rollback via G1.2. **Blocks:** G4.3, G4.4 tally, G3.6-polls.

### G4.2 Composer completeness
Mention resolution, reply/quote context polish, link-paste cleaning already
in trimming via `DesktopUx`; poll *creation* UI (tally is G4.4). Media-attach
slots stay hidden/disabled until G5.9 — no dead buttons (rule 1).

### G4.3 Emoji reactions
Custom emoji set (persisted pref + picker UI). **Depends on:** G4.1.

### G4.4 Polls completion
Creation + end-to-end tally verification against live NIP-88 polls.

### G4.5 Bookmarks — local encrypted store
Bookmark folders + saves (encrypted, mirroring `BookmarksRepository`), note
action + Bookmarks surface. **Depends on:** G1.1, G1.3. (Toolbox entry at G6.4
is just a route.)

### G4.6 Bookmarks — NIP-51 sync
Kind 10003/30003 publish/fetch/reconcile (`BookmarkSyncRepository` port).
**Depends on:** G4.5, G2.2, G1.2.

### G4.7 Profile pins
Kind-10001 pin/unpin from note actions; pinned row on profiles.
**Depends on:** G2.1, G1.2.

### G4.8 Moderation completeness
NIP-56 reports (publish + confirm), delete UX polish (core exists), mute/block
UI on top of G2.3, content-warning flows already present.

### G4.9 Search & deep-link completion
Profile/hashtag search surfaces, NIP-50 where relays support it (honest
unsupported state otherwise), `nostr:` URI opening (NIP-21) via G1.3.

### G4.10 Share cards
Branded image share cards (video cards after G5.5). **Depends on:** G5.2
rendering/export, G1.5 save dialogs.

### G4.11 DM scope decision (gate, not a build)
Upstream 0.6.4 itself treats DMs as a companion-app handoff (`nip-compatibility.md`:
NIP-17 🔌, profile button opens an external DM app). Desktop parity = an
honest equivalent: profile DM action that states no built-in DM client exists
(and offers the pubkey for handoff), **unless** a native build is explicitly
chosen. Native would require, in order: NIP-59 gift-wrap implementation →
encrypted DM store (G1.1 patterns) → conversation aggregation UI →
notification integration — a Layer-4-sized project of its own. Decide before
any DM code; do not drift into it.

**Layer 4 gate:** every note action reachable in UI either works live or
explains why not; no dead buttons.

---

## Layer 5 — Media pipeline (processor and playback decisions before features)

### G5.1 Media classification & rendering foundations
URL/extension/content classification across note bodies (today: image vs
"VIDEO" placeholder), bounded header/body probes through `Transport`
(Tor-aware), MIME table port (`media/MimeTypes`).

### G5.2 Image pipeline completion
Animated GIF (and WebP where the decoder allows) playback, full-screen viewer
with zoom/pan, download/save (exists), profile-picture avatars + cache
integration for G2.5. **Depends on:** G5.1, F4 cache presets (done).

### G5.3 MediaProcessor desktop
The upload-side substrate: file-picker staging, true-MIME sniffing, dimensions/
duration/size/hash, EXIF orientation, image downscale/compress, audio/video
metadata probing, transcode *policy* (size ceilings; actual transcoding only
if the G5.4 spike proves a viable encoder path on trixie).
**Depends on:** G1.5. **Blocks:** G5.7–G5.9, G6.3 attachments, G4.10, G7.3.

### G5.4 Playback engine spike — **decision gate**
Prototype JavaFX Media vs VLCJ vs GStreamer-J bindings on Debian trixie:
codec coverage, packaging weight/license, Tor-proxied streaming,
fullscreen/controls. Output is a written decision + throwaway proof; no
player UI before it passes. **Blocks:** G5.5, G5.6, G5.10.

### G5.5 Inline video
On-tap default, Preload/Autoplay modes as persisted settings (F4 pattern),
viewport-lazy loading, fullscreen. **Depends on:** G5.1, G5.4.

### G5.6 Inline audio
Shared playback session basics: play/pause/seek, metadata display, queue of
one. **Depends on:** G5.4. **Blocks:** G5.10, G6.3 audio attachments.

### G5.7 Blossom core (BUD-11 client)
Auth-token signing (kind 24242, one signer prompt per upstream design),
upload/has/delete, server pool failover, kill-switch preflight via F1,
bounded, honest error surfacing. **Depends on:** G5.3, G1.2, Transport.
Deliberately *before* playback work — uploads don't need a player.

### G5.8 Blossom configuration
Beaver Mode (kind-10063 list fetch/publish via G2.4 mechanics), server
settings UI, **per-post server chips in the composer**.
**Depends on:** G5.7, G1.4 (account switcher), G2.1.

### G5.9 Composer uploads
Image → audio → video, each behind G5.3 policy + G5.8 chips. Video upload
additionally needs the G5.4 spike's answer on probing/transcoding.

### G5.10 Audio Tool & podcasts
Player/Library/Discover surfaces, playlists (bookmark-folder-backed per
upstream), queue, shared session with G5.6, metadata cache, **encrypted
progress store** (position/speed/played, wipe-scoped). **Depends on:** G5.6,
G4.5 (playlist substrate), G1.1.

**Layer 5 gate:** a photo posts end-to-end via Blossom with Tor kill-switch
on; a podcast resumes at the saved position after restart.

---

## Layer 6 — Toolbox (shell and locks first, tools in dependency order)

### G6.1 Toolbox lock framework
Separate Toolbox PIN namespace + attempt limiter + auto-lock, built on G0.3.
Until this lands, **no Toolbox route** — a shell without its lock would invite
building vault features on the wrong boundary.

### G6.2 Toolbox shell
Sidebar route, tool list with reorder, per-tool search-catalog entries,
wipe-scope registry entries.

### G6.3 Notes completion: attachments & structured checklists
Encrypted attachment store (blobs via G1.5 staging + LocalCrypto, metadata in
G1.1 tables), audio attachment playback (G5.6), checklist items as structured
data instead of one-per-line. **Blocks:** G6.4 decoy attachments, G6.13.

### G6.4 Decoy vault
Separate encrypted tables + decoy PIN path on G6.1/G0.3 semantics; standalone
screens mirror G6.3. Wipe/duress interplay tested explicitly.

### G6.5 Calendar
Encrypted event store, recurrence expansion (port `CalendarRepository`
occurrence logic), editor/month views. **Depends on:** G1.1, G6.1.
Reminders: G6.6.

### G6.6 Reminder scheduling — honest-scope gate
While-running reminders via F6 notifier are straightforward. Closed-app
reminders need an OS mechanism (systemd user timer / at — a packaging
decision, G9) or are honestly absent. Decide; never imply otherwise in UI.

### G6.7 Voice Recorder
Capture spike first (`javax.sound` vs ALSA/PulseAudio vs PortAudio bindings):
device enumeration, permissions-by-absence (Linux desktop: honest errors),
then recorder UI; speed/pitch/drive anonymizer effects last (real DSP work —
scope it honestly, may be command-level pitch/speed post-processing).

### G6.8 Geohash channels
Codec + key derivation (pure logic, port `nostr/geohash`), message-cache
tables, channel/room UI, pinned-room monitor + badges (notifications).
**Depends on:** G2.4 relay plumbing, G1.1, G1.3.

### G6.9 Feed Viewer & follow-list management (Toolbox surfaces)
Temporary, non-persisted feed slots over G3 sources; follows/followers/mutes
management over G2.2/G2.3 (incl. the bounded HTTP follower fetch). **Depends
on:** G6.2 shell, Layer 3, Layer 2.

### G6.10 Wallet tool (external handoff only)
BOLT-11 parsing + amount verification, zap-request signing/publish (NIP-57),
external-wallet URI handoff with confirm-links-style clarity that hand-off ≠
payment; NIP-A3 payment targets (kind 10133 fetch/publish, XMR handoff).
**Depends on:** G2.1, G1.2, G1.3, profile lud16 (exists). Never custody,
never inferred receipts.

### G6.11 Daily Claimable Tokens ("steak")
NIP-13 PoW mining, 8701/8702/38701 handling, ledger + cooldown stores,
leaderboards as feed sources. **Depends on:** G2.1, G4.1, G1.1. Pure-logic
parts (PoW, cooldowns) can land early behind tests; UI waits for this slot.

### G6.12 Stealth window identity
Notepad-style window title/icon switch. **Depends on:** G9 packaging icon
mechanics. Screenshot-blocking remains honestly impossible (§8 of old roadmap).

### G6.13 Backup completion (revisit F3)
Extend TBBACKUP export/import to attachments (G6.3), calendar (G6.5),
bookmarks (G4.5) and decoy (G6.4) now that their stores exist; Android-vault
fixtures must round-trip, previously-skipped record counts must reach zero
for supported types. **This is where F3 becomes "complete".**

**Layer 6 gate:** Toolbox PIN locks the whole section; plaintext spot-checks
on DB/WAL; decoy path exercised; backup now covers every private store.

---

## Layer 7 — Offline AI NSFW filter

### G7.1 Runtime/model spike — **decision gate**
ONNX Runtime JVM on trixie x86_64; availability of ONNX builds for the two
upstream models (MobileNetV2 fast, Marqo ViT-384 high-accuracy) or a reduced
set stated honestly in-app. Perf/memory on representative images.

### G7.2 Model manager
SHA-256-verified install from GitHub releases or local files (via Transport,
Tor-respecting), storage lifecycle, settings (off/fast/high/cascade),
wipe-scope entry (models + scan cache wiped by duress).

### G7.3 Scan cache & inference integration
HMAC-keyed scan cache under the local master key (never raw hashes of private
media), inference inside the G5.2 decode path, tap-to-reveal veils composing
with NIP-36 warnings and G4.8 filters. **Depends on:** G5.2, G5.3 metadata.

**Layer 7 gate:** 100% offline after install; measured latency acceptable in
feed scrolling; disabling the filter fully removes veils and cache.

---

## Layer 8 — Youniversal theming & accessibility

### G8.1 Theme-token substrate
Shapes/corner-roundness, text scaling, typography choices (bundled fonts —
note the current platform-mono fallback), **Automatic** mode via an OS
appearance backend behind `core/platform` (D3 rule). Tokens live in
`ThemeColors`/shape objects so components consume them, not raw constants.

### G8.2 Youniversal looks
Light/Dark/Cream/Automatic × Youniversal surfaces, Material-You-style accent
derivation, component-by-component pass. **Depends on:** G8.1.

### G8.3 Icon variants
Research gate first: Linux icon switching is DE/package-manager dependent;
`.desktop` file rewriting is fragile. Ship the representative set that works
honestly (in-app/window icons certainly; launcher swaps only where the
platform cooperates), 18 variants only if the mechanism proves out.

### G8.4 Accessibility pass
Focus order + keyboard traversal audit, icon-control labels, contrast checks
across themes, text-scale verification. Incremental per feature (G1.6),
audited here.

---

## Layer 9 — Packaging & release parity

### G9.1 Version & asset contract
Consumes G0.5: one version source; deterministic asset names; `.sha256`
sidecars for every artifact; release-notes template (the v0.4.0 template bug
must not recur — CI asserts asset names match the notes).

### G9.2 Tor binary packaging
Per-arch tor binary layout the TorManager discovery order already supports
(`<dataDir>/tor/tor` drop-in → package-relative path), licence notices,
fail-closed behaviour when absent (current honest state), update story.

### G9.3 Package matrix completion
.deb/.rpm/tarball exist in CI. Remaining: AppImage decision (build it or
document why not), signing where the ecosystem expects it, and the
constraints-screen (clean trixie + Fedora-ish) install matrix.

### G9.4 Update Center (desktop edition)
GitHub Releases check through Transport (Tor-respecting, no clearnet retry
when Tor is on), version comparison, download with SHA-256 verification,
hand-off to the OS package manager / release page — **never silent
self-replacement**. Amber updates: link-out only (Amber manages itself).

### G9.5 Clean-machine verification matrix
Fresh trixie VM: install → onboarding (local + Amber bunker) → Tor on/off →
keyring vs file key → backup round-trip → update check. This matrix defines
"release ready" for every later tag.

---

## Milestones (shippable gates)

| Milestone | Contents | Meaning |
|---|---|---|
| **M0 Foundations closeout** | Layer 0 | F1–F4/F6/F8 claims fully verified; diagnostics + PIN hardening done; registry truthful |
| **M1 Platform substrate** | Layer 1 | Migrations, publish pipeline, navigation, composer accounts — the ground everything else builds on |
| **M2 Social graph + feeds** | Layers 2–3 | Lists/relays done; 4 built-in feeds + custom tabs |
| **M3 Core social** | Layer 4 | Full note-action toolkit, bookmarks+sync, moderation, search |
| **M4 Media** | Layer 5 | Blossom posting, video/audio playback, podcasts |
| **M5 Toolbox** | Layer 6 | Locked toolbox, vaults complete, backups complete (G6.13) |
| **M6 AI + theming** | Layers 7–8 | Offline NSFW filter; Youniversal + accessibility (parallel-safe after M1, sequenced here for focus) |
| **M7 Release parity** | Layer 9 | Bundled tor, full package matrix, Update Center, clean-machine gate |

## Immediate next slices (in order)

1. **G0.2 F5 diagnostics/redaction** — observability before more network work.
2. **G0.3 F7 PIN hardening** — limiter + auto-lock + duress scope registry.
3. **G0.4** live Tor + live keyring verification (small, closes F1/F2 honesty gaps).
4. **G1.1 + G1.2** schema-migration discipline and publish-pipeline unification.
5. **G2.1 + G2.2** protocol kinds and the lists repository — the substrate
   Clock, offline follows, custom tabs, mute sync and bookmark sync all need.

Current local stack (`fb105b5…97453e5`, ahead 5) stays **unpushed** until the
explicit go-ahead; M0 is the natural first push/publish point after G0.2–G0.4.
