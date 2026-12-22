# Editor architecture checks

Starting point is `66762af` (0.6.8). Use `git log --oneline 66762af..HEAD -- docs/architecture-checks.md` to find each checkpoint.

## 1. Pixel and timing baseline

Run `./gradlew :core:test --tests '*StrokeBench' --rerun` for the desktop JVM benchmark.
The benchmark reports the faster of two measured runs after warm-up, in milliseconds per batch.
Each run includes 32 motion batches and one end-of-stroke call. Values below are means on the
16-logical-processor Windows development machine with JDK 21. They are diagnostic, sensitive to
machine load, and do not measure display latency.

| Stroke | 1 thread | 4 threads |
| --- | ---: | ---: |
| 20 px round | 0.28 | 0.14 |
| 300 px soft | 1.37 | 0.82 |
| 500 px bitmap | 2.16 | 1.03 |
| 200 px smudge | 1.13 | 0.99 |
| 80 px watercolor | 2.22 | 1.19 |

The pre-refactor Android 16 emulator run of `PenBrushQaTest.twoLevelWashKeepsPixelsAndMeasuresInputWork`
measured 95th percentile input work of 0.65, 0.71 and 0.41 ms for the 80, 300 and 500 px asynchronous
wash respectively. Device performance and physical pen latency require separate measurements.

Three PNGs under `core/src/test/resources/goldens/editor` cover translucent paint, watercolor and blur across the x=256 tile boundary. `EditorGoldenTest` compares every ARGB pixel. Regenerate only for an intentional rendering change by setting `PAINTER_WRITE_GOLDENS` to the absolute output directory and running `./gradlew :core:test --tests '*EditorGoldenTest' --rerun`, then unset it and review the images. Verified 810 core and 122 app JVM tests with generation disabled.

## 2. extract layer, adjustment and guide controllers

The view model coordinates the editor. Layer and mask commands, opacity drags, adjustment sessions and guide overlays now have dedicated owners. The UI action signatures and document format are unchanged. Verified JVM suites, debug APKs and all 15 StudioRegressionTest scenarios on Android 14.

## 3. make paint ordering explicit at dependent edits

Document metadata reads are now side-effect free. Project transitions suspend until publication. Synchronous commands that require immediate pixel consistency, including undo and explicit save, still establish a paint barrier and can wait for unfinished work. Verified JVM suites, debug builds and 16 Android studio tests including metadata reads during drying, adjacent strokes, immediate undo and save.

## 4. isolate viewport updates from editor state

Canvas movement updates an independent viewport flow consumed by the toolbar and overlays. Pan and zoom no longer copy StudioUiState. Reviewed the consumers, ran the JVM checks, built both debug APKs and passed all 16 studio scenarios on Android 14.

## 5. budget and trim reusable paint buffers

Regular and wet upload buffers share 1/32 of the VM heap clamped to 2–16 MiB per canvas, previously up to 42.35 MiB together. Stopping the activity or detaching the canvas releases free staging and working tiles. Live allocations and undo history are independent. Verified 938 JVM tests including six pool checks, debug builds and 21 Android editor and GL tests.

## 6. coalesce pending tile and mask uploads

Consecutive pixel batches retain the latest tile per layer and coordinate and recycle displaced buffers. Scene changes and non-pixel commands remain ordered. A repeated tile inside the first batch initially failed a new test and is now covered. Verified 943 JVM tests, debug builds and 21 Android editor and GL tests.

## 7. use hardware pigment interpolation and preview Stamp on the GPU

Wet previews use a single hardware-filtered pigment lookup with separate packed grain. The Stamp dialog previews threshold and strength for eligible raster layers without an active selection. Applying the filter and computing saved pigment stay on the CPU. Verified JVM suites and 23 Android tests, including CPU comparisons, cancellation, untouched document pixels, both sides of a wet tile seam and six interpolation points. The seam fixture now uses the production linear sampler at the original tolerance.

## 8. separate graphics primitives and color adjustments

The JVM modules graphics and adjustments have independent tests and no Android dependency. Core retains document-specific masked edits and cross-module parity vectors. Compared the 19 relocated source and test files with the previous commit. Package names and file contents match. Verified 23 graphics, 5 adjustment, 787 core, 133 app JVM tests and 23 Android scenarios.

## 9. verify all modules and lint before publishing

CI and release builds verify translations, all four JVM suites, lint and debug APKs before signing. Run CI manually for Android 14 GL and editor checks. Tested both YAML files and Bash syntax, valid and missing/invalid report summaries, 901 translated resources, Gradle checks and the equivalent 23 tests on a local emulator. Hosted Actions execution is pending a push.

## 10. cover navigation and saving across editor state changes

The new device test sends stylus hover and finger events, checks pan and fit without replacing StudioUiState, adds a layer, switches documents and reloads the original project. A memory-failure path now clears the failed stroke before resuming waiters. Memory exhaustion was reviewed without forcing a device allocation failure.

- Re-ran all 948 JVM tests. All passed, including three exact image comparisons. Debug and release builds passed, APK signature verified, debug lint reported no issues.
- Android 14 emulator, full instrumentation suite. 51 passed, 1 skipped because the encoder lacks 4K. No failures. No physical pen or tablet measurements in this run.
- Repeating the standalone JVM benchmark from step 1 gave mean batch times of 0.35 / 0.16, 1.51 / 0.83, 2.23 / 1.08, 1.14 / 0.97 and 2.32 / 1.24 ms in the same row order (one / four threads). These results do not establish a CPU speedup.

Three isolated runs of `PenBrushQaTest.twoLevelWashKeepsPixelsAndMeasuresInputWork` on Android 14 gave the following median of the per-run p95 input callback times. The final pixel fingerprints matched in each pair.

| Wash | Synchronous (ms) | Two-level (ms) |
| --- | ---: | ---: |
| 80 px | 13.36 | 0.60 |
| 300 px | 14.24 | 0.50 |
| 500 px | 13.71 | 0.55 |

Both modes ran in this same build. Two-level rendering already existed in 0.6.8. The callback timings exclude display latency and cannot be used to compare against the Android 16 results in step 1.
