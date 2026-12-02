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
