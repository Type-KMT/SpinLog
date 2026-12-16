# Project Beyond stats.fm

## What the product must do better
Going from a surprising discovery to the actual listening record should be easier than interpreting a dashboard. The app cannot infer why a person played a track; it can show what the archive records and what it omits.

| Listening task | Published reference | SpinLog acceptance target |
|---|---|---|
| Find what dominated an exact period | [stats.fm Top](https://web.stats.fm/images/screen3.png) shows dense rows with rank, movement, label and count/time. [Plus](https://support-new.stats.fm/hc/en-us/articles/59061952363161-About-stats-fm-Plus) describes extended rankings and custom dates. | Any inclusive local dates, specific song/artist/album, time or count. Stable rank across query and pagination. Retains top 200 per list, not a claim of unlimited depth or feature parity. |
| Make sense of a change | [stats.fm Stats](https://web.stats.fm/images/screen4.png) leads with KPI, period and clock rather than definitions. [Encore](https://github.com/VitChillzPrime/spotify-streaming-history) offers history exploration and rediscovery. | Lead with what changed. Show days in scope and unequal windows next to the comparison. A small bar and a readable label share a scale; let the user open exact values separately. |
| Relive a recorded event | [stats.fm history](https://support-new.stats.fm/hc/en-us/articles/59061689038617-Streaming-history-and-recently-played) supports a listening history; [Last.fm Pro](https://www.last.fm/pro/benefits) includes reports and rediscovery. | The song and elapsed days come before definition; both timestamps can open the exact event and neighboring songs. Offline fictional onboarding uses the same path and never merges its records into a real import. |
| Keep collecting without manual import | [stats.fm sync](https://support-new.stats.fm/hc/en-us/articles/59061710903705-Sync-keeping-your-stats-up-to-date), [Tempo](https://github.com/avinaxhroy/Tempo), [ListenBrainz](https://listenbrainz.readthedocs.io/en/latest/users/spotify.html) and [YourSpotify](https://github.com/Yooooomi/your_spotify) deliberately cover collection, sharing or syncing models outside this scope. | Preserve no new permissions, services or traffic, and explain the manual-archive model honestly. Do not claim parity in coverage, community or current stats. |

The comparison uses public documentation and marketing images ([Android store listing](https://play.google.com/store/apps/details?hl=en_US&id=dev.netlob.spotistats)); screenshots can span releases, not results from a paid install or the current Android version of each service. [Individual App Store reviews](https://apps.apple.com/us/app/stats-fm-for-spotify-music-app/id1526912392?see-all=reviews) surface possible concerns about attribution, duplicates and graph readability; they are not prevalence estimates or confirmed current bugs.

## Two design proposals and selection
- **Editorial journal:** one clear discovery, named song, former/current dates, then source records. Stronger at helping people understand why to explore; a weak choice if every surface becomes a large story panel.
- **Power-user music map:** compact period/entity/metric controls, high-density ranking, predictable path to detail. Stronger for common repeat tasks; a weak choice if the first screen overloads a new user.
- Use the journal for the first discovery, day playback and milestone detail, and compact list/controls for navigation and routine searches. Exact timestamps, millisecond values and rules remain available on demand. Make changes to the browser-independent Android code, not to the archive/database contract.
- Never label an import window as continuous listening coverage. A missing event is not proof of no listening. Before/after are selected ranges, not automatically equal time. Keep per-category identity and sort keys; normalize presentation, not stored or counted data.

## Observation checklist
Record one screen/step for each task, and count errors and extra taps. Do not score condition-only lint or JVM compile as an on-device pass.
1. In five seconds from the demo comparison, can someone identify the fictional song and gap without reading the methodology? Does either date open the right highlighted playback, and does Back retain the comparison?
2. Can someone compare unequal and partially observed periods without mistaking totals for listening rate or no records for zero?
3. In a synthetic archive with more than 100 distinct same-name/other-ID entries, can someone inspect rank 51, keep its actual rank while searching, then return to the same scope?
4. Can someone find a favorite's detail then its peak month, earliest/latest recorded plays, and a recent play without evaluating an unrelated graph?
5. Can a screen reader traverse the significant labels? At width 320dp and scale 1.6 do meaning, focus, disclosure and horizontal/vertical adaptation remain intact in both themes?
6. Can first run reach an empty state, demo, and import while offline? No fictional records may become archive totals, saved names, or shares. Keep the optional artwork privacy and clear/reset/recovery boundaries as before.
7. Use identical archives for both builds' scroll/transition timing. Decode, Room, navigation and frame performance are separate from JVM modeling.
