# SpinLog

Privacy-first Android viewer for **Spotify Extended Streaming History** (`my_spotify_data.zip`), built with Kotlin, Jetpack Compose, Room, and Material 3 Expressive.

## Highlights
- **100% Local Processing**: Import `my_spotify_data.zip` (or individual `Streaming_History_*.json` files) directly from your Android device without uploading personal data to any server.
- **Privacy by Design**: `ip_addr` is discarded immediately during streaming parse and is never stored in the database.
- **Incremental Updates**: Re-importing a newer Spotify export ZIP merges new records and skips duplicates automatically via deterministic SHA-256 record fingerprints.
- **Flexible Counting**: Defaults to counting plays ≥ 30 seconds and separating podcasts, with toggles to inspect all plays (including skips) or podcasts.

## Architecture
- `:core` — Pure Kotlin/JVM module containing streaming ZIP/JSON parsing, SHA-256 deduplication, device family normalization, and analytics aggregation.
- `:app` — Android application (Jetpack Compose, Material 3, Room DB, SAF document import).

## Roadmap
- [x] **Phase 1**: Project foundation, Room DB schema, streaming ZIP/JSON import, SHA-256 deduplication, IP discard contract, core unit tests, CI workflow.
- [ ] **Phase 2**: Material 3 Expressive dashboard, yearly/monthly trends, period rankings.
- [ ] **Phase 3**: Artist/track deep dive, searchable history timeline, on-demand Spotify oEmbed artwork cache & Spotify deep links.
- [ ] **Phase 4**: Listening Clock (24h), weekday×hour heatmap, rediscovery & low-skip favorites, Wrapped share image export, GitHub Releases APK workflow.

## Build & Test
```bash
./gradlew test
```

## License
MIT License. SpinLog is an independent open-source project and is not affiliated with or endorsed by Spotify AB.
