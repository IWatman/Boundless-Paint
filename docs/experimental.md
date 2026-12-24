# Experimental Android branch

Branch `krita-engine` starts at v0.9.0. The namespace stays `app.painter`. The app and test APKs use `app.painter.experimental` and `app.painter.experimental.test`. Keep projects in separate private storage. Keep original projects and backups when testing. The project codec is unchanged. Android backup is disabled for this build. Google sign-in needs its own registered application ID and certificate.

## GitHub updates

The in-app checker reads public prereleases in IWatman/Boundless-Paint. An example version is `0.10.0-alpha.1`, with tag `krita-0.10.0-alpha.1` and file `boundless-paint-experimental-0.10.0-alpha.1.apk`. Version components X, Y, Z accept 0–99 and the alpha counter accepts 0–999. Keep versions increasing. The tag workflow verifies the signed APK and publishes it as a prerelease. A branch push only builds CI artifacts. Unsigned or CI debug builds using a different signing key cannot upgrade in place to the signed builds.

The existing 0.9.0 stable checker examines only the first non-draft entry. It cannot parse a krita-prefixed tag, so it cannot offer this build. It may also miss a stable update while a Krita prerelease is first. Improve stable filtering on main before the first public experimental tag.

## Measurements

Run BrushCoverageTest on a dedicated device. Capture the latest 92 BrushBaseline JSON lines from the current instrumentation run using adb logcat in raw mode. Use `python tools/brush_baseline.py run.jsonl --baseline earlier.jsonl` to compare output. The elapsed time includes engine begin, add and end for a 51-point stroke. It excludes pixel verification and frame presentation. Heap readings are samples of the process, including any previous allocations. Use the same device, build configuration and input sizes for comparisons.

## Native dependency boundary

The reference is [Krita v5.2.9](https://invent.kde.org/graphics/krita/-/tree/ac6cae86d02ce033e81f20f70fdda10aa4fd8dfb). The CMake target chain goes from kritadefaultpaintops_static through kritalibpaintop to kritaui, kritalibbrush and kritawidgetutils. The brush library needs kritaimage, Qt5 SVG, lager and kritamultiarch. kritapigment also links KF5 I18n and ConfigCore, Qt Core, Gui and Xml. A standalone arm64 Android API 29 Clang probe on kis_brushop.cpp stops at the generated kritapaintop_export.h. The isolated circle mask generator needs QDomDocument. Simply compiling those files into the Compose app cannot replace the upstream Qt/KF build.

This branch takes the lightweight route. Android NDK r28c and CMake 3.22.1 compile Krita's LGPL KoIntegerMaths.h in a small JNI library. Only a terminal blank line was removed. Its multiplication is checked against all 65,536 pairs of byte values. This is a subset of Krita's pixel math, not the upstream painting application. See the notice and license packaged in assets/licenses. No upstream brushes, icons or presets are bundled.

On the Android 14 x86_64 emulator the initial two 92-case runs had matching fingerprints, with median engine times of 52.244 and 51.090 ms per complete test stroke. The second run sampled up to 118.0 MiB of Java and 4.9 MiB of native allocations.

## Implementation boundaries

* The Kotlin stroke engine owns document state. Eligible large, antialiased raster masks use a C++ loop over precise tiles, including rotated bitmap tips and glaze. Matching operations use the existing floating-point order. The JNI boundary returns control to Kotlin for unsupported shapes and modes. The separate grain and pickup experiments measure individual operations and do not replace the full mixing or texture engines.
* The renderer can process a private raster buffer on a worker and show up to 12 recent trail segments. The overlay never enters history or a saved image. Pen-up, cancellation and renderer restoration synchronize outstanding work. Direct edits, masks, vectors, selections and guide transforms keep the conservative path. This can still cause latency at the end of a large stroke.
* Pen key and motion events share edge tracking. Tests inject pressure, tilt, repeated presses and duplicate reports. A real device may route its barrel buttons through vendor software. Check the actual tablet and pen before recommending this build.
* Brush resources use weighted caches (64 MiB presets and 32 MiB previews). Preloading uses the selected preset and the cache keys exclude size and opacity. Oversized resources may need decoding again. The gallery reuses up to 8 MiB of thumbnails and compressed data. Active images and work buffers are additional memory.
* Older half-float undo entries can use anonymous read-only file mappings for LZ4 data of at least 512 KiB. Memory-backed snapshots remain available if the cache cannot be used. Mapped bytes still count toward the history budget.
* The existing PSD import action also accepts a Krita archive with `mimetype` and `mergedimage.png`. It creates a new single-layer project with transparency. The source file stays unchanged. Archives without a merged image are rejected, including older files storing only previews. Limits include 256 MiB compressed archive, 4096 entries, 64 MiB PNG and a 128 MiB estimated decoding and tile footprint. The original .kpp importer interprets a subset of settings and may use a preview as a tip. There is no native Krita layer or preset round-trip.

## Stress checks

The sparse JVM fixture creates an 8192 × 8192 document with 50 layers and paints one tile per layer. Twenty undo and redo cycles cover 1000 operations in each direction. Every restoration and the final reopened project are checked against the original tile contents. The payload estimate excludes JVM overhead. This fixture does not benchmark 50 fully painted layers.

The Android 14 emulator completed 1914 batches in 60 minutes with the stage 9 renderer, before the final native mask extension. Each batch alternated eight small wet-wash and round-marker strokes on a 64 × 64 canvas, reversed and replayed all eight strokes twice, saved and reopened the project. All 15,312 strokes, 30,624 undos and 30,624 redos passed pixel checks. The final rolling window of 256 GL samples reported 9 ms median and 16 ms p95. This measures synthetic event timestamps to the GL renderer and excludes display scanout and physical stylus delay.

To repeat on an isolated emulator with the debug and test packages installed, use the following command with the emulator serial substituted for SERIAL.

```sh
adb -s SERIAL shell am instrument -w -r -e soakBatches 64 -e soakMinutes 60 -e class app.painter.studio.StudioRegressionTest#mixedWetAndNormalStrokesSoakThroughHistoryAndSave app.painter.experimental.test/androidx.test.runner.AndroidJUnitRunner
```

## Final emulator comparison

Two initial and two final passes on Android 14 x86_64 used the same deterministic 51-point input on a 256 × 256 test surface. The final passes ran once in the full suite and once in isolation. All 92 output fingerprints matched across the four runs.

| Engine milliseconds per entire stroke | Initial A | Initial B | Final suite | Final isolated |
|---|---:|---:|---:|---:|
| Median across cases | 52.244 | 51.090 | 38.299 | 36.918 |
| 95th percentile across cases | 268.381 | 284.515 | 182.701 | 202.434 |
| Wet wash | 350.3 | 345.4 | 182.7 | 258.1 |
| Soft airbrush in blend mode | 308.0 | 317.6 | 308.7 | 308.5 |

The highlighter averaged 50.1 ms in the final pair versus 48.0 ms initially. Two passes are insufficient to establish a regression or a gain per brush. The measurements include neither the screen refresh nor physical pen input. Test the large brush and stylus buttons on an arm64 tablet before release.

Eight warmed four-tile microbenchmarks covered bitmap transforms and glazed masks at 244.5 px. Median native kernel time was 5.9–11.7 times shorter than Kotlin for those specific operations. Bitwise comparisons covered every channel. The large-preset test confirmed native calls and exact final pixels for a 120 px round marker, 300 px spray and 400 px ink wash. The 300 px round watercolor preset uses dilution and stayed on the layer-aware Kotlin path.

The local suite passed 1036 JVM tests and 80 Android tests. The emulator lacked a 4K encoder, so one export test was skipped. Debug lint reported zero issues. The signed release APK contains arm64-v8a and x86_64 libraries. The live Drive sign-in and upgrading via a published experimental release remain untested.
