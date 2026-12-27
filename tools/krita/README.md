# Krita Android build and checks

The complete modified source is at the repository root. Edit it directly.
The original Krita README is `README.upstream.md`. The upstream revision and attribution are in `UPSTREAM.md`.

## Local checks

Run `./tools/krita/check-source.ps1` and `python tools/krita/test_check_document.py`.
Run `python tools/krita/check-document.py saved.kra --reference before.kra` after a document round trip.
The checker compares layer hierarchy, properties, offsets, animation keys and merged pixels.

## Local Android builds

Run `./tools/krita/build-local.ps1 -Abi x86_64` or `-Abi arm64-v8a`.
The script archives the staged source, so stage all changes before building.
It extracts the archive into the existing Docker build volume and rebuilds the Android APK.
Local caches, credentials and Git metadata are excluded from the archive.

The local image is `painter-krita-packager:local`. Build volumes are `painter-krita-build-x86`
and `painter-krita-build`. They contain the KDE dependencies, Eigen 3.4.0, NDK r27d and Qt 5.
Debug APKs use a separate package suffix and signing key.

To run Android integration unit tests inside the generated package directory, use
`./gradlew --max-workers=1 testDebugUnitTest` in `/build/krita/_build/krita_build_apk`.
The source tests are in `packaging/android/apk/tests/`.

## GitHub builds

`.github/workflows/krita-android.yml` archives the committed source and builds both Android architectures.
It does not clone Krita or apply patches.
The pinned KDE image is `invent-registry.kde.org/sysadmin/ci-images/krita-android-sdk36-2204@sha256:f61760b1edbb88e23ecd9b2559736f72f0e37c565ad2eafb47a62f684ea301a2`.
The registry has returned HTTP 403 before compilation on GitHub runners. Image downloads have bounded retries.

Tags `bp-krita-vX.Y.Z-alpha.N` use `app.painter.krita.preview`.
Stable tags `bp-krita-vX.Y.Z` use `app.painter.krita`.
Release assets must be named `boundless-paint-krita-VERSION-ABI.apk` and signed with the same project release key.
Publish the corresponding modified source and license information with every release.
Google Drive requires OAuth registration for the package ID and signing certificate.

## Completed device checks

On 27 December 2026 Android 14 x86_64 passed the full GitHub update flow.
A locally signed preview build numbered `0.11.0-alpha.0` found and downloaded the public
`0.11.0-alpha.1`, opened permission settings and the system confirmation, then updated in place.
The installed APK SHA-256 matched the published artifact.
The recent document and saved KRA SHA-256 were preserved. A subsequent check found no newer release.

The emulator also covered layer visibility, holding active and inactive thumbnails, scrolling without selecting,
drawing, undo/redo and document persistence. Live Drive backup/restore and physical stylus behavior still need testing.
