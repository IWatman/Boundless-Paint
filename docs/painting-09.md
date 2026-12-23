# Painting checks after v0.8.0

The ten changes start at commit `2b1e078`. Tests use a separate Android 14 emulator with host graphics. The physical tablet was not involved.

| Step | Change | Coverage |
| ---|---|--- |
| 1 | Show up to 256 recent input-to-GL submission times. | Percentiles and ring wrap. The optional `tools/pen_latency.py -s SERIAL` pairs submissions with recent SurfaceFlinger fences when diagnostics are enabled. Pairing is approximate. |
| 2 | Run wet diffusion and evaporation on a dedicated EGL worker for eligible 4–16 tile batches. | Verify the first three GPU steps against the CPU, including data transfer in the speed decision. Fall back on incompatibility, mismatch or slow execution. A separate forced GPU test checks actual dispatch and final pixels. |
| 3 | Compute eligible local live filters in the background. | Isolated tiles include neighbouring inputs for stacked filters. Discard outdated work. Global effects, large snapshots and operations that need immediate results keep synchronous processing. |
| 4 | Reduce preview resolution under sustained load on large buffered brushes. | Exercise full, half and full resolution on the same tile. Keep document pixels at full resolution. |
| 5 | Copy only occupied rows for ordinary previews. | Check dirty pooled buffers, moving and disappearing rows and precise tiles. |
| 6 | Show a transient pen forecast with a 12-screen-pixel cap and a 6 ms fallback. | Test invalid samples, direction changes and identical committed pixels with prediction enabled and disabled. |
| 7 | Add optional adaptive raster pen smoothing and a prediction switch. | Check saved preferences, motion at different speeds, stroke end and vector compatibility. |
| 8 | Update the brush editor and vary tilt in its sample stroke. | Exercise all 91 stock presets, erase and smudge, pressure and tilt. See the [editor audit](brush-audit.md) for limitations. |
| 9 | Restore the previous project before applying a delta. Mark the staged copy complete only after thumbnail work. | Inject thumbnail I/O and memory errors, simulate truncated manifests and interrupted directory swaps, and compare pixels and attachments. A second Android process recovered the prepared on-disk state and reopened it three times. |
| 10 | Exercise long drawing sessions and bounded history. | Repeat painting, undo, redo, save and reload on the JVM and in the Android studio. |

## Watercolor callback measurements

Median of three per-run p95 values in ms from `PenBrushQaTest.twoLevelWashKeepsPixelsAndMeasuresInputWork`. The two-level mode in this benchmark uses a CPU worker. It excludes the screen, Android input dispatch and the adaptive GPU path. Each size produced the same pixel fingerprint across both modes and the [v0.8.0 runs](performance-08.md).

| Wash | v0.8.0 two-level | Current two-level | Current synchronous | Pixel fingerprint |
| --- | ---: | ---: | ---: | ---: |
| 80 px | 0.670 | 0.715 | 27.083 | 2078534499 |
| 300 px | 0.486 | 0.532 | 16.941 | 512947701 |
| 500 px | 0.494 | 0.468 | 15.723 | -722961590 |

The two-level ranges overlap at each size. The synchronous 80 px case varied from 12.96 to 30.33 ms. These measurements do not establish an overall speedup over v0.8.0. Physical pen latency, display scanout and device-specific GPU speed need hardware measurement.

## Verification results

- All 1,007 JVM tests passed across graphics, adjustments, core and app. Android Lint reported no issues. All 908 translatable resources have Russian counterparts. Debug, instrumentation and release APKs built. The release signature verified with apksigner.
- Android ran 61 scenarios. 60 passed and the encoder capability check skipped the 4K export test. The forced GPU run completed 58 compute steps on GLES 3.1 with the same final pixel fingerprint as the CPU.
- The separate JVM soak painted 120 strokes across tile boundaries on a sparse 4096 × 4096 canvas, compressed 30 history entries and saved and reloaded four times. History stayed within its 8 MiB limit. The final retained entries still worked after reloading.
- The extended Android test took 88.7 s. On an attached canvas in an isolated studio it alternated wet wash and round marker strokes (8–10 px on a 64 × 64 document). It checked exact intermediate pixels through 640 undo and 640 redo operations and 40 save/load cycles across 320 strokes.
- Median batch time was 2,116 ms for the first five batches and 2,057 ms for the last five. The rolling GL window ended at p50 9 ms, p95 21 ms and maximum 23 ms across 256 samples. The first batch included a 130 ms maximum and p95 of 51 ms. Synthetic input was paced at about 8 ms per point. Latency ends at frame submission, before presentation.
- Java heap samples ranged from 14.1 to 45.5 MiB. The first and last five batch medians were 24.7 and 34.4 MiB. Native allocations rose from 23.0 to 23.2 MiB on the same measure. Sampling includes retained undo history and garbage awaiting collection. This run showed no accumulating slowdown but cannot rule out memory leaks or predict large-brush behaviour on a tablet.

## Reproducing the Android checks

Use a dedicated emulator with both debug APKs installed. Set `ANDROID_SERIAL` to that emulator. Each instrumentation invocation starts a new target process. The restart test checks that the process ID changed. The write phase leaves an isolated fixture in app storage for the read phase.

```sh
adb shell am instrument -w -e restartPhase write -e class app.painter.studio.ProjectRestartTest app.painter.test/androidx.test.runner.AndroidJUnitRunner
adb shell am force-stop app.painter
adb shell am instrument -w -e restartPhase read -e class app.painter.studio.ProjectRestartTest app.painter.test/androidx.test.runner.AndroidJUnitRunner
adb shell am instrument -w -e soakBatches 40 -e class app.painter.studio.StudioRegressionTest#mixedWetAndNormalStrokesSoakThroughHistoryAndSave app.painter.test/androidx.test.runner.AndroidJUnitRunner
adb logcat -d -s PainterSoak:I
```
