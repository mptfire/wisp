## Fire Wisp 1.3.20 (versionCode 111)

- **Automatic Mobile Data Saver & Media Recovery**:
  - Replaced top-bar manual data-saver toggles with **Auto Mobile Data Saver** (engages automatically on metered mobile data and turns off on unmetered Wi-Fi, displaying a live top-bar status indicator only while actively throttling and a live status line in Settings).
  - Images and carousels that fail during a metered window now auto-retry when unmetered connectivity returns, inline feed videos auto-load muted on unmetered networks, full-screen video respects effective metered state, and live streams start unmuted with instant single-tap controls.
  - *Upgrade note:* Auto Mobile Data Saver replaces the manual toggle, and a new **Show replies in feed** toggle has been added (off by default); video autoplay and data-saver preferences reset once on upgrade.
- **Tor Network-Transition Auto-Recovery**:
  - Added automatic Tor circuit recovery (`DisableNetwork` cycle + `ACTIVE` / `CLEARDNSCACHE` with daemon restart fallback) and fail-closed client rotation when switching between Wi-Fi and cellular networks, with an amber **`Reconnecting…`** drawer status and immediate cancellation when toggling Tor off.
- **Feed Speed, Generic Reposts (`kind: 16`), Trusted Shields & Relay Hardening**:
  - Added **Show replies in feed** setting (default off), `kind: 16` generic repost ingestion across feeds and profiles, trusted-repost tap-to-reveal shields for muted/blocked/spam-filtered notes, non-blocking zap receipt verification with profile-arrival queueing, and per-key observation streams for smoother scrolling.
  - Hardened relay pool isolation (keeping feed subscriptions off dedicated DM relays, honoring read-only general relay flags, Tor-aware connection caps, NIP-42 wait-for-OK authentication, dead-relay eviction, and concurrent NIP-05 rate limiting).
- **Scruple eCash SDK v0.2.0 & Tips (`kind: 10022` / `kind: 9322`)**:
  - Upgraded the opt-in Scruple eCash wallet SDK to v0.2.0 with encrypted bearer outbox tracking, offline tip verification, QR claim scanning, `kind: 9322` tip notifications, TTL retry for `kind: 10022` discovery, and relay backup/restore parity fixes.
- **DMs, Notifications, Profile & Navigation Polish**:
  - Improved NIP-17 DM interoperability (optional unsigned rumor `id` verified when present, newest-first pending decrypt, ObjectBox upsert deduplication, cleaner DM list previews, and 2-tab swipe UX).
  - Capped pinned own polls in Notifications to 2 active polls, fixed cold-boot notification preview hydration, added live Followers resolution and 1-tap `npub` copy on profiles, moved custom emotes to a non-blocking inline tray in composers, added scroll-to-top buttons, and removed duplicate Live Streams, Messages, and Wallet rows from the side drawer.

---

## Fire Wisp 1.3.19 (versionCode 110)

- **Safe Cross-Client Follow List Sync (`kind: 3`)**:
  - Added multi-relay quorum pre-publish synchronization (`FollowSyncGuard`) with monotonic timestamps, preserved relay-list content/tags, serialized follow mutations, and a sudden-shrink guard so toggling a follow on mobile or web never overwrites newer follows from another client.
  - Debounced background follow-list refreshes during startup to prevent rapid redundant resync churn.
- **Follow Feed Completeness**:
  - Isolated `Follows` and `For You` subscriptions to 1st-degree follows (preventing extended-network pubkeys from crowding follow relay queries), widened catch-up overlap windows (`2h` normal / `6h` pull-to-refresh) to close partial-EOSE gaps across slower relays, and excluded metadata-only relays from general `kind: 1` safety-net queries.
- **Streamlined Media Loading & Data Saver**:
  - Removed redundant `Auto-load media` and `Video autoplay` toggles from Interface Settings and promoted **Mobile Data Saving Mode** as the single source of truth.
  - Images and lightweight `imeta` video poster thumbnails now load automatically unless Mobile Data Saving Mode is enabled, videos never auto-download or auto-play in feeds, and metered videos load and play in a single tap.
- **DM NIP-42 AUTH & Navigation Crash Fixes**:
  - Stopped unsolicited NIP-42 `AUTH` popups from third-party recipient DM delivery relays (preserving NIP-17 sender privacy while keeping silent auto-auth on your own `kind: 10050` inbox relays and 1-time prompts on joined NIP-29 chat rooms).
  - Fixed a Jetpack Compose Navigation crash when opening lists, bookmark sets, articles, or live streams whose `d`-tag contains slashes or special characters (such as `chats/<pubkey>/lastOpened`) by passing `dTag` through URL-encoded query parameters.
- **Arcade Beta — Super Dogtoshi Kart (16 Playable Games)**:
  - Added **Super Dogtoshi Kart** (offline sandboxed NIP-5D Napplet) to Fire Wisp Arcade Beta, bringing the in-app offline game catalog to 16 titles.

---

## Fire Wisp 1.3.18 (versionCode 109)

- **Opt-In Scruple eCash Wallet (SIP-0002) & Scruple Tips (`kind: 10022` / `kind: 9322`)**:
  - Added an opt-in **Scruple eCash** tab alongside **Lightning (NWC)** inside Wallet, powered by the pinned SIP-0002 post-quantum wallet SDK (`arm64-v8a`, SQIsign Round-3 L1, hardware-Keystore-encrypted per-account storage, mainnet `https://scruple.grownostr.org`).
  - Supports L1 XSL deposits (with QR + live quote watcher), L1 XSL withdrawals, bearer `scashA…` token send/receive, custom federation joins, `grains` ↔ `XSL` unit toggle, `FLAG_SECURE` 24-word recovery phrase viewer, NIP-44 encrypted `kind: 30078` relay backup/restore, `kind: 10022` tip settings publishing, and offline-claimable `kind: 9322` Scruple Tips.
  - Strictly Tor-fail-closed: mint network calls pause automatically with a clear notice whenever Tor is enabled so no clearnet IP can leak.
- **Nostr Forums (`NIP-7D kind: 11` + `NIP-22 kind: 1111` + `NIP-42 AUTH` + `NIP-70`) & Flat Chat Tabs**:
  - Replaced the Chat header dropdown with flat borderless top tabs (**`DMs` | `Forums` | `Chat Rooms`**) backed by a dedicated, Tor-aware on-demand WebSocket session for Forums (zero background overhead, never suppressed by general paywall filters).
  - Preloaded **Fire Wisp Talk** (`wss://talk.firewisp.de`) and **Scruple Talk** (`wss://talk.scruple.money`) plus custom per-account `wss://` forum bookmarks, multi-signal admission status (`Admin` / `Whitelisted` / `NIP-42 Verified` / `Admission Required` with admission gate link), board filters, topic creation, inline replies, `🔥` reactions, own-post NIP-09 deletion, and `nsec1` paste protection.
- **Arcade Beta — Wormstr (Offline) & NOSTRBLASTMAS (`kind: 35130`, 15 Playable Games)**:
  - Added **Wormstr (Offline)** (2.5D turn-based bug artillery with pass-and-play, AI, 8 Solo Campaigns & map editor) and **NOSTRBLASTMAS** (104 SHA-256 verified assets, neo-arcade vertical shmup) to Fire Wisp Arcade Beta, bringing the offline sandboxed library to 15 games.
- **Live Streams Parity: Verified Raids, Zap Goals, Top Zappers & Audio Spaces**:
  - Added **NIP-53 Live Stream Raids (`kind: 1312`)** with strict fail-closed host/streamer signature verification (blocking viewer-spoofed raid hijacks), clickable chat raid banners, a 5-second cancellable countdown toast, and a **Start Raid** launcher for hosts.
  - Added **NIP-75 Zap Goal (`kind: 9041`)** progress bars, a collapsible **Top Zappers** leaderboard, live viewer counts (`current_participants` / `total_participants` / chatters), 1-tap **Share stream** (`naddr`), playable ended **VOD (`recording`)** replays + **UPCOMING** badges on profile Streams, and an always-visible **`All | Video | Spaces`** directory filter for Interactive Audio Spaces (`kind: 30312`).
- **Opt-In NIP-85 Trusted Assertions (`kind: 10040` + `kind: 30382`), Profile Actions & Anti-Spam**:
  - Added opt-in **NIP-85 Trusted Assertions** under Settings → Safety & Filters (off by default, Tor-routed, BIP-340 signature verified, 24h local cache, account-isolated) with a 1-tap **Brainstorm** preset (`wss://nip85.brainstorm.world`), custom relay support, and `kind: 10040` provider sync.
  - When enabled, surfaces signed follower counts in place of `∞`, NIP-85 rank badges, and network muter/reporter caution pills on profiles while keeping local SQLite Web of Trust as the primary sovereign default.
  - Fixed profile header action overflow on narrow screens by keeping **Follow / Unfollow** beside the avatar and placing secondary actions (`DM`, `Zap`, `Scruple`, `Favorites`, `Lists`, `Block`) in a wrapping row underneath with an unmistakable Block button; upgraded local Web of Trust + PoW anti-spam filtering and flat borderless underline tabs across Wallet, Live Streams, Forums, and Chat.

---

## Fire Wisp 1.3.17 (versionCode 108)

- **Arcade Beta — Multi-File NAPP Support (`kind: 35130`) + 2 New Games**:
  - Added native sandboxed multi-file NAPP (`kind: 35130`) loading, fail-closed per-asset SHA-256 verification, offline Blossom caching, isolated per-account `localStorage` shim, and prompt-gated `window.nostr` support to `NappletLoader` and `NappletPlayerScreen`.
  - Added **Operation Citadel** (89 verified assets) and **Nostr Snow Void** (5 verified assets) to Fire Wisp Arcade (13 playable games total).
- **Crash, Lightning Zaps, Video & Metered Mobile Data Fixes**:
  - Fixed a Main-thread crash when an external signer rejects automatic `kind: 10050` DM relay publishing or relay/profile/reply signing.
  - Fixed Lightning zap invoice validation for hosted lightning-address providers that return provider-chosen tag-23 description hashes while preserving strict msat-exact amount, checksum, payment hash, and expiry checks.
  - Fixed feed refreshes unexpectedly auto-playing paused videos, restored the fullscreen video progress bar on Android 16 / edge-to-edge displays, and wired Mobile Data Saver reactively across feed images, videos, link previews, and NIP-11 prefetches.
- **Note, Profile, Notifications & Composer Upgrades**:
  - Removed the tiny reaction expand arrow on notes and rendered inline reaction emoji chips (Unicode + NIP-30 custom emotes + counts) directly inside notes; added **Share as image** and **Copy note text** to the note menu.
  - Added 1-tap **FireWisp Favorites** heart toggles (`kind: 30000` `firewisp-favorites`) on notes and profiles, clickable **Following / Followers** counts on profiles, a **Compact / Expanded** density toggle on the Notifications top bar, and an **Emoji & Custom Emoji picker** button on New Post, Gallery, and inline Replies.
  - Replaced the top-left mascot ring with the user's own avatar to open the side drawer, and placed the **Wallet** tab directly on the bottom navigation bar (`Home`, `Wallet`, `Live Streams`, `Messages`, `Notifications`).
- **Protocol, Spam & Security Hardening**:
  - Added notification kinds `16` (generic reposts) and `1311` (live-chat mentions/replies), Live Streams NSFW filtering (hidden by default), local Web of Trust + PoW anti-spam filtering, dead `wss://nos.lol` removal, Fire Wisp protocol branding (`client` tags + `User-Agent`), and strict NIP-5D manifest/SSRF/CSP/Tor hardening.

---

## Fire Wisp 1.3.16 (versionCode 107)

- **Notifications Overhaul & Grouped-by-Note View**:
  - Removed duplicate per-type Notification Filter toggles from Settings (leaving **Feed style**, **Notification sound**, and **Chat rooms**), cleared stale legacy filter preferences without touching notification sound settings, and fixed group-chat notifications disappearing when summary filters are active.
  - Added a persisted **Grouped-by-Note / Flat** toggle button right next to Mobile Data on Notifications: collapses multi-zap, repost, and reaction bursts on the same note into grouped activity cards with total sats, zapper avatars + individual sat chips, and an expandable full zapper breakdown.
- **Faster Startup & Relay Reliability**:
  - Fixed rapid open-then-kick relay cycles from resetting backoff every 3 seconds (now resets only after a stable 30s session, with cooldowns for non-WebSocket HTTP `200`/`404`/`410`, `429`, and repeated DNS failures).
  - Reduced concurrent inbox relay subscriptions below the 10-subscription cap (removing duplicate zap engagement and background live-stream discovery subs, auto-closing `"relay-lists"`, and splitting `"notif"` into separate replies/zaps and reposts/reactions filters so reaction bursts never evict replies or zaps).
  - Offloaded `RelayHealthTracker`, `RelayHintStore`, and `RelayScoreBoard` cache parsing off the main thread onto parallel `Dispatchers.IO`, and made `Nip46Signer` `secp256k1` initialization lazy for snappier cold starts.
- **Home Feed Polish, Live Stream Pills, Video Recovery & Scroop Emote**:
  - Fixed tapping the bottom-left **Home** tab to always reveal the Home feed source bar; replaced monochrome orange bordered pills with clean, borderless color-coded source chips (Red heart, Sky Blue Follows, Green Reposts, Purple Hashtags, Teal Trending, Zap Gold WoT-Zapped).
  - Restyled `LiveNowRow` streaming pills to a clean neutral charcoal/light surface with a crimson live avatar ring (zero orange tint).
  - Fixed inline video Play recovery when a VOD clip hits a transient load error (`STATE_IDLE` now cleanly re-prepares on tap instead of requiring an app restart).
  - Added `:lol_scroop:` (Scroop) to Fire Wisp's built-in emoticon set across quick reactions, chat/DM pickers, emoji library, and shortcode autocomplete.

---

## Fire Wisp 1.3.15 (versionCode 106)

- **Arcade Beta — 11 In-App Sandboxed NIP-5D Napplets**:
  - Added a native virtual-origin (`https://<sha256>.napplet.localhost/index.html`) NIP-5D runtime (`NappletLoader`, `NappletPlayerScreen`, `ArcadeScreen`) with fail-closed SHA-256 verification, offline bundle caching, strict CSP (`connect-src 'none'`), HTTP 403 fail-closed interception on all external URLs, isolated per-account/per-game storage, host theme bridging, and explicit confirmation prompts for signing/publishing.
  - Upgraded `ArcadeScreen` to feed-style Napplet cards with 16:9 tappable preview stages, true full-screen `Dialog` gameplay, and collapsible sandbox permission summaries.
- **Notifications Overhaul & Multi-Series Activity Chart**:
  - Replaced the single-select notification filter with 6 vivid, independent toggle icons that plot all selected notification types together on a 10-second multi-series activity chart without mutating persisted Settings preferences.
  - Fixed Notifications account-switch state reset (`A3`), live follow/WoT audience filter re-evaluation (`A5`), and renamed the default Notifications selector to **Your Feed**.
- **Animated Pepes, Fire Wisp Emotes & Chat Smiley Picker**:
  - Bundled 7 live animated Pepes and 34 Fire Wisp emotes alongside user NIP-30 packs in a unified pack-first `WispEmojiPickerSheet`, and added a quick smiley/emote picker button (`StandardLiveChatEmotePopup`) to 1:1 DM, Group Chat, and Live Stream composers.
- **Navigation, Top-Bar Menus, Media & Scheduled Posts**:
  - Hardened drawer locking so the side menu never opens on cold start or when returning from system PiP; replaced the `FireWisp Favorites` pill with a heart icon; switched to slim, high-contrast top-bar dropdowns with Ember Light mode fixes (adaptive white logo container and high-contrast status green).
  - Added expandable in-place Search and Mobile Data Saver toggles across all 5 top-level tabs, upgraded DM creation (`New Message` 1:1 DM / Group DM + direct `npub1` lookup), simplified YouTube links to clean external cards, added Scheduled Posts with expiry / missed-window draft recovery, and sped up live-stream chat sends.
- **Tor, Coil 3 Image Reliability, Spam & Security Hardening**:
  - Fixed a Coil 3 `NetworkFetcher.Factory` lazy client-caching bug by delegating image requests through a live `okhttp3.Call.Factory`, ensuring Tor toggles rotate image clients immediately and auto-retry any mid-switch failed images with a `Tap to retry` fallback.
  - Improved Tor daemon stop/restart recovery and updated the NIP-42 Relay Auth approval dialog with clear privacy guidance.
  - Added unfollowed-author burst caps and deterministic spam heuristics alongside `NSpamClassifier`, stripped unused BouncyCastle PQC classes (`~1 MB` APK reduction), and closed all remaining `v1.3.14` audit findings (`A1–A18`, `A20`) plus `GHSA-qj5x-692f-v982` residuals (`F-122`, `F-140`, `F-161`, `F-184`, `F-186`).

---

## Fire Wisp 1.3.14 (versionCode 105)

- **Blossom Uploads & Gallery Reliability**:
  - Fixed BUD-11 `["server", "<host>"]` tag formatting (stripping scheme to domain-only) so uploads and `/list` gallery queries succeed on `blossom.nostr.build` and `blossom.band` instead of returning `HTTP 401`.
  - Expanded `/media` → `/upload` fallback and per-server endpoint caching to handle `HTTP 401` (`invalid action in auth event`) on `blossom.primal.net`.
- **Top Bar, Stylized Text Dropdowns & Non-Pill Chrome**:
  - Placed the Fire Wisp mascot logo top-left for drawer access, replaced split top-bar pills and underlines with 50% larger ember-gradient display wordmarks and obsidian text-only dropdowns across Home, Notifications, and Chat, and converted `↑ N new notes` to a slim `32.dp` top strip.
  - Cleaned up the side drawer to single-tap Settings (removing obsolete `Feeds` and redundant `Search` entries).
- **Notifications Overhaul & In-Place Audience Filtering**:
  - Set **`Compact`** as the default notification style; added in-place audience filtering (`Home` / `Follows` / `Extended` / `List`) on the Notifications header without jumping away from Notifications; upgraded the summary bar with custom duotone icons, selectable timeframe (`24h` / `7d` / `30d` / `All`), expandable Compose activity chart, and 10s auto-hide Block Clock.
- **Full-Screen Chrome Cleanup & Bottom-Nav Scroll-to-Top**:
  - Removed redundant `TopAppBar` headers on Live Streams, active stream view, Chat, and Profile `MoreVert`/`Copy JSON` (moving Search top-right across Home/Notifications/Chat/Profile and `Add to list` into the profile header), and fixed Live Streams and Chat bottom-tab scroll-to-top and pop-to-root behavior.
- **Web-Parity 4-Group Settings Hub, Live Bunker Status & Romanian UI Localization**:
  - Reorganized Settings into 4 color-coded underline groups (`Interface & Personalization`, `Network, Media & Zaps`, `Trust, Safety & Data`, `App & Info`), adding the Notifications subgroup, combined Refresh & Verify Live Streams, live NIP-46 Bunker status + Ping/Reconnect, Android 13+ `locales_config.xml`, live Activity language reload, and `values-ro` Romanian UI strings.

---

## Fire Wisp 1.3.13 (versionCode 104)

- **19 European Translation Languages (40 → 75 Offline Pairs)**:
  - Updated the bundled offline translation manifest to `firewisp-eu19` (75 bidirectional pairs including Romanian, Bulgarian, Greek, Hungarian, Slovak, Slovenian, Finnish, Estonian, Latvian, Lithuanian, Danish, Norwegian Bokmål, Catalan, Basque/Albanian/Belarusian/Ukrainian parity), and ported the Belarusian/Ukrainian Cyrillic script disambiguation fix so Belarusian (`ў`, shared `і` + `ы`) is no longer misdetected as Ukrainian.
- **Paywalled NIP-42 AUTH & Tor Network Hardening**:
  - Added 6-hour NIP-11 caching and paywall-aware NIP-42 AUTH policy (`RelayAuthPolicy`) so unapproved paywalled relays stop nagging with auth prompts; persisted NIP-42 AUTH denials (`Deny` is remembered across reconnects and restarts), suppressed write-restricted/unreachable-NIP-11 DM delivery relays, auto-suppressed relays returning paywall/whitelist rejections, and retired paid/unresolvable `nostr.wine` defaults.
  - Replaced retained direct `OkHttpClient` instances across zaps and HLS liveness probes so mid-session Tor toggles rotate every outbound HTTP client cleanly; replaced string-split relay checks with OkHttp URL validation.
  - Fixed a monitor lock-order deadlock between `RelayHealthTracker` and `RelayPool.authLock` that could freeze the UI during relay 5xx churn.
- **Chat Composers & ASCII Smileys**:
  - Wired ASCII emoticon (`:)` → `😊`) auto-conversion into 1:1 DM and Group chat composers (both on space and on send), honouring the Appearance toggle.
- **Signer, NWC Restore, Blossom & Privacy Security Hardening**:
  - Verified external NIP-55 ContentProvider package ownership before silent signer queries; enforced kind-24133 Schnorr signatures and blocked silent runtime NIP-04 downgrade in NIP-46 bunkers; enforced `event.pubkey == userPubkey` + signature verification before NWC NIP-78 backup restore.
  - Bound Blossom `kind: 24242` authorizations per server, enforced HTTPS before Blossom uploads and `blossom:` URI hints, cached SHA-256-verified Blossom blobs locally with strict byte caps (eliminating duplicate unverified fetches), and wiped Coil disk/memory caches, verified Blossom files, and decrypted DM bitmaps across logout and account switching.
  - Serialized native `slimt` translation inference/teardown on a single dedicated dispatcher; added fail-closed EXIF stripping on onboarding avatars and image decode failures with bounded stream reads; hardened `FLAG_SECURE` window refcounting across secret dialogs and login sheets; gated Media3 `WispPlaybackService` access; escaped control/newline characters in diagnostic logs; expanded crash-report secret redaction; and pinned Robolectric SDK SHA-256 checksums in CI.

---

## Fire Wisp 1.3.12 (versionCode 103)

- **Custom Navigation Icons & Cleaner Chrome**:
  - Added bespoke Fire Wisp VectorDrawable navigation and control icons (`Home`, `Live`, `Wallet`, `Messages`, `Notifications`, `Feeds`, `Menu wisp`, `Search`, and `Mobile Data Reduction` with inline status dot), enlarged the top and bottom navigation bars to `64.dp`, placed `Live` centered and `Search` top-right, and expanded Profile section tabs (`Notes`, `Feed`, `Replies`, etc.) to `46.dp` tall bold labels while moving the QR/barcode action to the top-left of Profile.
  - Moved the `Wallet` bottom-bar tab behind a drawer toggle (`Show Wallet on bottom bar`, off by default), included reposts in Profile `Notes`, and fixed pressing `Home` from any nested screen or drawer to return cleanly to the Home (`For You`) feed.
- **Themes, Typography & Instant Warm Resume**:
  - Added theme mode selection (`Ember Dark`, `OLED Black`, `Ember Light`, `System`), six accent color palettes, text scaling (`Default` / `Large`), and `:)` ASCII emoticon conversion toggles.
  - Removed the Fire Wisp splash screen and black starting-window preview on warm resume and switched Feed Back navigation to `moveTaskToBack(true)` so returning to the app is instantaneous.
- **OS Picture-in-Picture, Video Controls & Live Streams**:
  - Enabled system Picture-in-Picture (`PipController`) with external playback/mute controls and swapped Fullscreen and Pop-out PiP control positions alongside vertical volume harmonisation, 18-second live-stall watchdog recovery, `HlsLivenessProbe` + **Verify Live**, and Profile `LIVE NOW` / `Streams` support.
- **Extended Search & Thread Relay Expansion**:
  - Added Search date range (`24h` / `7d` / `30d`), media (`All` / `Media` / `Images` / `Videos`), reply (`Notes only` / `Replies only`), and sort (`Recent` / `Popular`) filters, recent search history, matching live streams and hashtags, back-to-top button, and "Search across more relays" in Threads.
- **Blossom Server Gallery & Upload Reliability**:
  - Added `BlossomGallerySheet` across Compose, Gallery, inline Notification/DM replies, 1:1 & group DMs, Live Stream chat, and Media Servers settings, fixed a duplicate-URL `LazyVerticalGrid` crash via `distinctBy { it.url }` and unique keys, and added resilient 3-tier `ContentResolver` URI opening on `Dispatchers.IO` to eliminate `ENOENT` photo upload failures.

---

## Fire Wisp 1.3.11 (versionCode 102)

- **Startup Performance & Instant Logout**:
  - Bypassed `LoadingScreen` on warm starts (`startDestination = Routes.FEED` with `(deepLinkUri, currentRoute)` and `(pendingShare, currentRoute)` handling), removed hardcoded `1500ms`/`300ms` loading delays, and added a 3s post-EOSE empty-feed grace timer + reactive `profileVersion` avatar updates + clean `computeFeedSinceTimestamp` cache-empty guard on logout/re-login.
  - Added two-stage ObjectBox feed seeding (~100 newest notes immediately, ~1,900 backfill in background), `@Volatile` process-wide `EncryptedSharedPreferences` singleton caching in `KeyRepository`, lazy scoping of 5 non-home ViewModels out of root `WispNavHost`, and deferred `TorManager`/`ZapSender` boot initialization.
  - Added `beginInstantLogout` + serialized `awaitAccountSwitch()` so logout transitions immediately without blocking the main thread.
- **Login & Splash Overhaul**:
  - Replaced the pre-login 300-avatar collage and 5-screen onboarding tutorial with a static matte dark gradient, a centered top e-ink Bitcoin Block Clock, and direct 1-tap NIP-55 / NIP-46 external signer buttons with real launcher icons (plus `"Other signer apps"` picker when additional signers are installed).
- **Home Top Bar, Side Drawer & Block Clock**:
  - Refactored the Home top bar into a single 48dp row splitting a dedicated **`Home`** pill (with Home icon) from the **`Follows ▾`** feed dropdown plus a 1-tap **Data Saver** toggle, added **Home** (`For You`) + **Feeds** (`Follows`) and **`NWC`** wallet CTA to the drawer, and added a right-aligned 7-tile matte e-ink Bitcoin Block Clock in **Notifications** and above the **Compose** text box.
- **Profile `Feed` Tab & Repost Separation**:
  - Kept the profile **`Notes`** tab strictly for authored root posts (deduplicating pinned notes) and added a **`Feed`** tab right after `Notes` combining notes, replies, reposts (ordered by repost time), and lazy-loaded `kind: 7` reactions.
- **Web of Trust & Privacy**:
  - Split **Notifications/Replies WoT filtering** from the main Feed WoT toggle with automatic upgrade migration, replaced pre-query `SocialGraphDb.clearAll()` with transactional `replaceAllAtomically` + account-switch pubkey guards, and added Wi-Fi/unmetered + non-Data-Saver 24–72h background WoT auto-refresh and manual Refresh controls.
  - Stripped `client` and `blockheight` tags on anonymous/private zaps, added optional NIP-XX 64-hex `<blockhash>` not-before stamping on public non-zap events, and enforced strict `isEnabled()` / Tor fail-closed checks on `BlockClockRepository.refreshIfStale()`.
- **Link Previews, Quick Translate & Live Streams**:
  - Enabled public feed link previews by default (keeping DMs OFF by default), added `SafeHttp`-hardened Spotify oEmbed preview cards (`https://open.spotify.com` strict origin match), and added an inline **`Translate` / `Show Original`** action above `ActionBar` when offline language packs are installed locally.
  - Replaced the horizontal live stream volume bar with a left-edge vertical ember slider featuring a 50% enlarged mute icon, removed the duplicate bottom Play/Pause button, offset `LIVE` / `Go Live` cleanly to the right of the volume bar, cached live chat `@` relay search profiles in `ProfileRepository`, prevented focus-stealing popups, and rendered custom `:shortcode:` NIP-30 chat emotes and reactions.
- **Debloat (~10 MB Smaller APK)**:
  - Removed embedded Spark Wallet (`breez-sdk-spark`), CoinGecko/Fiat mode pricing, balance-visibility/sats toggles, Drafts/Scheduled posts (`Nip37`), `FeedContentFilter`, `SocialGraphScreen`, Relay Health, Console, Custom HSV Theme picker/presets, and Zap Icon toggles—keeping pure NWC + Lightning ⚡ + sats display + 5-tap Diagnostics.

---

## Fire Wisp 1.3.10 (versionCode 101)

- **Live Stream & Video Player Controls Layout**:
  - Removed the duplicate top-left mute toggle and equaliser from the video controls overlay, moved the full-width volume pill directly above the bottom scrubber and transport bar, and placed the mini equaliser on the bottom live/clock transport row.
- **Live Streams Freshness & Ended-Show Filtering**:
  - Enforced 12-hour `since` bounds on live-activity queries, added monotonic activity tie-breaking and ended-stream tombstones so stale or ended broadcasts do not reappear after an `ended` update, filtered expired `ends` timestamps and unplayable non-stream URLs, and applied a 2h heartbeat / 3h chat-grace freshness filter.
- **Live Stream Chat Delivery Parity**:
  - Fixed kind-10002 NIP-65 EOSE race conditions when opening a stream, capped host/streamer NIP-65 relays while widening stream chat subscriptions (including `wss://relay.firewisp.de`), added kind-9735 `#e` event-id zap subscriptions alongside `#a` subscriptions, bypassed stale cooldown/bad-relay gates for active streams, forwarded matching messages from discovery chat subscriptions, and automatically re-subscribed after `forceReconnectAll()`.
- **Live Chat `@` Mentions**:
  - Fixed blank `@` candidate filtering past uncached follow-list profiles, prioritized streamer/host and active chatters in autocomplete results, overlaid the mention dropdown above the composer inside the chat pane, and rendered `nostr:` mention tokens as styled `@name` pills in the composer and reply previews.
- **Block-Height Stamping for Sent Zaps**:
  - Tagged outgoing NIP-57 kind-9734 zap requests with `blockheight` when enabled, extracted block heights from embedded requests on kind-9735 receipts across Feed/Profile zaps, Notifications, DM zaps, Live Chat zap announcements, and the Zap Receipt Inspector, and added unit tests covering NIP-53 freshness/tombstones, zap block-height extraction, and mention candidate ranking.
- **Fast Non-Blocking Logout & Progress Feedback**:
  - Moved `VideoCache` cleanup off the main thread using atomic directory rename plus daemon background wipe, parallelized relay/session teardown and persisted write flushes, bounded Spark/NWC disconnect wait to 2 seconds during account teardown, skipped starting publications on full logout, and added a translucent logout/account-switch progress overlay.

---

## Fire Wisp 1.3.9 (versionCode 100)

- **Amber (NIP-55) & Bunker (NIP-46) Signer Fixes**:
  - Fixed Amber sign-in return failures by removing conflicting task launch flags (`FLAG_ACTIVITY_SINGLE_TOP | FLAG_ACTIVITY_CLEAR_TOP`), accepting `signature` fallback extras, and tolerating non-event metadata in the optional `event` extra during `get_public_key` while keeping strict event verification for parseable events and all `sign_event` calls.
  - Fixed recurring `"Could not reach bunker relays"` posting failures by resetting relay backoff/cooldown and reconnecting disconnected bunker relays on `awaitAnyConnected`, app resume, and watchdog ticks.
- **Faster NIP-13 Proof-of-Work Mining**:
  - Parallelized NIP-13 mining across 2–4 worker coroutines using pre-serialized canonical UTF-8 prefix/suffix buffers and raw 32-byte SHA-256 leading-zero bit counting, cutting per-nonce allocation overhead and mining time.
- **Video Player Volume Overhaul**:
  - Moved Mute/Unmute and the mini equaliser to the top-left of the video overlay, added an always-visible full-width ember volume slider directly below the top controls bar, added right-edge vertical volume swipe in fullscreen, relabeled the audio boost pill to `Boost`/`Boost 2x`, and persisted `video_volume` across playback sessions.
- **Live Streams Directory & Preview Bar**:
  - Added a dedicated **Live Streams** item under `Feeds` in the side drawer with a live count badge and full directory screen (`LiveStreamsScreen`).
  - Updated the top `LIVE` preview bar (`LiveNowRow`) to show all active live streams ranked by Following, Web of Trust, active chatters, and recency instead of hiding streams without recent chat messages.
- **Profile Web of Trust, Instant Timechain & Cleaner Navigation**:
  - Added a WoT badge (`In your network · N vouches` / `Outside your network`) and explicit `Follow`/`Unfollow` pill button on user profiles.
  - Prewarmed Bitcoin block height in the background with stale-while-revalidate 0ms lookup, displayed block heights on `SentNoteCard`, and extended block-height stamping to kinds `20`, `21`, `22`, `1068`, and `6969`.
  - Removed the `"hidden replies from likely spam accounts"` thread banner and excluded spam/muted/blocked remote replies from reply counts.
  - Updated the Home bottom-bar button so the first press from another tab returns to your last viewed Home thread and the second press pops to the top of Feeds and resets new posts.

---

## Fire Wisp 1.3.8 (versionCode 99)

- **Bitcoin Block-Height Timestamping**:
  - Added Tor-aware Bitcoin block-height tagging (`["blockheight", "<height>"]`) across notes, replies, reactions, reposts, quotes, live chat, and group reactions via `https://firewisp.de/api/block-height` (zero cookies/referrer, fail-open when offline, toggleable under Settings → Interface).
  - Rendered quiet inline monospace block numbers beside timestamps on Feed notes, Threads, Profiles, Quote cards, Repost headers, Notifications, and Live Chat.
- **Video Player & Live Stream Upgrades**:
  - Replaced stock Media3 XML bars with a unified dark/ember Compose control bar featuring a 5-bar animated LED mini equaliser, custom ember timeline scrubber, double-tap ±10s seek, press-and-hold 2x playback speed (VOD), and swipe-down fullscreen dismiss.
  - Added 180 MiB public-VOD Media3 disk cache (explicitly bypassing Direct Messages, Private Groups, signed query URLs, and `.m3u8`/HLS manifests/encryption keys, and wiped on account switch/logout), SSRF/redirect/Tor-DNS media transport checks, seamless fullscreen surface handoff + clean `VideoMediaSession` release, dynamic muted audio focus, loudness boost verification, HLS quality/Audio-only/Go Live/auto-retry controls, and a floating live-stream mini player with 1-tap return to stream & chat.
- **Live Chat Composer**:
  - Added Blossom photo/video media upload support, a standard Fire Wisp Unicode emote picker (without custom image pack popups), and safe `:)` ASCII emoticon conversion.
- **Navigation, Startup Speed & Polish**:
  - Added **Mobile Data Saving** quick toggle with a green status dot right below Search in the side drawer, locked the side drawer to avatar-tap opening (no accidental edge-swipe opens), added an explicit 180 MiB Coil disk cache + warm-start ObjectBox feed seeding, moved Profile & Notifications onto keyed per-event observables, and removed dead `nostrarchives` placeholders.
- **Security & Supply-Chain Hardening**:
  - Added `FLAG_SECURE` on key/seed/diagnostic screens, strict NIP-55/46 signed-event & selected-package pinning, case-insensitive `NsecPasteGuard`, narrowed `FileProvider` `diagnostics/` scope, NIP-46 photo-picker reconnect recovery, SHA-pinned CI workflows, `gradle/verification-metadata.xml` SHA-256 dependency pinning, and documented `H-3`/`L-1`/`L-2` security invariants.

---

## Fire Wisp 1.3.7 (versionCode 98)

- **Onboarding & Multi-Account Isolation**:
  - Scoped onboarding cancellation so pressing Back or Cancel during new-account profile setup never wipes existing accounts, local keys, signer sessions, or wallet seeds.
- **NIP-46 Remote Signer (Bunker) Stability**:
  - Fixed `pending` map leaks on request-build errors, moved NIP-44 encryption and JSON serialization off the main thread, added follow-list (`kind 3`) compaction with fail-closed 64 KB limits (no silent NIP-04 downgrade), scaled RPC timeouts for Tor, and wired UI error collection across `UserProfile`, `SocialActionManager`, `ListCrudManager`, `Compose`, `Feed`, and `Drafts`.
  - Fixed bunker relay reconnect subscription races and stale-request queue floods, and added idempotent in-flight RPC resends across relay drops.
- **Privacy, Backups & Link Previews**:
  - Added Android `@xml/data_extraction_rules` (`allowBackup="false"`, `fullBackupContent="false"`) excluding ObjectBox databases, preferences, and media caches from cloud backups and Device-to-Device transfers.
  - Defaulted link previews OFF in feeds and DMs with tap-to-preview chips and opt-in Interface settings, and routed YouTube oEmbed, OpenGraph previews, and unknown-media `HEAD` probes through a single Tor-aware SSRF-hardened HTTP client with per-hop redirect validation and zero clearnet DNS calls under Tor.
- **Blossom Media Uploads & Android Share Hardening**:
  - Removed silent third-party public Blossom fallbacks, added Tor-aware upload timeouts and real HTTP status/`X-Reason` error reporting, stripped EXIF/GPS metadata on static images across all upload flows while preserving animated GIFs and streaming large videos from temp files, and hardened `ACTION_SEND` sharing to reject `file://` and app-private URIs while staging shared media locally until explicit Send.

---

## Fire Wisp 1.3.6 (versionCode 97)

- **Crash Reporting & Predictive-Back Stability**:
  - Retargeted `CrashHandler` reports to Fire Wisp (`npub1zsyt45zfh2u28zuhvp66lljp8s6jrwlw7ckvfn34255e7jt37t9qx0xwsm`), added NIP-17 DM relay lookup (`kind 10050`) with Fire Wisp fallback relays, and enabled ephemeral sender keys so crash DMs work cleanly for Amber / NIP-46 / logged-out sessions.
  - Upgraded `navigation-compose` to `2.8.9` to resolve the predictive-back `IllegalStateException` (`Cannot transition entry that is not in the back stack`).
- **Search Spam & Web of Trust Filtering**:
  - Defaulted Search WoT filtering ON when a cached Web of Trust network exists, with a 1-tap **"Wider search (outside WoT)"** checkbox to widen results outside WoT.
  - Applied NSpam classifier scoring, `>5`-hashtag bot detection, a 2-note per-stranger burst cap, and cached-spam author filtering across Search results and author autocomplete while preserving follow, safelist, `from:`, and direct-entity paste exemptions.
- **UI & Scrolling Performance Overhaul**:
  - Replaced the 700ms default navigation crossfade with snappy transitions and preserved bottom-bar tab state (`saveState`/`restoreState`).
  - Removed main-thread blocking LNURL waits during zap receipt ingestion, moved poll vote collection off Main, made addressable event lookup O(1), added an LRU cache in front of rich-text parsing, dropped nested feed `SelectionContainer`s, and gated inline `ExoPlayer` creation on scroll settle.
  - Fixed FeedItem frame-2 double compositions, split LazyColumn `contentType` by note kind, tuned Coil RAM cache / avatar crossfade behavior, added `@Immutable` models and expanded ART Baseline Profile rules, and migrated WoT persistence into SQLite with lazy non-Feed ViewModels.
- **Modular For You, Configurable WoT & Dead Endpoint Cleanup**:
  - Added 5 live-toggleable `For You` source pills (`Follows`, `Reposts`, `Hashtags`, `Trending`, `WoT-Zapped`), NIP-51 `kind 10015` interest integration, and source-bucket tracking.
  - Added configurable WoT vouch threshold (`1 / 2 / 3 / 5`, default `3`), subtle `WotBadge` indicators on non-followed WoT posts, and `WoT first` / `Chronological` reply sorting in Threads.
  - Removed dead `api.nostrarchives.com` live-metrics polling and guarded legacy `nostrarchives.com` scheduler/topic endpoints with clean local fallbacks.

---

## Fire Wisp 1.3.0-fork.5 (versionCode 96)

- **Mobile Search Overhaul, Structured Operators & WoT Search**:
  - Replaced dead `nostrarchives.com` search/indexer relays with live NIP-50 defaults (`relay.snort.social`, `relay.ditto.pub`, `search.nos.today`) and added `wss://search.brainstorm.world` WoT-ranked search (`observer:<pubkey>`, toggleable in filters).
  - Rebuilt search around instant local-first cache lookup + concurrent streaming `RelayPool.queryRelays` transport (EOSE/CLOSED/disconnect tracking and `finally` `CLOSE` cleanup), unified `All` / `Profiles` / `Notes` tabs without dropping results, and added Tor-aware timeouts.
  - Added structured search operators (`from:`, `kind:`, `#tag`, `"phrase"`, `-exclude`, `since:`, `until:`), a `WoT only` client filter chip, persistent active author chip, status/error Retry banner, `kind 30311` `naddr` routing, and an interactive quick-start Search tips card on the empty screen.
- **Live Stream Chat (`kind 1311`) Reliability (`zap.stream` Parity)**:
  - Normalized plural `relays` and singular `relay`/`r` tags on `kind 30311`, added `"root"` marker on `a` tags and streamer `p` tags, and queried NIP-65 relays for both host and streamer.
  - Added `kind 1311` to NIP-46 `RemoteSignerBridge.DEFAULT_PERMISSIONS`, waited for verified relay `OK true` with optimistic rollback and visible error banner on rejection/offline failure, protected live ephemeral sockets across reconnects, and added `NsecPasteGuard` to the live chat composer.
- **Web of Trust, For You Spam Gating & NIP-51 Mute List Fixes**:
  - Instant WoT feed/notification refiltering without poisoned `seenEventIds`, live 1st-degree follow check in WoT, `p`-tag deduplication & empty-fetch protection in `ExtendedNetworkRepository`.
  - Wired `NSpamClassifier` + `SpamAuthorCache` into `EventRepository` and tightened `For You`, `Extended`, `Hashtags`, `Trending`, and `Relay` feeds (author-filtered `Extended`, NSpam + WoT + `>5`-tag bot filtering across `Relay`, `Trending` Notes, and live `Trending Users` discovery on `wss://trending.relays.land`, max 2 notes per untrusted author in `Relay` / `Trending`, live `refilterSafety()` on WoT/spam toggle, engagement/WoT re-ranking + timeframe filters).
  - Hardened `For You` Home-tap refresh (5-minute cooldown, WoT-gated trending/hashtag extras, per-author cap, untrusted-repost leak closed) and added a default-on `WoT` pill for public Relay feeds.
  - Hardened NIP-17 encrypted DM (`kind 15`) image viewing with Tor-safe HTTP client lookup, bounded high-res downsampling, hex/Base64 key/nonce decoding, tap-to-retry error cards, group participant `p` tags, and clean DM list previews.
  - Fail-closed NIP-51 encrypted mute list loading with legacy NIP-04 decrypt fallback, public-mute union on decrypt failure, immediate feed/notification purge on mute sync, pubkey/word normalization, tag/title matching, hashtag (`t`), thread (`e`), unknown-tag preservation, invisible-char mute evasion stripping across feeds/threads/articles/polls/notifications, blocked DM reaction filtering, tiered `SpamAuthorCache` rescoring, and extended invisible/homoglyph normalization in `NSpamPreprocessor`.

---

## Fire Wisp 1.3.0-fork.4 (versionCode 95)

- **Zero-Google On-Device Inline Translation (`slimt` + Top-20 Mozilla Models)**:
  - Restored offline in-app note translation without Google Play Services or ML Kit, compiled from open-source `slimt` (GPL-2.0, `ruy` + `sentencepiece` `arm64-v8a` JNI) with SHA-256 verified Top-20 Mozilla Firefox Translations models (MPL-2.0, bidirectional English ↔ 20 languages) self-hosted on `https://firewisp.de/models` with zero access logging.
  - Translating from the post 3-dots menu replaces the note body in-place (`Show Original` flips cleanly back) with Nostr token/URL/hashtag/emoji preservation, a clear download confirmation prompt (stating Tor vs clearnet), an offline language detector + manual source-language picker fallback, and Settings → Interface controls (`Auto-translate`, target language, model download/delete).
- **Tor & Privacy Hardening**:
  - Added fail-closed DNS blocking (`HttpClientFactory.torFailClosedDns`) whenever Tor is `Pending` or `Ready`.
  - Hardened translation model downloads with HTTPS-only, `ConnectionSpec.MODERN_TLS`, no redirects, `HTTP/1.1` with transient retry recovery, mid-stream byte-limit abort, and pinned SHA-256 verification.
  - Routed `ProfileRepository.cacheAvatar()` (with HTTPS-only + 10 MB cap) and `AudioPlayerController` through `HttpClientFactory` so audio playback and avatar caching obey Tor routing.
- **Profile & Gallery Fixes**:
  - Fixed Gallery video tiles (`kind 21`/`22`) rendering black by using `Nip71` video poster thumbnails and restoring the Play badge overlay.
  - Added a 2-second EOSE grace window to profile `loadMoreNotes()` / `loadMoreReplies()` so slower archival relays are not cut off by the fastest empty relay's EOSE.

---

## Fire Wisp 1.3.0-fork.3 (versionCode 94)

- **Native NIP-46 Remote Signer (Bunker) & Unified Signer Picker**:
  - Sign in with any NIP-46 remote bunker via `bunker://` URI (paste or QR scan)
    or client-initiated `nostrconnect://` QR / deep-link pairing (NIP-44 v2
    default with transparent NIP-04 fallback, sender verification, and safe
    `https://` `auth_url` approval handling).
  - Unified external Signer Picker discovers both installed NIP-55 (`nostrsigner:`)
    and NIP-46 (`nostrconnect:`) signer apps, allowing 1-tap pairing directly from
    the sign-in screen.
  - Multi-account encrypted persistence (`SigningMode.BUNKER`), lazy NIP-17 DM
    decryption, Tor-compatible relay routing, and a live ping health check under
    Settings → Keys.
- **Local Relay Support (Citrine & LAN)**:
  - Restored the **Local** tab under Relays with a 1-tap **Citrine** preset
    (`ws://127.0.0.1:4869`), private LAN relay support (`192.168.x.x`,
    `10.x.x.x`, `172.16-31.x.x`, `*.local`), live connection status, error
    reporting, 1-tap **Reconnect**, write policy controls, event kind filters,
    and `"My Local Relay"` in the Feed relay picker.
  - Dedicated host-guarded local WebSocket client bypasses Tor strictly for
    validated loopback/LAN hosts so Citrine works cleanly with Tor on or off
    and never leaks local relays to NIP-65 (`kind: 10002`).
- **Drawer Menu Layout**:
  - Moved the **Set up wallet** / live balance row directly above **Settings**
    in the side navigation drawer.
- **Zero-Google Privacy Hardening (Full ML Kit & Play Services Removal)**:
  - Replaced Google ML Kit barcode scanning (`mlkit:barcode-scanning`,
    `camera-mlkit-vision`) in the camera QR scanner and wallet gallery QR
    importer with pure open-source `zxing-core` (including inverted dark-mode
    QR support and background-thread frame decoding).
  - Removed Google ML Kit translation and language-id (`mlkit:translate`,
    `mlkit:language-id`, `kotlinx-coroutines-play-services`) and hid the
    in-app Translate UI, stripping all remaining `com.google.mlkit`,
    `com.google.android.gms`, `com.google.firebase`, and
    `com.google.android.datatransport` (Clearcut telemetry) SDKs and native
    `.so` blobs from the APK.
  - Hardened Android Credential Manager (`NostrCredentialSaver`): removed
    automatic credential-picker triggering when focusing the login field, and
    added a clear privacy warning before saving an `nsec` to the system
    password manager (noting Google Password Manager is the default on stock
    Android unless KeePassDX/Bitwarden/Proton Pass is configured).
- **Block Confirmation Dialog**:
  - Every Block option across Feed, Thread, Profile, Search, Notifications,
    Bookmarks, Live Chat, and Group Chat now displays a confirmation prompt with
    the user's name before blocking and purging.
- **Canonical Fire Wisp Relay**:
  - Updated default Fire Wisp relay to `wss://relay.firewisp.de` with automatic
    migration for existing accounts still referencing `wss://firewisp.relay.rtard.de`.

---

## Fire Wisp 1.3.0-fork.2 (versionCode 93)

- **Android Share Target (`ACTION_SEND` / `ACTION_SEND_MULTIPLE`)**:
  - Fire Wisp now registers in Android's native Share sheet for `text/plain`
    (YouTube videos, web links, text), `image/*`, and `video/*` (including
    multi-image shares).
  - Sharing from YouTube, a browser, or Gallery opens Fire Wisp straight to
    the Compose screen with text/links pre-filled and shared photos/videos
    uploaded automatically to your configured Blossom media server.
  - Only `content://` URIs are accepted from external share intents (`file://`
    URIs are rejected to prevent local file exfiltration).

---

## Fire Wisp 1.3.0-fork.1 (versionCode 92)

Security- and privacy-focused Android fork of Wisp, based on upstream `main`
at `09e26e0e` plus sovereign Nostr auth, embedded Tor, and upstream/Dark Wisp
hardening and UX ports:

- **Google Sign-In removed & sovereign Nostr auth**: stripped Google OAuth,
  Google Drive backup, `googleid`, and `play-services-auth` SDKs, and shipped
  full sovereign Nostr sign-in:
  - **NIP-55 external signer (Amber)** restored for signing and DM encryption
    without exposing your private key to the app.
  - **NIP-49 encrypted key backups (`ncryptsec1…`)**: scrypt +
    XChaCha20-Poly1305 login unlock and encrypted export from both onboarding
    and Settings → Keys (with `log_n` DoS bounds and AAD verification).
  - **NIP-06 recovery phrases**: 12/24-word BIP-39 mnemonic login
    (`m/44'/1237'/0'/0/0`) with Unicode whitespace normalization and
    fail-closed checksum validation.
  - **Mandatory signup backup step**: new accounts confirm key backup
    (reveal/copy, password-protected `ncryptsec`, or OS password manager)
    before continuing onboarding, resilient to background process death.
- **Embedded Tor (`kmp-tor 2.4.0`) & compact APK packaging**:
  - Fail-closed Tor routing (`127.0.0.1:9` discard proxy while bootstrapping,
    live client pool eviction on toggle), pre-login corner toggle + drawer
    toggle, `SafeHttp` no-clearnet-DNS-leak mode under Tor, and BUD-10
    `BlossomUriResolver` / `SplashViewModel` routed through `HttpClientFactory`.
  - Compressed native library packaging (`jniLibs.useLegacyPackaging = true`),
    cutting the direct APK download roughly in half.
- **DM seal authentication** (upstream #675): NIP-17 rumor authors (kinds 14,
  15, 7, 1) are authenticated against the kind-13 seal's signature and bound
  to the seal's pubkey before a message is trusted.
- **Fail-closed BIP-39 validation** (upstream #690): validates wordlist
  membership and checksum, normalizes Unicode spaces, and fails closed if the
  wordlist is missing or truncated.
- **SSRF, Lightning & media hardening**: LNURL chunked/HTTP-2 response fix,
  redirect/callback SSRF protection, pre-pay BOLT-11 verification + zap
  receipt consistency checks, DM media auto-fetch gated behind a setting (no
  zero-click IP leak; 25 MB cap, SHA-256 verification, decompression-bomb
  guard), and crash-log secret redaction.
- **Dedicated Fire Wisp relay & free public Blossom defaults**:
  - Prepends `wss://firewisp.relay.rtard.de` to default relays (anti-spam
    `strfry` relay with NIP-13 PoW >= 12 bits on public posts/reactions, kind
    allowlist, mention caps, and per-pubkey rate limits).
  - Defaults media uploads to `https://blossom.nostr.build` with automatic
    fallback to `https://blossom.primal.net` (users can configure any custom or
    private Blossom server in Settings).
- **Dark Wisp UX & protocol ports**:
  - Undo reposts + NIP-09 author-verified deletion + profile scroll stability
    (`#106`).
  - Image alt text via NIP-92 `imeta` (`#92`).
  - Hashtag muting (`t`-tags) with immediate feed re-filtering (`#61`).
  - Blossom BUD-05 `t=media` vs BUD-02 `t=upload` auth separation (`#104`),
    preserving fail-closed SHA-256 descriptor verification.
  - One-line previews in compact notifications (`#105`).

### Notes
- Own package ID `de.rtard.wisp`, launcher name "Fire Wisp": installs
  side-by-side with upstream Wisp (`com.wisp.app`). Restore and verify your
  recovery phrase inside Fire Wisp before uninstalling upstream.
- Both the built-in self-custodial Spark Lightning wallet (Breez SDK) and
  NWC (Nostr Wallet Connect) are enabled.
- arm64-v8a only, Android 8.0+.
- Verify the APK against `SHA256SUMS`; signing certificate SHA-256:
  `3b99014bdceabeaa0575d8c6aac39150d6fdde78371140384789e0eb3590256a`.
