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
Each ABI uses a complete SDK and dependency environment from GitHub Container Registry.
`environment/images.json` pins the image digest and the SHA-256 of its preparation script.
Normal APK builds authenticate with the repository's `GITHUB_TOKEN` and `packages: read`.
They do not request the SDK image, dependency repositories or Qt/KDE packages from KDE.

The original failure was an HTTP 403 from `invent.kde.org/jwt/auth` while Docker requested
an anonymous registry token on an AWS runner. The same pinned image downloaded successfully on Azure.
GitHub automatically schedules standard Linux jobs across both providers.
The Android target ABI is independent of the runner's cloud provider.
See [GitHub's runner documentation](https://docs.github.com/en/actions/concepts/runners/github-hosted-runners#cloud-hosts-used-by-github-hosted-runners).

## Refresh a build environment

`.github/workflows/krita-build-env.yml` handles deliberate environment updates.
It starts from KDE image `invent-registry.kde.org/sysadmin/ci-images/krita-android-sdk36-2204@sha256:f61760b1edbb88e23ecd9b2559736f72f0e37c565ad2eafb47a62f684ea301a2`
and runs `environment/prepare.sh` to install the pinned KDE tooling, Android dependencies,
API 34 platform and Eigen 3.4.0. It publishes one GHCR environment per ABI with repository-scoped
`GITHUB_TOKEN` permissions. Signing keys and application sources are supplied later during APK builds.

1. Update `environment/prepare.sh` when the dependency setup needs to change.
2. Push that change to `krita-engine` to run the preparation workflow.
3. Download its two `build-environment-ABI` artifacts.
4. Review the image digests and update `environment/images.json` using those records.
5. Run `python tools/krita/environment/test_check.py` and the normal Android build.

Preparation is the stage that contacts KDE. An upstream refusal during a deliberate refresh
leaves the previously pinned environments available for ordinary builds.
The normal workflow rejects a preparation-script hash that differs from its manifest.
For a fork, publish environments under its registry namespace and update the manifest validation prefix.

## Release identities

| Build | Android name | Application ID |
| --- | --- | --- |
| Stable tag `bp-krita-vX.Y.Z` | Boundless Paint | `app.painter.krita` |
| Alpha tag `bp-krita-vX.Y.Z-alpha.N` | Boundless Paint Alpha | `app.painter.krita.preview` |
| Local debug | Boundless Paint Debug | `app.painter.krita.debug` |
| CI debug for an alpha | Boundless Paint Debug | `app.painter.krita.preview.debug` |

The Android source namespace remains `org.krita` for Qt and JNI compatibility.
Local builds and CI check both the application label and launcher activity in the packaged APK.

Release assets must be named `boundless-paint-krita-VERSION-ABI.apk` and signed with the same project release key.
Publish the corresponding modified source and license information with every release.
For Google Drive, register each package ID and signing certificate SHA-1 pair as an Android OAuth client
in the existing Boundless Paint Google Cloud project. Use `apksigner verify --print-certs` on the signed APK.
Alpha and stable releases need separate entries even when they share the release key. A locally generated
debug key can differ from a CI key. If Google reports `UNREGISTERED_ON_API_CONSOLE`, compare both fields
with the installed APK before changing any existing registrations.

## Completed device checks

On 27 December 2026 Android 14 x86_64 passed the full GitHub update flow.
A locally signed preview build numbered `0.11.0-alpha.0` found and downloaded the public
`0.11.0-alpha.1`, opened permission settings and the system confirmation, then updated in place.
The installed APK SHA-256 matched the published artifact.
The recent document and saved KRA SHA-256 were preserved. A subsequent check found no newer release.

The startup prompt was also tested on Android 14 x86_64 using an isolated preview build and live GitHub release notes.
Choosing **Later** suppressed the prompt on immediate restart. The manual check still opened the prompt.
**Update** opened Android installation settings. Modified documents blocked the manual check.
The test used a temporary signing key, so it stopped before installation.

Google Drive sign-in and folder setup were verified on an Android 15 XP-Pen tablet.
Updating the local debug APK preserved the account link and folder IDs.

The emulator also covered layer visibility, holding active and inactive thumbnails, scrolling without selecting,
drawing, undo/redo and document persistence. Live Drive backup/restore and physical stylus behavior still need testing.
