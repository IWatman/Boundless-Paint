param(
    [ValidateSet('x86_64', 'arm64-v8a')][string]$Abi = 'x86_64',
    [string]$Source = (Join-Path $PSScriptRoot '../../.tools/krita-full'),
    [string]$Output = (Join-Path $PSScriptRoot "../../.tools/qa/krita/krita-$Abi-debug.apk")
)

$ErrorActionPreference = 'Stop'
& (Join-Path $PSScriptRoot 'check-source.ps1') -Source $Source
$volume = if ($Abi -eq 'x86_64') { 'painter-krita-build-x86' } else { 'painter-krita-build' }
$sourcePath = (Resolve-Path -LiteralPath $Source).Path
$outputPath = [IO.Path]::GetFullPath($Output)
$outputDir = [IO.Path]::GetDirectoryName($outputPath)
New-Item -ItemType Directory -Force -Path $outputDir | Out-Null
$build = @'
set -e
source /build/env
export KDECI_ANDROID_ABI="$BP_ABI" KDECI_WORKDIR_PATH=/build KDECI_SHARED_INSTALL_PATH=/build/_install
cd /build/krita
cp /source/libs/ui/KisMainWindow.cpp /source/libs/ui/BoundlessLayerPanel.h libs/ui/
cp /source/libs/ui/kis_action_manager.cpp /source/libs/ui/kis_filter_manager.cc /source/libs/ui/kis_filters_model.cc libs/ui/
cp /source/plugins/tools/basictools/default_tools.cc plugins/tools/basictools/
cp /source/libs/ui/KisDocument.cpp libs/ui/
cp /source/packaging/android/apk/{build.gradle,AndroidManifest.xml} packaging/android/apk/
cp -r /source/packaging/android/apk/src/{app,org} packaging/android/apk/src/
cmake --build _build --parallel 6 --target install
export CI_COMMIT_SHORT_SHA=ac6cae86
python3 -u build-tools/ci-scripts/build-android-package.py
apk="_packaging/krita-$BP_ABI-5.2.9-ac6cae86-debug.apk"
/opt/android-tooling/sdk/build-tools/34.0.0/apksigner verify "$apk"
cp "$apk" "/out/$BP_OUTPUT"
'@
docker run --rm --mount "type=bind,source=$sourcePath,target=/source,readonly" `
    --mount "type=bind,source=$outputDir,target=/out" -v "${volume}:/build" `
    -e "BP_ABI=$Abi" -e "BP_OUTPUT=$([IO.Path]::GetFileName($outputPath))" `
    painter-krita-packager:local bash -lc ($build.Replace("`r", ''))
if ($LASTEXITCODE) { throw "Build failed for $Abi" }
Write-Output $outputPath
