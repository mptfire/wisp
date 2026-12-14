# Security Policy

## Reporting a Vulnerability

Fire Wisp uses **GitHub Private Vulnerability Reporting** for coordinated security and privacy disclosures.

- **Report privately:** <https://github.com/mptfire/wisp/security/advisories/new>
- **Please do not** open public GitHub issues, pull requests, or public Nostr posts for undisclosed security or privacy vulnerabilities.

### What to Include

To help us triage and verify quickly, please include:

- Affected commit hash, tag, or app version (`versionName` / `versionCode`)
- Impacted component, file path(s), and threat/privacy model impact
- Minimal reproduction steps or static/runtime proof-of-concept
- Any suggested remediation or constraints (optional)

## Supported Versions

Security and privacy fixes target the active Fire Wisp fork release branch (`release/v1.3.0-fork.1`) and the latest published release.

## Verifying Official Releases

Official Fire Wisp Android (`de.rtard.wisp`) APKs published via GitHub Releases, <https://app.firewisp.de>, and Zapstore are signed with the following certificate SHA-256 fingerprint:

```text
3b99014bdceabeaa0575d8c6aac39150d6fdde78371140384789e0eb3590256a
```
