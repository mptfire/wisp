# Fire Wisp Android — Scruple eCash (SIP-0002) Integration Plan

- **Date:** 2026-12-28
- **Status:** Scoped & security-reviewed; awaiting owner go-ahead
- **Reference Sources Inspected:**
  - SIP-0002 Kotlin Android reference implementation (shared codebase lineage)
  - `scruple-money/scruple-mint` (`v0.2.0` signed tag `adb9cc01d6469712a8d551800145d048d3f299db`) — Rust SIP-0002 wallet FFI & Kotlin Android SDK (`money.scruple:scruple-cash-android:0.2.0`)
  - `scruple-money/sips` (`sip-0002.md`) — SIP-0002 post-quantum federated eCash & Scruple Tips (`kind: 10022`, `kind: 9322`)

---

## 1. Architecture & Protocol Summary

Scruple eCash uses a post-quantum Rust wallet engine (`libscruple_cash_ffi.so`, UniFFI + JNA AAR, `arm64-v8a`) with SQIsign Round-3 L1 P2PK note locks, ML-DSA-65 attested federation roots, hardware-Keystore-wrapped storage (`filesDir/scruple-ecash/mainnet_<pubkey>`), WAL rollback, and quorum `/v1/restore`.

- **Discovery (`kind: 10022`, replaceable):** Publishes active 166-hex SQIsign pubkey (`pubkey`), optional retired keys (`pubkey_prev`), accepted SIP-0002 federations (`mint`, `<fed_id>`, `<gateway_url>`), and optional preferred tip relays (`relay`).
- **Scruple Tips (`kind: 9322`):** Regular Nostr events embedding a context-bound P2PK-locked `scashA...` bearer token (`scash`, `salt`, `p`, `u`, `amount`, optional `e`/`a`/`k`). Recipients can auto-claim or manually redeem offline-delivered tips via mandatory swap-on-receipt into fresh HD notes.
- **Encrypted Relay Backup (`kind: 30078`, NIP-44):** Opt-in self-encrypted backup of the 24-word BIP-39 Scruple recovery phrase with per-relay status and deletion support.
- **Default Mainnet Federation:** `https://scruple.grownostr.org` (`ScrupleNetwork.MAINNET`), with support for joining additional federations and 24-word BIP-39 restore.

---

## 2. Security, Privacy & Build Audit Findings (Mandatory Controls)

### Finding 1 — Tor Clearnet Leak in Rust SDK (HIGH PRIVACY)
- **Receipt:** `scruple-mint/crates/scruple-cash-wallet/Cargo.toml:26` uses `reqwest = { version = "0.12", default-features = false, features = ["json", "rustls-tls-webpki-roots"] }` (no `socks` feature) and `client.rs:55-71` builds a direct clearnet `reqwest::Client`.
- **Required Control (Fail-Closed):**
  1. Never auto-create or auto-join any federation on app startup or onboarding. Scruple eCash is strictly **opt-in** (activated only when the user taps **Enable Scruple eCash** inside the Wallet tab).
  2. Gate every network-touching call in `ScrupleRepository`, `ScrupleTipReceiver`, and `ScruplePendingMonitor` on `!HttpClientFactory.isTorActive()`.
  3. While Tor is active, fail closed (zero clearnet requests), pause pending polling/auto-claim, and display an explicit banner in the Scruple Wallet tab explaining that mint network requests are paused while Tor is enabled.
  4. *(Follow-up track)* Upstream a `socks` proxy option to `scruple-mint` so Fire Wisp can pass `socks5h://127.0.0.1:<torPort>` directly into `FederationClient`.

### Finding 2 — Toolchain & Supply-Chain Requirements
- **Kotlin Upgrade:** `money.scruple:scruple-cash-android:0.2.0` carries Kotlin `2.2` metadata; `gradle/libs.versions.toml` must bump `kotlin` from `2.0.21` to `2.2.20` (also unblocks future `kmp-tor` upgrades).
- **Local + CI Native SDK Build:** The SDK is not yet on Maven Central; it is compiled from pinned `scruple-mint` commit `60de6ea87e4c3ae42e68d9e229a97ffa522f3bd1` (`aarch64-linux-android`, Android NDK, `publishToMavenLocal`).
  - Local machine verified ready: `rustc`, `cargo`, `aarch64-linux-android`, and NDK `28.2.13676358` are already installed.
  - GitHub Actions `.github/workflows/release-fork.yml` must add the pinned `scruple-mint` checkout + `actions/cache` for `~/.m2/repository/money/scruple` + `check-scruple-natives` verification.
- **R8 / ProGuard Rules:** Add defense-in-depth keep rules for `money.scruple.ecash.ffi.**` and `com.sun.jna.**` in `app/proguard-rules.pro`.

### Finding 3 — Relay Subscription Budget & Coexistence with Lightning
- Keep **Lightning (NWC)** as a first-class wallet — do **not** overwrite or replace Zaps globally.
- Add a clean **`Lightning | Scruple eCash`** segmented switcher inside `WalletScreen`.
- In `ZapDialog` / note actions: offer **Scruple Tip (`℈`)** alongside Lightning Zap whenever the recipient advertises a valid `kind: 10022` config and the user has Scruple eCash enabled.
- Preserve the 10-subscription relay cap: fold `kind: 9322` into the existing notifications filter (rather than adding a separate permanent `"tips"` subscription), and only run `ScrupleTipReceiver` auto-claim when the user has an active Scruple wallet and Tor is off.

### Finding 4 — Account Isolation, Signer Permissions & Hygiene
- Isolate wallet files (`mainnet_<pubkey>`), transaction history, and claimed note/event sets per Nostr pubkey; close wallet and reload state on every account switch and logout hook in `Navigation.kt`.
- Add `sign_event:9322` and `sign_event:10022` to `Nip46.DEFAULT_PERMISSIONS` and `RemoteSignerBridge.DEFAULT_PERMISSIONS`.
- Enforce `FLAG_SECURE` on 24-word recovery phrase / seed QR screens (`ScrupleSeedQr`).
- Update `firewisp-nip-kind-catalog.md` (`kind: 9322`, `kind: 10022`) and ensure zero casual third-party client mentions in ported files/strings.

---

## 3. Implementation Phases

1. **Phase 1 — Toolchain & SDK Plumbing:**
   - Build & publish pinned `money.scruple:scruple-cash-{core,android}:0.2.0` (`60de6ea8`) to `~/.m2/repository`.
   - Bump Kotlin `2.0.21` → `2.2.20` in `gradle/libs.versions.toml`, add `mavenLocal()`, `scruple-cash-android`, and `jna` AAR dependencies in `settings.gradle.kts` & `app/build.gradle.kts`, update `app/proguard-rules.pro`, and add the cached SDK build step to `.github/workflows/release-fork.yml`.
   - Verify existing full `gradlew-safe testDebugUnitTest` passes cleanly on Kotlin `2.2.20`.
2. **Phase 2 — Core Protocol & Tor-Safe Repository:**
   - Port & adapt `NipScrupleTips.kt` (`kind: 10022` / `kind: 9322`), `ScrupleRepository.kt`, `ScruplePendingMonitor.kt`, `ScrupleRestore.kt`, `ScrupleTxHistory.kt`, `ScrupleBalanceUnit.kt`, `ScrupleTipManager.kt`, and `ScrupleTipReceiver.kt` under `com.wisp.app.*`.
   - Enforce opt-in creation, `!HttpClientFactory.isTorActive()` fail-closed gate on all mint HTTP calls, `ProfileRepository` `kind: 10022` caching, and `Navigation.kt` account-switch/logout cleanup.
3. **Phase 3 — Wallet, Tipping & Notifications UI:**
   - Add `Lightning | Scruple eCash` tab switcher to `WalletScreen.kt`.
   - Port `ScrupleWalletScreen.kt`, `ScrupleRelayBackup.kt`, `ScrupleSeedQr.kt` (`FLAG_SECURE`), `ScrupleTipSheet.kt`, `ScrupleTokenCard.kt`, and `ScrupleTipAnimation.kt`.
   - Wire `kind: 9322` into `NotificationRepository` (with manual "Redeem to wallet" action for unclaimed tips) and optional `℈` Scruple Tip button in `ZapDialog` / notes when recipient supports `kind: 10022`.
4. **Phase 4 — Verification & Single Staging APK:**
   - Port unit tests (`NipScrupleTipsTest`, `ScrupleBalanceUnitTest`, `ScrupleRestoreTest`, `ScruplePendingMonitorTest`, plus new Tor fail-closed & account-isolation tests).
   - Verify `lib/arm64-v8a/libscruple_cash_ffi.so` and `lib/arm64-v8a/libjnidispatch.so` inside the APK, run `check_release_parity.py` + `probe-nostr-health.mjs --strict`, push to private Umbrel Gitea, then build ONE `assembleStaging` APK on owner go-ahead.

---

## 4. Future Wallet Roadmap — Cashu NIP-60 / NIP-61 (Parked for Later Milestone)

Evaluated 2026-12-29 for post-Scruple wallet expansion:

- **Why Cashu NIP-60/61 fits Fire Wisp:**
  - Provides a zero-setup, **Tor-native** Bitcoin sat eCash wallet (solving NWC onboarding friction and Scruple's current lack of Rust `reqwest` SOCKS5 support).
  - Pure-Kotlin implementation reuses already-bundled `secp256k1-kmp`, `bcprov`, `HttpClientFactory` (Tor SOCKS5 + `SafeHttp` SSRF guards), `ObjectBox`, and `NostrSigner` (`LOCAL`/`REMOTE`/`BUNKER`), needing only `kotlinx-serialization-cbor` (~50 KB, zero new native `.so` binaries).
- **Primary engineering risk:** Nostr relays (`kind:17375` config, `kind:7375` unspent proofs, `kind:7376` history) are eventually consistent and often drop NIP-09 `kind:5` deletions, so multi-device spends require mandatory `NUT-07` (`/v1/checkstate`) reconciliation, crash-safe local-first ObjectBox WAL commits before publishing rollover events, and strict allowlisting of configured mints before auto-claiming `kind:9321` Nutzaps.
- **Planned split (~4–6 focused weeks, parked after v1.3.20 stabilization):**
  1. **Cashu M1 (NIP-60 Wallet):** Pure-Kotlin NUT-00/01/02/03/04/05/07/10/11/12/13 core + Tor-routed mint client + ObjectBox proof WAL + relay rollover sync.
  2. **Cashu M2 (NIP-61 Nutzaps):** `kind:10019` receive info + `kind:9321` Nutzaps integrated into existing Notifications and Zap composer pipelines.
