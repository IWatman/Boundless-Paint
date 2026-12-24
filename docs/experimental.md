# Experimental Android branch

Branch `krita-engine` starts at v0.9.0. The namespace stays `app.painter`. The app and test APKs use `app.painter.experimental` and `app.painter.experimental.test`. Keep projects in separate private storage. Import copies of .pnt archives for comparisons. Android backup is disabled for this build. Google sign-in needs its own registered application ID and certificate.

## GitHub updates

The in-app checker reads public prereleases in IWatman/Boundless-Paint. An example version is `0.10.0-alpha.1`, with tag `krita-0.10.0-alpha.1` and file `boundless-paint-experimental-0.10.0-alpha.1.apk`. Version components X, Y, Z accept 0–99 and the alpha counter accepts 0–999. Keep versions increasing. The tag workflow verifies the signed APK and publishes it as a prerelease. A branch push only builds CI artifacts. Unsigned or CI debug builds using a different signing key cannot upgrade in place to the signed builds.

The existing 0.9.0 stable checker examines only the first non-draft entry. It cannot parse a krita-prefixed tag, so it cannot offer this build. It may also miss a stable update while a Krita prerelease is first. Improve stable filtering on main before the first public experimental tag.

## Measurements

Run BrushCoverageTest on a dedicated device. Capture the latest 92 BrushBaseline JSON lines from the current instrumentation run using adb logcat in raw mode. Use `python tools/brush_baseline.py run.jsonl --baseline earlier.jsonl` to compare output. The elapsed time includes engine begin, add and end for a 51-point stroke. It excludes pixel verification and frame presentation. Heap readings are samples of the process, including any previous allocations. Use the same device, build configuration and input sizes for comparisons.

## Native dependency boundary

The reference is [Krita v5.2.9](https://invent.kde.org/graphics/krita/-/tree/ac6cae86d02ce033e81f20f70fdda10aa4fd8dfb). The CMake target chain goes from kritadefaultpaintops_static through kritalibpaintop to kritaui, kritalibbrush and kritawidgetutils. The brush library needs kritaimage, Qt5 SVG, lager and kritamultiarch. kritapigment also links KF5 I18n and ConfigCore, Qt Core, Gui and Xml. A standalone arm64 Android API 29 Clang probe on kis_brushop.cpp stops at the generated kritapaintop_export.h. The isolated circle mask generator needs QDomDocument. Simply compiling those files into the Compose app cannot replace the upstream Qt/KF build.

This branch takes the lightweight route. Android NDK r28c and CMake 3.22.1 compile Krita's LGPL KoIntegerMaths.h in a small JNI library. Only a terminal blank line was removed. Its multiplication is checked against all 65,536 pairs of byte values. This is a subset of Krita's pixel math, not the upstream painting application. See the notice and license packaged in assets/licenses. No upstream brushes, icons or presets are bundled.

On the Android 14 x86_64 emulator the initial two 92-case runs had matching fingerprints, with median engine times of 52.244 and 51.090 ms per complete test stroke. The second run sampled up to 118.0 MiB of Java and 4.9 MiB of native allocations.
