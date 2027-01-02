#!/usr/bin/env bash
set -euo pipefail

abi="${1:?Android ABI required}"
case "$abi" in arm64-v8a|x86_64) ;; *) exit 2 ;; esac
[[ "$(cat /build/boundless-environment-abi)" == "$abi" ]]
export KDECI_ANDROID_SDK_ROOT=/opt/android-tooling/sdk KDECI_ANDROID_NDK_ROOT=/opt/android-tooling/android-ndk-r27d
export ANDROID_HOME="$KDECI_ANDROID_SDK_ROOT" ANDROID_SDK_ROOT="$KDECI_ANDROID_SDK_ROOT"
cd /build
# The image contains the pinned SDK, Qt/KDE dependencies and Eigen.
set +u
source /build/krita/env
set -u
export KDECI_ANDROID_ABI="$abi" KDECI_WORKDIR_PATH=/build KDECI_SHARED_INSTALL_PATH=/build/_install
export CI_COMMIT_SHORT_SHA=ac6cae86
export GRADLE_OPTS="-Dorg.gradle.jvmargs=-Xmx4g -Dorg.gradle.workers.max=1"
tar -xf /source.tar -C /build/krita
cd krita
/build/_install/bin/msgfmt -o /dev/null po/ru/krita.po
chmod +x packaging/android/apk/gradlew
sed -i 's/^org.gradle.jvmargs=.*/org.gradle.jvmargs=-Xmx4g/' packaging/android/apk/gradle.properties
printf '\norg.gradle.workers.max=1\n' >> packaging/android/apk/gradle.properties
cmake -S . -B _build -G Ninja -DCMAKE_BUILD_TYPE=Release -DBUILD_TESTING=OFF -DHIDE_SAFE_ASSERTS=OFF \
    -DCMAKE_INSTALL_PREFIX=/build/_install -DCMAKE_TOOLCHAIN_FILE=/build/krita-deps-management/tools/android-toolchain-krita.cmake \
    -DEigen3_DIR=/build/eigen-3.4-install/share/eigen3/cmake
cmake --build _build --parallel 3 --target install
python3 build-tools/ci-scripts/build-android-package.py --package-type "${BP_PACKAGE_TYPE:-debug}"
(
    cd _build/krita_build_apk
    ANDROID_ABI="$abi" KRITA_INSTALL_PREFIX=/build/_install ./gradlew --max-workers=1 -Dorg.gradle.jvmargs=-Xmx4g testDebugUnitTest
)
mapfile -t apks < <(find _packaging -maxdepth 1 -name '*.apk')
[[ ${#apks[@]} == 1 ]]
cp "${apks[0]}" "/out/boundless-paint-krita-$BP_VERSION-$abi.apk"
