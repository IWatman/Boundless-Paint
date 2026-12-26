param([string]$Source = (Join-Path $PSScriptRoot '../../.tools/krita-full'))

$ErrorActionPreference = 'Stop'
$revision = 'ac6cae86d02ce033e81f20f70fdda10aa4fd8dfb'
$actual = git -C $Source rev-parse HEAD
if ($LASTEXITCODE -ne 0 -or $actual -ne $revision) { throw 'Unexpected source revision.' }

# Reconstruct the patched tree without modifying the checkout or its index.
$previousIndex = $env:GIT_INDEX_FILE
$index = Join-Path ([IO.Path]::GetTempPath()) ([guid]::NewGuid().ToString())
try {
    $env:GIT_INDEX_FILE = $index
    git -C $Source read-tree $revision
    if ($LASTEXITCODE) { throw 'Cannot read upstream tree.' }
    foreach ($name in @('disable-plugins.patch', 'tablet-toolbar.patch')) {
        git -C $Source apply --cached (Join-Path $PSScriptRoot $name)
        if ($LASTEXITCODE) { throw "Cannot apply $name" }
    }
    git -C $Source diff --exit-code --name-only
    if ($LASTEXITCODE) { throw 'Source differs from the patches.' }
    $extra = git -C $Source ls-files --others --exclude-standard
    if ($LASTEXITCODE) { throw 'Cannot enumerate files.' }
    $files = @{ 'libs/ui/BoundlessLayerPanel.h' = 'BoundlessLayerPanel.h' }
    foreach ($name in 'DriveApi.kt','DriveModels.kt','DriveSettings.kt','DriveAuthController.kt') {
        $files["packaging/android/apk/src/app/painter/drive/$name"] = "../../app/src/main/kotlin/app/painter/drive/$name"
    }
    foreach ($file in Get-ChildItem (Join-Path $PSScriptRoot 'android') -Filter '*.kt') {
        $files["packaging/android/apk/src/org/krita/android/$($file.Name)"] = "android/$($file.Name)"
    }
    foreach ($name in 'UpdateChecker.kt','UpdateInstaller.kt','Version.kt') {
        $files["packaging/android/apk/src/app/painter/update/$name"] = "../../app/src/main/kotlin/app/painter/update/$name"
    }
    if (Compare-Object @($extra) @($files.Keys)) { throw "Unexpected source list: $extra" }
    foreach ($name in $files.Keys) {
        $tracked = Get-FileHash (Join-Path $PSScriptRoot $files[$name])
        if ($tracked.Hash -ne (Get-FileHash (Join-Path $Source $name)).Hash) { throw "Mismatch: $name" }
    }
    Write-Output "Verified $revision and both patches."
} finally {
    $env:GIT_INDEX_FILE = $previousIndex
    [IO.File]::Delete($index)
}
