# Fire Wisp v1.3.18 — Remaining Graphics Brief

- **Version:** `v1.3.18` (`versionCode 109`)
- **Date:** 2026-12-28
- **Style:** Fire Wisp Ember palette (dark obsidian `#120D0A` + ember orange `#FF6B2B` / warm amber + crisp white; icons must be clean single-color tintable SVGs that read cleanly in both Ember Dark and Ember Light).
- **Already covered (do NOT recreate):**
  - All 15 Arcade Beta game covers (including Wormstr Offline & NOSTRBLASTMAS) are live HTTP 200.
  - Official Scruple `℈` badge & symbol SVGs (`ic_scruple_logo.xml`, `ic_scruple_symbol.xml`) are already sourced from `scruple.money`.
  - Store screenshots (`01`–`06`) will be captured directly from the handset after `v1.3.18` staging install.

## 1. Release Banner Graphic (16:9) — if not already rendered with the release post
- **Size:** `1920x1080` (PNG or WebP, 16:9)
- **Title:** Fire Wisp v1.3.18
- **Subtitle:** Scruple eCash, Nostr Forums, Live Raids & Spaces, NIP-85 & 15 Arcade Games
- **5 Short Callouts (keep high-level — no CVE/security internals):**
  1. **Opt-In Scruple eCash (SIP-0002)** — post-quantum eCash alongside Lightning (NWC), bearer tokens & offline Scruple Tips
  2. **Nostr Forums (NIP-7D / NIP-22)** — Fire Wisp Talk, Scruple Talk & custom relays right inside Chat
  3. **Live Raids, Zap Goals & Audio Spaces** — host-verified Raids, Zap Goal bars, Top Zappers, VODs & `All | Video | Spaces`
  4. **Opt-In NIP-85 Trusted Assertions** — off by default, Brainstorm preset + custom relay, follower counts & caution pills
  5. **Arcade Beta (15 Games)** — added Wormstr (Offline) & NOSTRBLASTMAS inside Fire Wisp's offline sandbox

## 2. Optional Bespoke In-App Vector Icons (SVG — `24x24` viewBox, `2px` stroke, tintable `#FFFFFF`)
*Note: Material fallback icons already ship cleanly; create these only if you want custom Fire Wisp line-art parity with our bottom-nav icons:*
1. **`ic_forums.svg`** — Nostr Forums (threaded bulletin / speech-cards motif for Chat → Forums).
2. **`ic_audio_space.svg`** — Interactive Audio Spaces (`kind: 30312` live mic / soundwave badge for `All | Video | Spaces`).
3. **`ic_live_raid.svg`** — Live Stream Raid (`kind: 1312` lightning/arrow hop motif for Start Raid & countdown banner).
4. **`ic_nip85_shield.svg`** — Trusted Assertions shield + checkmark/graph motif for Settings → Safety & Filters & profile NIP-85 rank badge.

## Deliverables
- Plain SVGs (`24x24`, no embedded bitmaps, no masks/filters so Android VectorDrawable imports cleanly) + `1920x1080` PNG banner (if needed).
