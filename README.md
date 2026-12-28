# Boundless Paint · Krita edition

[![Android build](https://github.com/IWatman/Boundless-Paint/actions/workflows/krita-android.yml/badge.svg?branch=krita-engine)](https://github.com/IWatman/Boundless-Paint/actions/workflows/krita-android.yml)
![Stage](https://img.shields.io/badge/stage-alpha-orange)
![Android](https://img.shields.io/badge/Android-API_24%2B-3DDC84?logo=android&logoColor=white)
![Engine](https://img.shields.io/badge/engine-C%2B%2B_%C2%B7_Qt-00599C)

**An Android painting app for tablets built from the full Krita 5.2.9 source.**

Krita's painting engines, brush presets, canvas and document model power a compact tablet workspace.
Google Drive backup and GitHub updates are integrated into the Android app.

[Download the published alpha](https://github.com/IWatman/Boundless-Paint/releases/tag/bp-krita-v0.11.0-alpha.1) ·
[Русский](docs/README.ru.md) ·
[Build instructions](tools/krita/README.md) ·
[Report an issue](https://github.com/IWatman/Boundless-Paint/issues)

> This edition is in alpha. Keep copies of important artwork. The published APK and the current development branch can contain different changes.

![Tablet workspace with brush test strokes, layer thumbnails and layer options](docs/images/tablet-workspace.png)

*Actual Android 14 emulator capture with brush tests and the tablet layer controls.*

## What is included

- Krita's C++ painting engines, presets and color management.
- Compact brush controls, color selection and Create/Edit tool panels.
- Layer thumbnails with large touch targets, visibility controls and long-press options.
- Layers, groups, masks, selections, transforms, undo and redo.
- KRA document saving and opening, plus Krita's image import and export.
- Google Drive project backup, restore and saved-drawing export.
- Signed APK updates downloaded from this repository's GitHub Releases.

The tablet edition disables the animation interface and selected desktop panels and tools.
[Product scope](docs/krita-product-scope-ru.md) lists the requested exclusions.
The document model retains data structures needed to preserve existing KRA files.

## Install

The published alpha is **0.11.0-alpha.1**.

| Device | APK |
|---|---|
| ARM64 Android tablet | [arm64-v8a](https://github.com/IWatman/Boundless-Paint/releases/download/bp-krita-v0.11.0-alpha.1/boundless-paint-krita-0.11.0-alpha.1-arm64-v8a.apk) |
| x86_64 Android emulator | [x86_64](https://github.com/IWatman/Boundless-Paint/releases/download/bp-krita-v0.11.0-alpha.1/boundless-paint-krita-0.11.0-alpha.1-x86_64.apk) |

1. Download the APK for your device.
2. Open it and allow installation from your browser or file manager when Android asks.
3. Install and launch the app.

The alpha package is `app.painter.krita.preview`. It can coexist with the original Boundless Paint app.
The declared minimum is Android 7.0 / API 24. Available APKs are 64-bit.

## Update from the app

1. Open a drawing and save all modified documents.
2. Tap the circular-arrow button in the upper-right toolbar.
3. Review the release notes and tap **Download**.
4. If prompted, allow this app to install updates, return to it and confirm Android's installation dialog.

The updater selects the matching architecture and release channel and checks the package, version and signing certificate.
Development artifacts from Actions have a separate debug package and do not use the published alpha update channel.

## Verification and current limits

| Area | Status |
|---|---|
| ARM64 and x86_64 builds | Built locally from the complete source |
| Android integrations | 21 unit tests for Drive, release selection and update downloads |
| Document checker | Regression tests cover layer hierarchy and hidden-layer offsets |
| In-app GitHub update | Full download and installation tested on an Android 14 x86_64 emulator |
| Tablet layer controls | Selection, visibility, holding, scrolling and basic layer operations tested on the emulator |
| Google Drive | Integration implemented. Backup and restore with a real account still need testing |
| Physical stylus and large brushes | Device testing and performance work remain in progress |

Report the device model, Android version, app version, brush and canvas size when describing a drawing or stylus problem.

## Source and builds

`krita-engine` contains the complete modified Krita source. The original Kotlin painting application remains on [main](https://github.com/IWatman/Boundless-Paint/tree/main).

| Location | Purpose |
|---|---|
| `libs/`, `plugins/`, `krita/` | C++/Qt application, canvas, document model and painting engines |
| `libs/ui/BoundlessLayerPanel.h` | Tablet layer controls |
| `packaging/android/apk/src/` | Android platform integration, Drive and updates |
| `packaging/android/apk/tests/` | Android integration unit tests |
| `tools/krita/` | Builds, environment checks and document verification |

```sh
git clone --branch krita-engine https://github.com/IWatman/Boundless-Paint.git
cd Boundless-Paint
python tools/krita/check-source.py
python tools/krita/test_check_document.py
```

GitHub Actions builds the committed source using pinned Android build environments.
See the [build guide](tools/krita/README.md) for environment preparation, local builds and release naming.

## Upstream and licenses

Based on Krita **5.2.9**, upstream revision `ac6cae86d02ce033e81f20f70fdda10aa4fd8dfb`.

Krita's authorship and license notices are retained in [AUTHORS](AUTHORS), [COPYING](COPYING), [LICENSES](LICENSES/) and individual source headers.
See [UPSTREAM.md](UPSTREAM.md) and the [original Krita README](README.upstream.md) for provenance and upstream project information.
