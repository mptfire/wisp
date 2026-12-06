# Roadmap

## NIP-XX Bitcoin block-height tags (nostr-protocol/nips#2568)

Fire Wisp already emits the canonical `["blockheight", "<height>"]`
tag (opt-out, no relay changes). Remaining work, in order:

- [ ] **Read path** — render heights from inbound events:
  canonical `blockheight` wins; legacy `block_height` is a
  fallback only when the canonical tag is absent (label it
  legacy-sourced); multiple tags → first occurrence in tag
  order; `block_height` ignored whenever `blockheight` exists.
- [ ] **Verify path** (when the 3rd `<blockhash>` element ships
  in events): fetch the block header; hash↔height must match —
  a mismatch invalidates the tag; a verified pair outranks any
  bare height (gives the **not-before** bound; pairs with
  NIP-03 OTS **not-after** for a verifiable creation window).
- [x] **Emit path** — compliant today: canonical tag only,
  never `block_height`, never both spellings.
- [ ] Display rule reference: precedence section of #2568
  (commit 4a2fa71, nostr-protocol/nips).
