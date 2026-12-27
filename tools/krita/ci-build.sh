#!/usr/bin/env bash
set -euo pipefail

abi="${1:?Android ABI required}"
case "$abi" in arm64-v8a|x86_64) ;; *) exit 2 ;; esac
export KDECI_ANDROID_ABI="$abi" KDECI_WORKDIR_PATH=/build KDECI_SHARED_INSTALL_PATH=/build/_install
export KDECI_ANDROID_SDK_ROOT=/opt/android-tooling/sdk KDECI_ANDROID_NDK_ROOT=/opt/android-tooling/android-ndk-r27d
export ANDROID_HOME="$KDECI_ANDROID_SDK_ROOT" ANDROID_SDK_ROOT="$KDECI_ANDROID_SDK_ROOT"
export CI_COMMIT_SHORT_SHA=ac6cae86
export GRADLE_OPTS="-Dorg.gradle.jvmargs=-Xmx4g -Dorg.gradle.workers.max=1"
mkdir -p /build
cd /build

fetch_repo() {
    git init -q "$1"
    git -C "$1" fetch --depth 1 "https://invent.kde.org/packaging/$2.git" "$3"
    git -C "$1" checkout --detach FETCH_HEAD
}
fetch_repo krita-deps-management krita-deps-management 3e9eb8a143c114aa33520421a67c8edfeef649ee
fetch_repo krita-deps-management/ci-utilities krita-ci-utilities b591f0ef834d061329707e8841b97ff6a0b3c48b
python3 -m venv PythonEnv
source PythonEnv/bin/activate
pip install -q python-gitlab==7.0.0 PyYAML==6.0.3 requests-toolbelt==1.0.0 packaging==25.0 \
    toml==0.10.2 tomli==2.3.0 lxml==6.0.2 meson==1.9.1 ply==3.11
python3 krita-deps-management/tools/setup-env.py --android-abi "$abi" --full-krita-env -s _install -v PythonEnv
# KDE records previous values, including variables absent in a clean container.
set +u
source /build/krita/env
set -u
export KDECI_WORKDIR_PATH=/build KDECI_SHARED_INSTALL_PATH=/build/_install
export KDECI_ANDROID_ABI="$abi"
if [[ ! -d "$ANDROID_HOME/platforms/android-34" ]]; then
    /opt/android-tooling/cmdline-tools/bin/sdkmanager --sdk_root="$ANDROID_HOME" 'platforms;android-34'
fi

git clone --depth 1 --branch 3.4.0 https://gitlab.com/libeigen/eigen.git eigen
cmake -S eigen -B eigen-build -G Ninja -DCMAKE_INSTALL_PREFIX=/build/eigen-3.4-install -DBUILD_TESTING=OFF
cmake --install eigen-build
tar -xf /source.tar -C /build/krita
cd krita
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
