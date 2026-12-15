# AGENTS.md — SpinLog

This repository (`Type-KMT/SpinLog`) is a **public, privacy-first Android application** for viewing Spotify Extended Streaming History locally on-device.

## Common Engineering Rules
All agents working on this repository must follow the shared engineering and safety rules in [`docs/AI_COMMON_RULES.md`](docs/AI_COMMON_RULES.md) (distributed verbatim from `Type-KMT/all-agent-rules`). When rules conflict, apply the stricter safety requirement.

## Non-Negotiable Privacy & Safety Rules
1. **No Personal Data in Repo**: Never commit real Spotify export files (`*.zip`, `Streaming_History_*.json`, `my_spotify_data*`), IP addresses, personal listening logs, or signing keys. Test fixtures must be 100% synthetic/fictional.
2. **No `ip_addr` Storage**: The parser must discard `ip_addr`, `ip_addr_decrypted`, `username`, and `user_agent_decrypted` during streaming parse. Never add an `ip_addr` column to Room DB, never include IP or user identifiers in hashes, and never persist raw exception messages containing personal data.
3. **Local-First**: All history analysis runs locally on-device. Optional external network calls (Phase 3+ oEmbed artwork) must be opt-in/cache-backed and respect an offline-only toggle.
4. **Atomic Import & Mutual Exclusion**: Whole-archive imports must execute atomically in a single Room transaction so failures or cancellation leave existing DB data untouched, and import/reset operations must be mutually exclusive.

## Git & Verification Rules
- Never push directly to `main`, never force push, and never merge without explicit user approval.
- Work on a dedicated feature branch and open a **Draft PR** (`gh pr create --draft`).
- Standard verification is unit tests (`./gradlew test :app:compileDebugKotlin --no-daemon`). Do not run APK signing or device installation unless explicitly requested.
- Keep pure domain/parser/analytics logic inside the `:core` JVM module and export Room schemas under `app/schemas/`.
