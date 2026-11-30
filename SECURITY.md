# Security Policy

ENCRYNX is an academic prototype (CAP205 CA2). It has **not** had an independent security audit, so please don't rely on it for life-critical communication.

## Security model in brief

- **Identity:** each phone has an EC P-256 key pair in the Android Keystore. The Device ID is derived from the public key.
- **Direct mode:** signed ECDH handshake, HKDF-SHA256 session keys, AES-256-GCM frames, increasing sequence numbers for replay protection.
- **Mesh mode:** every packet is ECDSA-signed; only verified packets are relayed. Direct messages are end-to-end encrypted to the recipient. The public room is signed but **not** encrypted.
- **At rest:** message text is encrypted with a Keystore AES-256-GCM key. A SHA-256 hash-chain ledger makes edits to the records detectable.

Full details: [`docs/SRS.md`](docs/SRS.md), Sections 4–5.

## Known limitations

- Mesh direct messages do not provide full forward secrecy: a phone's long-term mesh key decrypts its past mesh DMs.
- Mesh freshness checks rely on phone clocks being within about 5 minutes of each other.
- Direct-mode links drop if Android stops the app in the background.

## Reporting a vulnerability

Please **do not** open a public issue for security problems. Contact the maintainer privately through GitHub ([@abhinavrenjithg-sys](https://github.com/abhinavrenjithg-sys)) and include:

1. What you found and why it matters.
2. Steps to reproduce it, and the app version (Android Settings → Apps → ENCRYNX, or `versionName` in `app/build.gradle`).
3. Any proof-of-concept code or logs.

We aim to reply within 7 days.
