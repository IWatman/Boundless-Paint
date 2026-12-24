# Boundless Paint Experimental

<img src="docs/icon.png" width="128" alt="Boundless Paint icon">

This Android tablet editor is the experimental `krita-engine` branch. It keeps the Boundless Paint interface and project model. The Android NDK library uses selected Krita pixel math alongside our tile renderer. See [implementation, tests and limitations](docs/experimental.md). The [main branch](https://github.com/IWatman/Boundless-Paint/tree/main) contains the stable application.

The app is completely free: no subscriptions, ads, watermarks or paid features.

[![Release](https://img.shields.io/github/v/release/IWatman/Boundless-Paint?label=stable)](https://github.com/IWatman/Boundless-Paint/releases)
[![CI](https://github.com/IWatman/Boundless-Paint/actions/workflows/ci.yml/badge.svg?branch=krita-engine)](https://github.com/IWatman/Boundless-Paint/actions/workflows/ci.yml)
![Android](https://img.shields.io/badge/Android-10%2B-3DDC84)
![Kotlin](https://img.shields.io/badge/Kotlin-2.0-7F52FF)

<p>
  <img src="docs/screenshots/studio.png" width="49%" alt="Studio: canvas, layers, toolbar">
  <img src="docs/screenshots/update.png" width="49%" alt="In-app update">
</p>

> **Status:** M5 is code-complete (November 2026); the only remaining step is the real-tablet QA pass. M4 is complete. The app has the full brush engine (texture, paint mixing, watercolor, particles, harmony, 3D, filter and clone brushes), a catalog of 91 presets in 17 categories, the brush editor, stylus settings with calibration, layers with masks and adjustment layers, selections, transform, fills, gradients, symmetry, guides, perspective grids, shapes, filters, PSD in/out, timelapse, vector layers, frame animation, Google Drive backup and video export.

## Features

**In the app**
- Canvases: screen sizes and print presets, project gallery (rename, copy, delete)
- Brushes: 91 presets in 17 categories (pencils, pens, markers, paints, watercolor, chalk, charcoal, airbrushes, textures, 3D, harmony, particles, manga, stamps, effects, outline, erasers); stylus pressure and tilt, velocity, stabilizer, point prediction, rejection of accidental stylus touches
- Brush editor: every engine parameter with a live preview; user brushes
- Stylus: pressure curve presets, per-device calibration wizard, pen buttons, eraser end, finger/palm rules
- Layers: groups, layer and group masks, all 33 blend modes, clipping, alpha lock, color tags, lock, reference layer
- Adjustment layers: curves, levels, gradient map, hue/saturation and others, non-destructive
- Selection: rectangle, ellipse, lasso, magic wand; invert, expand, feather; marching ants
- Transform: move, scale and rotate a layer or the selection, with a live preview
- Fill: bucket fill with gap closing and live recolor; gradients (linear, radial, symmetric, angular) with color stops, repeat/reflect, reverse and opacity
- Symmetry: mirror (vertical, horizontal, both), radial and kaleidoscope
- Guides: ruler, ellipse guide, lazy stroke; perspective grids (1, 2 and 3 points, isometric, 2D grid)
- Shapes: line, rectangle, ellipse, polygon, arc, drawn with the current brush; outline, fill, stamp
- Color: HSB wheel, sliders, hex, palette, eyedropper (long press)
- Undo and redo with buttons and gestures (two- and three-finger tap), two-finger navigation
- Filters: blur, motion blur, pixelate, sharpen, glow, noise, find edges, chromatic aberration, fisheye, dilate, erode, zoom and spin blur, radial lines, speed lines, halftone, outline, drop shadow, outer glow and panel grid (M3)
- More filters: smooth, lens blur, high-pass, frosted glass, grain, local contrast, bokeh, lens flare, god rays and cross filter (M5)
- Geometric filters: sphere lens, wave, ripple, twirl, polar coordinates, expansion, kaleidoscope, crystallize, hexagon and triangle pixelate, pointillize (M5)
- Stylization and material filters: gloom, sketch edges, trace, bevel, emboss, relief, satin, wet edge, waterdrop, extrude and clouds (M5)
- Artistic and generative filters: palette posterize, QR code, stained glass, dots, 1-bit stamp, glitch, retro game, chrome, sheer, impressionist, swirl painting and pop art (M5)
- Final M5 filters: manga and manga background tones, anime background, pencil sketch, oil paint, blur frame, table frame and rain (M5)
- Video timeline: converts frame animation to a 60 fps project with clip editing, playback, up to two drawing tracks, MP4 export at 720p/1080p/1440p/4K where the encoder allows, and an audio track with import, record, volume and AAC muxing (M5, slices 3–5)
- Pattern fill with twelve seamless procedural patterns (checks, dots, stripes, brick, herringbone, grain, zigzag, waves, triangles, stars, hexagons, wood grain), two colours, tile size, rotation, phase offset, contrast, invert and opacity (M5)
- Pattern quilt: a grid of pattern cells with rows, columns, gaps, scale and rotation over the canvas or selection (M5)
- Pattern path that repeats any of those patterns along a freehand path with stable arc-length spacing, tangent or fixed rotation, spacing and tile scale, invert and opacity (M5)
- Materials: eight procedural stamps - balloon, fabric, wood, metal, stone, foliage, sparkle and paper - with size, rotation and opacity, stamped or painted along a stroke, with favourites, recents and persisted settings (M5)
- Liquify and text stamp tools, hardware-keyboard shortcuts (M3)
- Canvas crop, canvas size with anchors, straighten; curvilinear 5-point perspective (M3)
- Brush import/export (`.pbrush`, `.pbrushes`, MyPaint, GIMP, Krita, Procreate, PNG/JPG) (M3)
- PSD raster-layer import/export and timelapse MP4 export (M3)
- Live filter layers and a five-point curvilinear perspective grid (M3)
- Rounded rectangle, arrow and speech-balloon shape tools (M4)
- Fill/erase selection and fill outside selection, direct lasso fill/erase (M4)
- Screentone, manuscript guides, radial/array rulers, CMYK TIFF, editable vector layers and frame animation with onion skin (M4)
- Google Drive backup: in-app Google sign-in, one archive per project in `Boundless Paint/Projects`, PNG saves in `Boundless Paint/Drawings`, optional auto-sync after every save, restore from Home or Settings; setup in [docs/google-drive.md](docs/google-drive.md) (M4)
- Unfinished brush-editor controls are disabled and marked with a small construction icon (M3.7)
- Autosave 2 seconds after a change, PNG/JPG export with quality and transparency options
- Share the finished drawing to any app through the Android share sheet
- In-app update from GitHub Releases

**Remaining for M5**
- Real-tablet QA only: stylus, 4K/1080p export timing, audio import/record/mux, A/V sync and big-project stability. See [spec/QA-M5.md](spec/QA-M5.md) and [spec/qa/TABLET-CHECKLIST.md](spec/qa/TABLET-CHECKLIST.md).

Full plan: [spec/ROADMAP.md](spec/ROADMAP.md), the finished M2 plan: [spec/PLAN-M2.md](spec/PLAN-M2.md), known issues: [spec/STATUS.md](spec/STATUS.md).

## Installation

The experimental app has separate private storage and installs alongside stable. It requires Android 10+, OpenGL ES 3 and an arm64-v8a or x86_64 device.

1. For a signed experimental build, look for a `krita-X.Y.Z-alpha.N` prerelease under [Releases](https://github.com/IWatman/Boundless-Paint/releases). Branch pushes alone do not publish one.
2. Install its `boundless-paint-experimental-X.Y.Z-alpha.N.apk`. Use the Updates button on Home for newer signed experimental APKs.
3. For testing before the first prerelease, use a local build. The CI debug artifact has a different signing key. Export your work before switching signing keys.

## Building from source

Windows, JDK 21 and the Android SDK (platform 37.1, NDK 28.2.13676358 and CMake 3.22.1) are required. All other tools (Gradle, emulator, Python environment) live locally in the project folder, in `.tools/` and `.venv/`.

```powershell
. .\tools\env.ps1                                   # session environment variables
.\gradlew.bat :graphics:test :adjustments:test :core:test  # JVM engine tests
.\gradlew.bat :app:assembleDebug                    # debug APK
.\gradlew.bat :app:connectedDebugAndroidTest        # GPU tests on a device or emulator
.\.venv\Scripts\python tools\gen_assets.py --check  # check the procedural brush assets
```

Only an experimental tag triggers the [prerelease workflow](.github/workflows/release.yml). See [channel and version rules](docs/experimental.md#github-updates). Local release builds read the key from `~/.painter/keystore.properties` (or the path in `PAINTER_KEYSTORE_PROPERTIES`); it never enters the repository.

## Project layout

| Module | What is inside |
|---|---|
| `graphics/` | Pure Kotlin color math, geometry, half-float tiles, masks and patches |
| `adjustments/` | Color corrections, lookup tables and parameter codecs. Depends on `graphics` |
| `core/` | Pure Kotlin document model, history, brush engine, blend modes, selections, transforms, fills, guides, project format. Covered by JVM tests |
| `app/` | Android app: canvas on OpenGL ES 3 (layer compositing, masks, adjustments), input and gesture handling, UI on Jetpack Compose, updates |
| `.github/` | CI (unit tests and debug build on every push) and the release workflow (signed APK on a `krita-*-alpha.*` tag) |
| `tools/` | Environment, QA helper for the emulator, procedural asset generator and brush catalog (`tools/catalog`) |
| `features/` | Infinite Painter and ibisPaint functionality across 27 areas, described in our own words |
| `spec/` | Specifications: UI shell, feature map, decisions, brush engine, formats, tool specs by milestone |

Key decisions:
- **Raster** uses CPU tiles with an optional native path for eligible masks. The GPU handles compositing and previews. A dedicated test checks that GPU compositing matches the CPU reference.
- **Project format:** a folder with `manifest.json` and tiles in LZ4, export to `.pnt` (ZIP).
- **Assets:** all brush heads and textures are generated by code ([tools/gen_assets.py](tools/gen_assets.py)); there are no third-party images.

## Code and assets

The base project follows the [original process](00-clean-room/PROCESS.md). This experimental branch also builds one third-party header from Krita. The [notice](app/src/main/assets/licenses/Krita-NOTICE.txt) and [LGPL license](app/src/main/assets/licenses/Krita-LGPL-2.0-or-later.txt) accompany the source and APK. The application does not bundle Krita presets, icons or the Qt interface.
