# Krita Android build notes

## GitHub builds

The KDE registry returned HTTP 403 while Docker requested an anonymous token for the pinned SDK image on both ARM64 attempts of run 52114785660. The workflow now fetches that image separately with bounded retries. The first public alpha uses the previously verified local Docker volumes, with release-mode Android packages signed using the project release key. The preview package is `app.painter.krita.preview`. The update icon on the top toolbar checks GitHub when a saved document is open. Debug packages use separate IDs and keys.

The workflow `.github/workflows/krita-android.yml` builds both Android architectures from the pinned source. The branch build uses a debug ID and the tag builds use `app.painter.krita.preview` for `bp-krita-vX.Y.Z-alpha.N` or `app.painter.krita` for `bp-krita-vX.Y.Z`. Use the same signing certificate for subsequent releases of each channel. Configure Google OAuth for each Android package and certificate before using Drive.

The build produces artifacts for review. Publication requires a matching GitHub release with the two assets named `boundless-paint-krita-VERSION-ABI.apk`. Upload the corresponding modified source and license information with the release. Test a signed upgrade and a Drive round trip with the intended package first.

The [first successful GitHub build](https://github.com/IWatman/Boundless-Paint/actions/runs/52020604293) used commit `fdba237`, version `0.11.0-alpha.1`, code `1100001` and package `app.painter.krita.preview.debug`. Both downloads passed ZIP integrity and signature checks. Each runner generated a different debug certificate. The x86_64 APK opened a 4096 × 4096 document, added a fourth layer, drew a stroke, undid and redid it, then saved and reopened the copy. The canvas pixels matched. The ARM64 APK still needs a tablet launch.

## Canvas timing

On the Android 14 x86_64 emulator, run `python tools/krita/measure-canvas.py --serial emulator-5582 --label test --stroke 1120 890 1480 1020` with a disposable document and an editable layer. This draws three 1.2 s strokes and reads SurfaceFlinger presentation timestamps. It measures frame intervals, including the final redraw, rather than physical pen latency.

On 27 December 2026 the 2480 × 3508 test document used Basic-5 Size Opacity on a 50% layer. The compact panel now requests the same 80-pixel thumbnail size as the background cache. Before the change three documents were open. After the change a single restored copy was open. Memory and maximum intervals are sensitive to these conditions.

| Brush | Panel | Cache | Intervals | Median ms | P95 ms | Max ms |
|---|---|---|---:|---:|---:|---:|
| 625 px | Open | Before | 203 | 16.60 | 18.50 | 215.97 |
| 625 px | Closed | Before | 213 | 16.63 | 18.04 | 66.41 |
| 625 px | Open | After | 212 | 16.73 | 18.45 | 67.38 |
| 625 px | Closed | After | 211 | 16.60 | 18.53 | 67.01 |
| 164 px | Open | After | 212 | 16.64 | 18.80 | 63.83 |
| 164 px | Closed | After | 212 | 16.60 | 18.94 | 65.87 |

On a 4096 × 4096 canvas with the panel open, the ordinary brush at 610 px produced a median of 16.59 ms and a P95 of 18.55 ms. The wet brush at 595 px produced 29.78 ms and 35.92 ms. The textured brush at 573 px produced 34.15 ms and 67.43 ms. These are short emulator runs with different presets and brush sizes.

Physical stylus buttons, pressure, tilt, palm rejection and the full brush matrix require further device testing.

The Android layer panel has its own properties dialog. Tap the ellipsis or hold a thumbnail to open layer commands. On the x86_64 emulator the eye toggled another layer without changing the active layer. Moving, duplicating, deleting and undoing deletion worked. A group with a transparency mask and two layers at 50% opacity survived a save and reopen with identical canvas pixels. A touch sequence with a short pause before moving placed a layer inside a group. The updated gesture handling opened the correct properties for both active and inactive layers on a stationary long press.

The local upgrade test used two release builds of the separate `app.painter.krita.qa` package, signed with the same test key. ADB upgraded `0.11.0-alpha.1` to `0.11.0-alpha.2` in place. The recent document, selected pencil, disabled Drive auto-sync preference and canvas pixels were preserved. A subsequent 80-stroke run on a new layer completed without AndroidRuntime errors. This verifies Android package replacement. The in-app download and installation require a published update for a supported channel.

For incremental UI builds with the existing Docker volumes, run `./tools/krita/build-local.ps1 -Abi x86_64` or `./tools/krita/build-local.ps1 -Abi arm64-v8a`. This script assumes the volumes were configured with the plugin patch already applied.

Run `./tools/krita/check-source.ps1` from the project root to verify the local source against both patches. Run `python tools/krita/check-document.py saved.kra --reference before.kra` to check archive integrity, ordered layer properties, keyframe times and offsets and the merged image after a round trip. If PNG bytes differ, the tool uses Pillow to compare decoded pixels. A tolerance of one RGB step is available with `--pixel-tolerance 1`. Omit the reference to inspect a single document.

Baseline on Android 14 x86_64, 2560 × 1600, 26 December 2026. APK size 174,280,661 bytes, foreground process PSS 331,277 KiB with two documents open. The 12 frames reported by gfxinfo are insufficient for brush latency measurements. The three-layer fixture is stored locally in `.tools/qa/krita/codex-layers-20261226.kra`. Upstream group and vector fixtures include `GamutMaskTemplate.kra` and `web_design.kra`.

The reference source is Krita v5.2.9, commit `ac6cae86d02ce033e81f20f70fdda10aa4fd8dfb`. The complete checkout is currently in `.tools/krita-full`, outside the tracked project tree. `prepare-source.ps1` clones this version and applies `disable-plugins.patch` and `tablet-toolbar.patch` to a new directory. The first patch also changes the Boost component lookup for the newer header-only Boost package used in this build. The patches have not yet been validated against all document types.

The ARM64 build was configured and compiled in Docker volume `painter-krita-build` using the KDE image `invent-registry.kde.org/sysadmin/ci-images/krita-android-sdk36-2204`, digest `sha256:f61760b1edbb88e23ecd9b2559736f72f0e37c565ad2eafb47a62f684ea301a2`. It uses Qt 5, Android NDK r27d and Eigen 3.4.0 installed separately under `/build/eigen-3.4-install`. Android platform 34 is required by this Krita version.

The source checkout was copied into `/build/krita` in the Docker volume. The install prefix is `/build/_install`, and CMake uses `/build/krita-deps-management/tools/android-toolchain-krita.cmake` with `KDECI_ANDROID_ABI=arm64-v8a`. The local image `painter-krita-packager:local` contains the platform 34 SDK and Gradle cache. APK packaging needed LF line endings for `packaging/android/apk/gradlew` and `-Dorg.gradle.jvmargs=-Xmx6g --max-workers=1`.

An initial debug APK was produced with package ID `org.krita.debug`. Correcting the Gradle NDK version to `27.3.13750724` let Android's packaging tools strip most debug symbols and reduced this APK from 522,298,569 to 167,864,941 bytes. The packaging tools reported that some libraries could not be stripped. Signature verification passed.

On Android 14 x86_64 the current debug build launched and opened a canvas. Animation and comics templates and the alpha-inheritance control were hidden. A test stroke was saved to a valid `.kra` archive and remained visible when the file was reopened. The layer model still retains the alpha-inheritance property when reading existing documents. Preservation of that property on an open-and-save round trip has not yet been verified.

The Android-only workspace is an early interface prototype with its own window-layout settings. It keeps Krita's menu and exposes a compact toolbar, brush size and opacity controls, a right-side Create/Edit tool panel, a color-managed Krita color selector, and an overlaid thumbnail layer panel. On Android 14 x86_64, tests covered drawing, the line tool, brush size and opacity changes, foreground and background colors, creating/selecting layers, hiding and restoring layers, rectangular selection, switching between documents, panel closure, and restoration of the compact layout after restart. A three-layer `.kra` with a hidden layer was saved and reopened with its visible colored stroke and visibility states intact. These controls use Krita's actual tools and resources. Advanced layer operations still open Krita's full layer docker, the Create/Edit panel contains only an initial subset of tools, and the requested tablet interface is not complete.

Local debug builds use `org.krita.debug`. The Drive authorization prompt and cancellation were tested on the emulator. Live uploads, restore, in-app upgrades and real stylus behavior need device and account testing.

The experimental app workflows use their own package and release names. The dedicated Krita workflow uses the separate package IDs and tags described above.

Debug APKs and test captures are stored under `.tools/qa/krita/`. The Docker build volumes can be reused.

The current ARM64 debug APK was rebuilt and its signature verified; it has not been run on a physical tablet. The source patches were applied in sequence to a temporary index based on the pinned upstream commit, and the resulting tracked files were checked against the working source. Patch files use LF line endings, and source preparation disables automatic CRLF conversion so they also apply on Windows.
