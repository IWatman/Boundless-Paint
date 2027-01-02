param(
    [ValidateSet('x86_64', 'arm64-v8a')][string]$Abi = 'x86_64',
    [string]$Source = (Join-Path $PSScriptRoot '../..'),
    [string]$Output = (Join-Path $PSScriptRoot "../../.tools/qa/krita/krita-$Abi-debug.apk")
)

$ErrorActionPreference = 'Stop'
& (Join-Path $PSScriptRoot 'check-source.ps1') -Source $Source
$volume = if ($Abi -eq 'x86_64') { 'painter-krita-build-x86' } else { 'painter-krita-build' }
$sourcePath = (Resolve-Path -LiteralPath $Source).Path
$outputPath = [IO.Path]::GetFullPath($Output)
$outputDir = [IO.Path]::GetDirectoryName($outputPath)
New-Item -ItemType Directory -Force -Path $outputDir | Out-Null
$archive = Join-Path $outputDir 'krita-source.tar'
python (Join-Path $PSScriptRoot 'source-archive.py') $sourcePath $archive
if ($LASTEXITCODE) { throw 'Cannot archive source.' }
$build = @'
set -e
source /build/env
export KDECI_ANDROID_ABI="$BP_ABI" KDECI_WORKDIR_PATH=/build KDECI_SHARED_INSTALL_PATH=/build/_install
cd /build/krita
tar -xOf /source.tar tools/krita/sync-source.py > /tmp/bp-sync-source.py
python3 /tmp/bp-sync-source.py /source.tar /build/krita
# The upstream translation target can succeed with a stale catalog after a msgfmt error.
/build/_install/bin/msgfmt -o /dev/null po/ru/krita.po
cmake --build _build --parallel 6 --target install
export CI_COMMIT_SHORT_SHA=ac6cae86
python3 -u build-tools/ci-scripts/build-android-package.py
(
    cd _build/krita_build_apk
    ANDROID_ABI="$BP_ABI" KRITA_INSTALL_PREFIX=/build/_install ./gradlew --max-workers=1 -Dorg.gradle.jvmargs=-Xmx4g testDebugUnitTest
)
apk="_packaging/krita-$BP_ABI-5.2.9-ac6cae86-debug.apk"
/opt/android-tooling/sdk/build-tools/34.0.0/apksigner verify "$apk"
badging=$(/opt/android-tooling/sdk/build-tools/34.0.0/aapt dump badging "$apk")
grep -F "package: name='app.painter.krita.debug'" <<< "$badging"
grep -Fx "application-label:'Boundless Paint Debug'" <<< "$badging"
grep -F "launchable-activity: name='org.krita.android.MainActivity'" <<< "$badging" | grep -F "label='Boundless Paint Debug'"
cp "$apk" "/out/$BP_OUTPUT"
'@
docker run --rm --mount "type=bind,source=$archive,target=/source.tar,readonly" `
    --mount "type=bind,source=$outputDir,target=/out" -v "${volume}:/build" `
    -e "BP_ABI=$Abi" -e "BP_OUTPUT=$([IO.Path]::GetFileName($outputPath))" `
    painter-krita-packager:local bash -lc ($build.Replace("`r", ''))
if ($LASTEXITCODE) { throw "Build failed for $Abi" }
Write-Output $outputPath
