# Security Hardening & Audit Invariants

## H-3: Vendored `slimt` / SentencePiece (`CVE-2026-1260`) Assessment

- **Observed vendored state:**
  - `third_party/slimt/3rd-party/sentencepiece/VERSION.txt`: `0.2.00`
  - `third_party/slimt/3rd-party/sentencepiece/src/normalizer.cc:318`:
    `PrefixMatcher::PrefixMatcher` calls `trie_->build(key.size(), const_cast<char **>(&key[0]), nullptr, nullptr)` without explicit key lengths (`< 0.2.1` upstream behavior tracked by `CVE-2026-1260`).
- **Exploitability assessment in Fire Wisp:**
  - `SlimtNative` only loads translation models managed by `TranslationModelManager` (`app/src/main/kotlin/com/wisp/app/translate/TranslationModelManager.kt`).
  - Model manifests are bundled as signed APK assets (`TranslationModelManifest.kt`), downloaded over `HttpClientFactory.getDownloadClient()`, bounded by `MAX_COMPRESSED_BYTES` and `compressedBytes`, and strictly verified by **SHA-256** (`MessageDigest.getInstance("SHA-256")`) before decompression or activation into `filesDir/translation-models`.
  - Arbitrary user-supplied or relay-advertised SentencePiece model files are never loaded, so remote exploitation via feed/Nostr inputs is blocked.
- **Planned remediation:** On the next native NDK dependency update window (`v1.3.9+`), bump `third_party/slimt/3rd-party/sentencepiece` to `>= 0.2.1` (or patch `PrefixMatcher` to pass explicit key lengths to `Darts::DoubleArray::build`).

## L-1: `network_security_config.xml` & `HttpClientFactory` / `SafeHttp` Invariant

- `app/src/main/res/xml/network_security_config.xml` sets `cleartextTrafficPermitted="true"` globally only because Android `<domain-config>` cannot express dynamic local-relay IP ranges (`127.0.0.1`, `::1`, RFC 1918, `*.local`).
- Enforced Kotlin transport boundaries:
  - Non-local relays require `wss://` (`RelayConfig`).
  - Local `ws://` relays are isolated to `HttpClientFactory.getLocalRelayClient()`, whose interceptor rejects any non-local host.
  - Media playback (`HttpClientFactory.getMediaClient()`) wraps requests with `SafeHttp.createGuardedMediaClient(...)`: validates every initial URL, redirect hop, and HLS subrequest via `SafeHttp.validateMediaUrl(...)`, attaches `SafeHttp.ssrfGuardingDns(...)` when Tor is OFF to block DNS rebinding into loopback/private/link-local/CGNAT/ULA ranges, and leaves remote SOCKS5h DNS intact when Tor is ON (zero clearnet DNS leak).

## L-2: `android:largeHeap="true"` Rationale

- Documented in `app/src/main/AndroidManifest.xml`: retained intentionally to avoid OOM crashes during simultaneous ObjectBox feed indexing, Coil / Media3 bounded 180 MiB caches, and native Bergamot + SentencePiece offline neural translation model loading on mid-range Android devices.

## Video Disk Cache Privacy Invariant (`VideoCache.kt`)

- `VideoCache` caches only clean public VOD HTTP(S) URLs without query parameters/signatures or embedded credentials.
- Direct Messages (`DmBubble.kt`), Private Groups (`GroupRoomScreen.kt`), live streams, `.m3u8` / HLS manifests & encryption keys, and signed URLs (`?token=...`, etc.) bypass disk caching completely.
- `VideoCache.clear(context)` releases active cache instances and deletes cached bytes plus Media3's SQLite cache index on both account switch and logout (`Navigation.kt`).

*(Status update for H-3 as of v1.3.15: vendored `sentencepiece` remains at `0.2.00`; target update deferred past `v1.3.9+` and still open for the next NDK dependency bump.)*

## NIP-5D Napplet Sandbox & Manifest Invariants (`NappletLoader.kt`, `NappletPlayerScreen.kt`, `ArcadeScreen.kt`)

### Enforced in `v1.3.15`
- **Virtual-origin isolation:** Bundles execute as top-level documents on `https://<sha256[:32]>.napplet.localhost/index.html` (32-hex label satisfies RFC 1035 63-octet DNS label limit; avoids `about:srcdoc` iframe breakage).
- **Deny-all network boundary:** `WebViewClient.shouldInterceptRequest` passes only `data:`, `blob:`, and `about:` natively, serves HTML only for the exact virtual host `/` or `/index.html`, and returns HTTP `403` for all other requests.
- **Synchronous `<head>` shim:** Captures `window.NappletHost` inside a private closure, deletes/freezes `window.NappletHost` to `undefined`, neutralizes `fetch`/`XMLHttpRequest`/`WebSocket`/`EventSource`/`navigator.sendBeacon`, and exposes a frozen `window.napplet` API.
- **Bundle integrity & storage isolation:** `NappletLoader` enforces `<= 10 MiB` reads and fail-closed `SHA-256(bytes) == x` before caching or rendering; `NappletStorageStore` isolates key-value data per `(accountPubkeyHex, dTag)` and exposes `clearForAccount`.
- **WebView defaults:** Cookies, third-party cookies, `domStorageEnabled`, `databaseEnabled`, `allowFileAccess`, `allowContentAccess`, geolocation, and mixed content are disabled; `onPermissionRequest` denies all WebView permissions.

### Open Remediation Checklist (target `v1.3.16`)
- [ ] **Manifest authenticity (`NappletLoader.kt`):** Enforce BIP-340 Schnorr signature + event ID verification, `event.pubkey == decoded.author`, `dTag == decoded.dTag`, and `subId == sentSubId` in both `RelayPool.queryRelays` and `fetchManifestDirect`.
- [ ] **Manifest cache key (`NappletLoader.kt`):** Key offline manifest cache by `(authorPubkey, dTag)` instead of `dTag` alone.
- [ ] **Blossom bundle transport (`NappletLoader.kt`):** Switch bundle fetch from `SafeHttp.validatePreviewUrl` + redirect-following `getDownloadClient()` to HTTPS-only `SafeHttp.executeGuardedGet` with `SafeHttp.ssrfGuardingDns` when Tor is OFF.
- [ ] **R8 keep rule (`app/proguard-rules.pro` & `NappletPlayerScreen.kt`):** Make `NappletJsBridge` `internal`, remove bogus `-keepattributes JavascriptInterface`, explicitly keep the bridge class + `@JavascriptInterface` methods, and verify retention in release DEX/mapping.
- [ ] **Signing prompt transparency (`NappletPlayerScreen.kt`):** Render event `tags` alongside `kind` and `content` in the signing/publishing `AlertDialog`.
- [ ] **WebView/CSP hardening (`NappletPlayerScreen.kt`):** Add `form-action 'none'; worker-src 'none';` to `NAPPLET_CSP_HEADER`; set `javaScriptCanOpenWindowsAutomatically = false`, `cacheMode = LOAD_NO_CACHE`, and API 26–29 file/universal access flags `false`; deny `onGeolocationPermissionsShowPrompt`, `onCreateWindow`, and `onJsAlert`/`onJsConfirm`/`onJsPrompt` in `WebChromeClient`; wire `AndroidView(onRelease = ...)` and `key(bundle.sha256Hex, reloadNonce)`.
- [ ] **Tor external-browser guard (`ArcadeScreen.kt`):** Gate `onOpenExternal` (`ACTION_VIEW`) behind an explicit clearnet-bypass confirmation when `HttpClientFactory.isTorActive()` is true.

## Tor Transport Rotation & Media Teardown Invariants (`WispApp.kt`, `HttpClientFactory.kt`)

- **Fail-closed Tor boot:** When `TorPreferences.isEnabled()` is true, `WispApp.onCreate()` sets `HttpClientFactory.TorSocks.Pending` (`127.0.0.1:9` discard proxy + `torFailClosedDns` throwing `UnknownHostException`) before any repository can touch the network.
- **Coil 3 dynamic client delegation:** `WispApp.newImageLoader()` wraps `OkHttpNetworkFetcherFactory` in a delegating `okhttp3.Call.Factory { HttpClientFactory.getImageClient().newCall(it) }` so Coil 3's internal `Lazy` cache never pins a shut-down pre-toggle `OkHttpClient`. `BlossomUriResolver` compares `HttpClientFactory.getImageClient()` by identity and rebuilds on rotation.
- **Active socket & player teardown:** `HttpClientFactory.setTorSocks()` cancels and evicts every tracked client in `liveClients`, clears `Nip11` cache, tears down `PipController` and `AudioPlayerController` on the Main looper when Tor switches ON (`F-140`), and increments `clientGeneration` on `Ready`/`Off` so failed images auto-retry.
- **Open hardening (`v1.3.16`):** Change `_clientGeneration` increment in `HttpClientFactory.setTorSocks()` to atomic `MutableStateFlow.update { it + 1 }` and mark the shutdown thread `isDaemon = true`.

## Release Signing & Supply-Chain Invariants (`.github/workflows/release-fork.yml`, `dist/`)

- **Canonical CI signing & cert pinning:** `fork-release` runs `testDebugUnitTest` (with SHA-256-pinned Robolectric SDK jars), builds `assembleRelease`, verifies `apksigner` against pinned cert SHA-256 `3b99014bdceabeaa0575d8c6aac39150d6fdde78371140384789e0eb3590256a`, verifies `output-metadata.json` against `dist/release.json` and tag `v<version>`, and publishes `wisp-<version>.apk` + `SHA256SUMS`.
- **Kind-scoped headless Nostr signing:** `dist/publish-ngit.sh --keepass` and `dist/publish-zapstore.sh --keepass` fetch separate scoped NIP-46 `bunker://` URIs from KeePassXC (`billy-l1.kdbx` via `billy-secret`) backed by `firewisp-release-bunker` on Umbrel (strict event-kind allowlists; `nip04_*`/`nip44_*` denied; no raw `nsec` on disk).
- **Open hygiene:** Remove deprecated `--proton` / `pass-cli` blocks from `dist/publish-ngit.sh` and `dist/publish-zapstore.sh`, reconcile legacy `/srv/*.rtard.de` deploy echoes in `dist/publish.sh`, and update the tag-trigger comment in `.github/workflows/release-fork.yml`.
