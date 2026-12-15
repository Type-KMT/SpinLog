# SpinLog

Privacy-first Android viewer for **Spotify Extended Streaming History** (`my_spotify_data.zip`), built with Kotlin, Jetpack Compose, Room, and Material 3 Expressive.

## Highlights
- **100% Local Processing**: Import standard (non-ZIP64) `my_spotify_data.zip` archives—or individual `Streaming_History_*.json` files—directly from your Android device without uploading personal data to any server. *(ZIP64 archives are not supported and are rejected safely without modifying existing data.)*
- **Privacy by Design**: `ip_addr` and user identifiers are discarded immediately during streaming parse and are never stored in the database or included in deduplication hashes.
- **Atomic Incremental Updates**: Re-importing a newer Spotify export ZIP merges new records and skips duplicates automatically via unambiguous SHA-256 record fingerprints inside a single Room transaction (failures or cancellation roll back cleanly without touching existing data).
- **Expressive Dashboard, Trends & Rankings**: Explore your listening hours, yearly & monthly trend charts, full device breakdown, and Top 50 rankings (Artists, Tracks, Albums) across All-Time, Last 30/90/365 Days (anchored to the latest timestamp in your archive), or any specific year—with toggles for ≥ 30s plays, podcasts, and video tracks.
- **Deep Dive, Searchable Timeline & Opt-In oEmbed Cache**: Tap any artist, track, or album to inspect its history, trends, sub-rankings, device share, and Spotify deep links; search and filter your full playback timeline by keyword, device, or skip status. Optional Spotify oEmbed artwork fetching is strictly **opt-in** (default OFF) and respects an **offline-only mode** (default ON) with local disk/memory caching, safe image decoding, and strict HTTPS host allowlists.
- **Listening Insights & Local Wrapped PNG Export**: Inspect your 24-hour Listening Clock, 7×24 weekday×hour heatmap, rediscovery tracks (unplayed for ≥ 90 days anchored to the archive's latest timestamp), and low-skip favorites. Export a 1080×1350 **SpinLog Wrapped** summary PNG 100% locally via Android SAF without external servers or personal identifiers.

## Architecture
- `:core` — Pure Kotlin/JVM module containing streaming ZIP/JSON parsing, unambiguous SHA-256 deduplication, device family normalization, dashboard/deep-dive/timeline analytics, and Phase 4 listening insights (24h clock, 7×24 heatmap, rediscovery, low-skip favorites).
- `:app` — Android application (Jetpack Compose, Material 3 Expressive theme, 5-tab dashboard + Deep Dive detail view, Room DB with exported schemas, SAF document import & local Wrapped PNG export).
- `docs/workflows/` — Reviewed workflow templates `ci.yml` (unit tests + Debug Kotlin compile) and `release-apk.yml` (manual/tag-triggered Draft GitHub Release APK workflow with test gate, optional secret-backed signing, and SHA-256 checksums), ready for the repository owner to place under `.github/workflows/` (PAT in automation intentionally omits `workflow` scope).

## Roadmap
- [x] **Phase 1**: Project foundation, Room DB schema (with schema export), atomic streaming ZIP/JSON import, unambiguous SHA-256 deduplication, IP discard contract, core & Room unit tests.
- [x] **Phase 2**: Material 3 Expressive dashboard, yearly/monthly trends, device breakdown, period selector & Top 50 rankings (Artists/Tracks/Albums).
- [x] **Phase 3**: Artist/track deep dive, searchable history timeline, on-demand Spotify oEmbed artwork cache & Spotify deep links.
- [x] **Phase 4**: Listening Clock (24h), weekday×hour heatmap, rediscovery & low-skip favorites, local Wrapped share image export, CI & Draft GitHub Releases APK workflow templates (`docs/workflows/`, ready to activate under `.github/workflows/`).

## Build & Test
```bash
./gradlew test :app:compileDebugKotlin --no-daemon --stacktrace
```

## License
MIT License. SpinLog is an independent open-source project and is not affiliated with or endorsed by Spotify AB.
