# SpinLog

Privacy-first Android viewer for **Spotify Extended Streaming History** (`my_spotify_data.zip`), built with Kotlin, Jetpack Compose, Room, and Material 3 Expressive.

## Highlights
- **100% Local Processing**: Import standard (non-ZIP64) `my_spotify_data.zip` archives—or individual `Streaming_History_*.json` files—directly from your Android device without uploading personal data to any server. *(ZIP64 archives are not supported in Phase 1 and are rejected safely without modifying existing data.)*
- **Privacy by Design**: `ip_addr` and user identifiers are discarded immediately during streaming parse and are never stored in the database or included in deduplication hashes.
- **Atomic Incremental Updates**: Re-importing a newer Spotify export ZIP merges new records and skips duplicates automatically via unambiguous SHA-256 record fingerprints inside a single Room transaction (failures or cancellation roll back cleanly without touching existing data).
- **Flexible Counting**: Defaults to counting plays ≥ 30 seconds and separating podcasts, with toggles to inspect all plays (including skips) or podcasts.

## Architecture
- `:core` — Pure Kotlin/JVM module containing streaming ZIP/JSON parsing, unambiguous SHA-256 deduplication, device family normalization, and analytics aggregation.
- `:app` — Android application (Jetpack Compose, Material 3, Room DB with exported schemas, SAF document import).

## Roadmap
- [x] **Phase 1**: Project foundation, Room DB schema (with schema export), atomic streaming ZIP/JSON import, unambiguous SHA-256 deduplication, IP discard contract, core & Room unit tests. *(Note: GitHub Actions CI workflow is deferred to a later step.)*
- [ ] **Phase 2**: Material 3 Expressive dashboard, yearly/monthly trends, period rankings.
- [ ] **Phase 3**: Artist/track deep dive, searchable history timeline, on-demand Spotify oEmbed artwork cache & Spotify deep links.
- [ ] **Phase 4**: Listening Clock (24h), weekday×hour heatmap, rediscovery & low-skip favorites, Wrapped share image export, CI & GitHub Releases APK workflow.

## Build & Test
```bash
./gradlew test :app:compileDebugKotlin --no-daemon
```

## License
MIT License. SpinLog is an independent open-source project and is not affiliated with or endorsed by Spotify AB.
