# SpinLog

Privacy-first Android viewer for **Spotify Extended Streaming History** (`my_spotify_data.zip`), built with Kotlin, Jetpack Compose, Room, and Material 3 Expressive.

## Highlights
- **100% Local Processing**: Import standard (non-ZIP64) `my_spotify_data.zip` archives—or individual `Streaming_History_*.json` files—directly from your Android device without uploading personal data to any server. *(ZIP64 archives are not supported and are rejected safely without modifying existing data.)*
- **Privacy by Design**: `ip_addr` and user identifiers are discarded immediately during streaming parse and are never stored in the database or included in deduplication hashes.
- **Atomic Incremental Updates**: Re-importing a newer Spotify export ZIP merges new records and skips duplicates automatically via unambiguous SHA-256 record fingerprints inside a single Room transaction (failures or cancellation roll back cleanly without touching existing data).
- **Expressive Dashboard, Trends & Rankings**: Explore your listening hours, yearly & monthly trend charts, full device breakdown, and rankings up to 200 entries (Artists, Tracks, Albums) across All-Time, Last 30/90/365 Days (anchored to the latest timestamp in your archive), a specific year, or an exact local date range—with toggles for ≥ 30s plays, podcasts, and video tracks.
- **Deep Dive, Searchable Timeline & Opt-In oEmbed Cache**: Tap any artist, track, or album to inspect its history, trends, sub-rankings, device share, and Spotify deep links; search and filter your full playback timeline by keyword, device, or skip status. Optional Spotify oEmbed artwork fetching is strictly **opt-in** (default OFF) and respects an **offline-only mode** (default ON) with local disk/memory caching, safe image decoding, and strict HTTPS host allowlists.
- **Listening Insights & Local Wrapped PNG Export**: Inspect your 24-hour Listening Clock, 7×24 weekday×hour heatmap (aggregated by each playback record's timestamp bucket), full-archive rediscovery tracks (unplayed for ≥ 90 days across all play durations anchored to the archive's latest timestamp), and low-skip favorites (evaluating known skip flags without the minimum-duration filter so short skips are counted accurately). Export a 1080×1350 **SpinLog Wrapped** summary PNG locally via Android SAF without external app traffic or IP/account identifiers (note that the ranked PNG includes song/artist titles and listening statistics, and choosing a cloud-backed storage provider in SAF may sync the file; select a local device folder if strict on-device storage is desired).

## A listening journal

- **Trends:** Compare two exact date windows, adjacent months, or calendar years. Missing observations and observed rows that do not match the filters are not interchangeable. Open the listening journal for recorded listening days, returns to a track after a gap, and year chapters. The optional 15/30/60-minute groups are estimates based on adjacent record end times, not evidence of uninterrupted listening.
- **Detail:** Recent plays are grouped by local date. The detailed chart can switch between duration and play count without changing the ranking or Wrapped sort order.
- **Data → Display names:** Edit names, show originals/edited names/both, and search both spellings. Batch suggestions require a usable track ID and still need review; matching labels do not merge records. Edits are session-only. Export a [names-only JSON file](docs/alias-lab.md) if you want to keep them; it is not an encrypted archive or a complete history backup.
- **Wrapped:** Choose the original ranked summary or aggregates only. The latter leaves out song and artist names, peak time/day, and device; both modes still include date ranges and totals.
- **Backup development:** The [streaming archive codec](docs/BACKUP_FORMAT.md) is isolated and not connected to Android export or database restore. Spotify archive import remains separate and unchanged in behavior.

## Architecture
- `:core` — Pure Kotlin/JVM module containing streaming ZIP/JSON parsing, unambiguous SHA-256 deduplication, device family normalization, dashboard/deep-dive/timeline analytics, and Phase 4 listening insights (24h clock, 7×24 heatmap, rediscovery, low-skip favorites).
- `:app` — Android application (Jetpack Compose, Material 3 Expressive theme, 5-tab dashboard + Deep Dive detail view, Room DB with exported schemas, SAF document import & local Wrapped PNG export).
- `docs/workflows/` — Reviewed workflow templates `ci.yml` (read-only unit test + Debug Kotlin compile gate) and `release-apk.yml` (strictly manual `workflow_dispatch`-only Draft GitHub Release APK workflow with tag/SHA/conflict verification, `--verify-tag`, opt-in fail-closed signing disabled by default, and SHA-256 checksums). Automation PATs intentionally omit `workflow` scope; activating these templates under `.github/workflows/` must be performed by the repository owner via a separate approved PR without changing automation token permissions.

## Release Workflow Notes
- **Trust Boundary & Job Isolation**: `docs/workflows/release-apk.yml` is strictly manual (`workflow_dispatch` only) and must be dispatched from the protected `main` branch so only the trusted workflow definition executes. It isolates build (`build-unsigned-apk`, `contents: read`, no signing secrets), optional signing (`sign-apk`, `contents: read`, fresh runner with no repo checkout/Gradle/repo scripts inside protected GitHub Environment `release-signing`), and Draft Release publishing (`create-draft-release`, `contents: write`, fresh runner that verifies artifact SHA-256 checksums and re-verifies the live remote tag commit SHA including annotated tags before calling `gh release create --draft --verify-tag`).
- **Pre-activation Repository Protection Requirements**: Before activating `docs/workflows/release-apk.yml` under `.github/workflows/` (via a separate owner-approved PR without changing automation PAT permissions), configure:
  1. **Branch protection on `main`** (protecting the trusted workflow definition).
  2. **Tag protection / immutability rules on `v*` tags** (prohibiting tag overwrite or deletion). Live remote tag re-verification immediately before Draft Release creation reduces risk, but cannot completely eliminate a race window without repository-level tag immutability protection.
  3. **Protected GitHub Environment `release-signing`** with required manual reviewers and deployment branch policy restricted to `main`, scoping signing secrets strictly to that environment. If a protected signing approval path is not yet established, keep `enable_signing` disabled (`false`) and perform APK signing in a separate approved process.
- **Unsigned APK installation**: When `enable_signing` is `false` (default), `release-apk.yml` produces an **unsigned** release APK inside a Draft Release. Unsigned APKs **cannot be installed normally** on standard Android devices without signing.
- **Pre-release app version consistency check**: Before creating a release tag and dispatching `release-apk.yml`, verify that `versionCode` and `versionName` in `app/build.gradle.kts` match the intended release version and tag (for example, updating from a development `versionName` such as `0.1.0-phase1` in a dedicated release-prep commit before tagging).

## Roadmap
- [x] **Phase 1**: Project foundation, Room DB schema (with schema export), atomic streaming ZIP/JSON import, unambiguous SHA-256 deduplication, IP discard contract, core & Room unit tests.
- [x] **Phase 2**: Material 3 Expressive dashboard, yearly/monthly trends, device breakdown, period selector & Top 50 rankings (Artists/Tracks/Albums).
- [x] **Phase 3**: Artist/track deep dive, searchable history timeline, on-demand Spotify oEmbed artwork cache & Spotify deep links.
- [x] **Phase 4**: Listening Clock (24h), weekday×hour heatmap, rediscovery & low-skip favorites, local Wrapped share image export, CI & Draft GitHub Releases APK workflow templates (`docs/workflows/`, activated separately by the repository owner).

## Build & Test
```bash
./gradlew test :app:compileDebugKotlin --no-daemon --stacktrace
```

## License
MIT License. SpinLog is an independent open-source project and is not affiliated with or endorsed by Spotify AB.
