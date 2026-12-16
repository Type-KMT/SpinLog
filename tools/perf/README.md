# Synthetic timeline / report reuse comparison

This is a standalone JVM scenario, not an Android scroll test. It uses the real production analytics functions and projection, with fictional records sorted newest first like the DAO. There is no Room, disk I/O or Compose in the scenario. Source files are not packaged in the app.

Compile `ScopeReuseBenchmark.kt`, `core/src/main/kotlin/**/{model,analytics}/*.kt` and `app/src/main/kotlin/io/github/typekmt/spinlog/ui/ArchiveProjection.kt` in one Kotlin/JVM compilation (`-jvm-target 17`; Kotlin 2.1.21 plus existing Gson). Run `ScopeReuseBenchmarkKt <row count> <old|reuse|equal>` in a fresh JVM for each pair, with the Kotlin stdlib and Gson on the runtime classpath.
`old` recomputes the same dashboard/insights and uses the full-sort timeline API each time; `reuse` runs the app projection, including its initial cold computation. `equal` compares every dashboard, insights report and returned timeline page for the same queries. Each measurement executes three query/page changes, after two small warm-up rounds, with three repetitions. Linux peak process RSS includes JVM, data and warm-up; it is not per-query allocation or Android app memory. Separate processes are not estimates of device latency.

For follow-up device validation, compare the same synthetic import and device under matching install/build variants (do not overwrite the user's current install with a different signature). Record scrolling Home, Ranking and detail plus the timeline's Japanese input, and compare Android frame deadlines on equivalent gestures. Debug-to-release effects must be measured separately. The fixture should not be committed, and no real archive is needed.

## Measured 2026-12-16

Dot Linux cloud, kernel 6.18.64, OpenJDK 21.0.13.1, capped at 2 JVM processors, heap 128 MiB to 3 GiB. Counts are synthetic. Medians cover the three query/page changes combined; all resulting times and counts are model outputs, not measured frame times.

| Synthetic records | Legacy path, median | Projection path, median | Legacy peak RSS | Projection peak RSS |
|---:|---:|---:|---:|---:|
| 100,000 | 610 ms | 429 ms | 439,112 KiB | 383,444 KiB |
| 500,000 | 3,229 ms | 1,072 ms | 865,212 KiB | 658,848 KiB |
| 1,000,000 | 6,193 ms | 2,274 ms | 1,620,136 KiB | 1,481,380 KiB |

The unchanged legacy path uses the full-sort API, whereas the candidate uses the actual `ArchiveProjection` and bounded sorted-input path. The first cold report is included in both. Equality is checked separately. It does not test import throughput, cache invalidation in Android lifecycles, or app scrolling.

Independent ordering/identity check: compile `IndependentTimeline.kt` with the same core model and analytics classes, then run `IndependentTimelineKt`. It compares optimized and reference paths across a fixed seed: both directions, tied and duplicate hashes, filter and query combinations, missing years, three time zones, DST and leap-day boundaries, and small/extreme limits.

## 第2巡：検索絞り込みとダッシュボード（2026-12-16）

中間PR #6 4177a2dと候補の `SearchDashboardBenchmark.kt` をJDK17/Kotlin2.1.21で別々にコンパイル。共有Linux・各別JVM（2 CPU、ヒープ128～2,500 MiB）、30,000行で4回ウォームアップ、各合成件数で5回の中央値。値は旧→候補、ms。RSSはJVMと合成履歴を含むプロセス全体のピーク。

| 合成履歴 | 初回集計 | 絞り込み7回 | 追加ページ＋並び替え | 拡大＋条件変更 | RSS KiB |
|---:|---:|---:|---:|---:|---:|
| 100,000 | 1,034.8→916.3 | 1,257.6→745.3 | 287.99→0.196 | 194.6→223.6 | 413,864→324,900 |
| 500,000 | 3,361.0→1,610.2 | 3,258.2→2,323.4 | 907.06→0.380 | 565.7→348.2 | 824,000→656,848 |
| 1,000,000 | 2,538.5→1,430.9 | 2,257.8→1,764.9 | 675.08→0.323 | 432.5→282.9 | 1,315,604→1,061,468 |

全反復でレポートと検索結果のSHA-256一致。別担当が旧版と集計1,860条件・検索100,440条件で完全な出力を比較し一致。100,000行で検索拡大と条件変更は速くならなかった。共有機の異なる件数間・絶対値は参考のみ。Roomの全件読込、スマホのメモリ、GC、FPSは測っていない。
