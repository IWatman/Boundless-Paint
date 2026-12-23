# Experimental Android branch

Branch `krita-engine` starts at v0.9.0. The namespace stays `app.painter`. The app and test APKs use `app.painter.experimental` and `app.painter.experimental.test`. Keep projects in separate private storage. Import copies of .pnt archives for comparisons. Android backup is disabled for this build. Google sign-in needs its own registered application ID and certificate.

## GitHub updates

The in-app checker reads public prereleases in IWatman/Boundless-Paint. An example version is `0.10.0-alpha.1`, with tag `krita-0.10.0-alpha.1` and file `boundless-paint-experimental-0.10.0-alpha.1.apk`. Version components X, Y, Z accept 0–99 and the alpha counter accepts 0–999. Keep versions increasing. The tag workflow verifies the signed APK and publishes it as a prerelease. A branch push only builds CI artifacts. Unsigned or CI debug builds using a different signing key cannot upgrade in place to the signed builds.

The existing 0.9.0 stable checker examines only the first non-draft entry. It cannot parse a krita-prefixed tag, so it cannot offer this build. It may also miss a stable update while a Krita prerelease is first. Improve stable filtering on main before the first public experimental tag.

## Measurements

Run BrushCoverageTest on a dedicated device. Capture the latest 92 BrushBaseline JSON lines from the current instrumentation run using adb logcat in raw mode. Use `python tools/brush_baseline.py run.jsonl --baseline earlier.jsonl` to compare output. The elapsed time includes engine begin, add and end for a 51-point stroke. It excludes pixel verification and frame presentation. Heap readings are samples of the process, including any previous allocations. Use the same device, build configuration and input sizes for comparisons.
