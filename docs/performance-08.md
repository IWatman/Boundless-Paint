# Painting performance checks

Baseline is v0.7.0 (8d79390). Android scenarios use the isolated Android 14 emulator.

## 1. add opt-in paint diagnostics

Long-press the version in studio Settings to toggle the overlay. It samples draw callbacks, CPU frame submission, pen move and brush calls, the last input queue depth (points or wet batches), visible tile count, upload bytes per half-second window and JVM heap. GPU completion and physical stylus latency are outside these counters. Verified 952 JVM tests and 24 Android GL and editor tests using host graphics after the software emulator disconnected.

## 2. stress sparse canvases and benchmark live blur

The 8192² sparse tests exercise a stroke crossing seams, alternate input grouping and a 512 px brush with two undo/redo cycles. A 2048² eight-layer fixture edits 40 × 40 pixels on one tile. After warm-up, full blur rebuilds took 147.18, 88.29 and 85.17 ms using two threads. Run ./gradlew :core:test --tests '*LargeCanvas*' --rerun and inspect core/build/large-canvas.txt. Timings are diagnostic only. All 955 JVM checks and both debug builds passed.

## 3. limit live filter work to changed tiles and neighbours

Pixel patches and undo/redo now supply their tile keys. Eight local effects rebuild affected tiles plus the read halo. Global effects, hidden paper, incomplete caches and structure changes use the full pass. Removed the duplicate refresh on layer insertion. Verified JVM suites and debug APKs, 17 editor scenarios and isolated stress and pixel comparisons across edges, junctions and stacked effects. The 2048² diagnostic measured 64.67, 35.91 and 35.97 ms on the targeted repeat, down from a baseline median of 88.29 ms. This is a desktop JVM microbenchmark.

## 4. defer dependent watercolor and menu work

The next wet pen-up can retain its preview while the preceding stroke dries. Publication remains ordered. Menu save, share and export can suspend until publication. A third pen-down that needs the preview slot, immediate undo and lifecycle save can still synchronize. Verified 959 JVM tests, debug builds and 18 Android editor cases including three consecutive wet strokes followed by a document switch and reload.

## 5. coalesce autosave timers and wait for pending writes

Autosave now advances one deadline during bursts, waits for a preceding writer before collecting tile differences and checks busy tools every 200 ms after the quiet period. Explicit saves keep their ordered snapshot semantics. Verified 965 JVM tests including six deterministic scheduler cases, debug builds and 18 Android editor scenarios.

## 6. upload only occupied and previously occupied preview rows

Ordinary brush preview textures are initialized in full. Subsequent transfers cover the union of the previous and current nonzero rows after frame coalescing. A repeated four-row stripe uploaded 8 KiB instead of 512 KiB, verified by the GL test including movement and clearing. This saves transfer bytes, while the initial CPU snapshot still covers a full tile. Verified 967 JVM tests, debug builds and 26 GL and editor scenarios.

## 7. skip empty brush fragments and preview Sheer in the GPU compositor

Ordinary previews skip the brush work outside occupied rows. Watercolor skips grain fetches for empty pigment and rejects trail fragments before square roots. Sheer uses canvas coordinates in the same live preview pass as Stamp. Final filters and wet simulation stay on the CPU. Verified JVM suites, APKs and 27 Android scenarios, including CPU/GPU comparisons across both tile axes, cancellation and three strengths. No GPU speedup is inferred from parity checks.

## 8. compress older raster history entries off the UI thread

History keeps the latest undo entry raw when scheduling and packs older binary16 snapshots with LZ4 on one worker. Only smaller results still in undo or redo are installed. Precise float tiles remain unmodified. Verified 972 JVM tests, debug builds and 18 Android editor scenarios including queued saves and repeated undo/redo.

## 9. extract selection presentation and fix stale layer thumbnails

SelectionPresenter computes contours off the UI thread from batches of eight tiles and their neighbours. A changed mask supersedes older work. LayerThumbnailCache checks tile identity and version and holds weak references to grids, tiles and images. Verified 976 JVM tests including same-version replacements, undo, a nine-tile outline and cancellation, both debug builds and 27 GL and editor scenarios.

## 10. verify live blur through repeated undo and redo and record final measurements

The new Android test paints three strokes across x=255/256 on an 800 × 96 canvas under a visible live blur. After each stroke and two rounds of undo and redo, it checks pixel equality against full recomposition and reuse of the distant tile. It runs with the actual StudioViewModel in an isolated project.

- Re-ran 976 JVM tests with no failures or skips. Debug, test and release builds passed and apksigner verified the release APK. Debug lint reported no issues. All 901 translatable resources have a Russian counterpart.
- Android 14 emulator with host graphics, 55 passed, no failures. One 4K export test was skipped because the encoder does not support that resolution.
- The standalone desktop JVM 2048² blur case from step 2 took 64.63, 36.92 and 30.32 ms. Median time fell from 88.29 to 36.92 ms for this small local edit. The baseline uses the full refresh implementation from v0.7.0.
- The isolated StrokeBench means in ms per batch are listed below. The faster of two runs after warm-up is sensitive to scheduling. CPU results are mixed, particularly the 20 px four-thread case.

| Stroke | v0.7.0, 1 / 4 threads | Current, 1 / 4 threads |
| --- | ---: | ---: |
| 20 px round | 0.35 / 0.16 | 0.13 / 0.64 |
| 300 px soft | 1.51 / 0.83 | 1.17 / 0.81 |
| 500 px bitmap | 2.23 / 1.08 | 2.80 / 1.14 |
| 200 px smudge | 1.14 / 0.97 | 1.16 / 0.94 |
| 80 px watercolor | 2.32 / 1.24 | 2.16 / 1.13 |

Three isolated runs of PenBrushQaTest.twoLevelWashKeepsPixelsAndMeasuresInputWork on Android 14 gave these medians of the per-run p95 callback times in milliseconds. Baseline numbers come from [the previous release checks](architecture-checks.md). The final pixel fingerprints matched both between modes and across builds.

| Wash | v0.7.0 synchronous / two-level | Current synchronous / two-level |
| --- | ---: | ---: |
| 80 px | 13.36 / 0.60 | 12.35 / 0.67 |
| 300 px | 14.24 / 0.50 | 16.74 / 0.49 |
| 500 px | 13.71 / 0.55 | 13.72 / 0.49 |

Two-level rendering was already enabled in v0.7.0. Run-to-run ranges overlap. These measurements do not establish an overall watercolor speedup or measure tablet input-to-display latency. A physical stylus and a 4K-capable encoder remain untested in this cycle.
