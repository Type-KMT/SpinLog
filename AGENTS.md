# AGENTS.md — SpinLog

This repository (`Type-KMT/SpinLog`) is a **public, privacy-first Android application** for viewing Spotify Extended Streaming History locally on-device.

## Non-Negotiable Privacy & Safety Rules
1. **No Personal Data in Repo**: Never commit real Spotify export files (`*.zip`, `Streaming_History_*.json`, `my_spotify_data*`), IP addresses, personal listening logs, or signing keys. Test fixtures must be 100% synthetic/fictional.
2. **No `ip_addr` Storage**: The parser must discard `ip_addr` during streaming parse. Never add an `ip_addr` column to Room DB or persist raw IP addresses anywhere.
3. **Local-First**: All history analysis runs locally on-device. Optional external network calls (Phase 3+ oEmbed artwork) must be opt-in/cache-backed and respect an offline-only toggle.

## Git & Verification Rules
- Never push directly to `main`, never force push, and never merge without explicit user approval.
- Work on a dedicated feature branch and open a **Draft PR** (`gh pr create --draft`).
- Standard verification is unit tests (`./gradlew test`). Do not run release/APK signing or device installation unless explicitly requested.
- Keep pure domain/parser/analytics logic inside the `:core` JVM module so it stays fast and testable independently of Android UI.
