param(
    [string]$Destination = (Join-Path $PSScriptRoot '../../.tools/krita-source'),
    [string]$Repository = 'https://invent.kde.org/graphics/krita.git'
)

$ErrorActionPreference = 'Stop'
$revision = 'ac6cae86d02ce033e81f20f70fdda10aa4fd8dfb'
$target = [System.IO.Path]::GetFullPath($Destination)
$patches = @('disable-plugins.patch', 'tablet-toolbar.patch')

if (Test-Path -LiteralPath $target) {
    throw "The destination already exists. Choose an empty destination: $target"
}

git -c core.autocrlf=false -c core.eol=lf clone --depth 1 --branch v5.2.9 $Repository $target
if ($LASTEXITCODE -ne 0) { throw 'Cloning Krita failed.' }
$actual = (git -C $target rev-parse HEAD).Trim()
if ($LASTEXITCODE -ne 0 -or $actual -ne $revision) { throw "Unexpected Krita revision: $actual" }
foreach ($name in $patches) {
    $patch = Join-Path $PSScriptRoot $name
    git -C $target apply --check $patch
    if ($LASTEXITCODE -ne 0) { throw "The Krita patch does not apply cleanly: $name" }
    git -C $target apply $patch
    if ($LASTEXITCODE -ne 0) { throw "Applying the Krita patch failed: $name" }
}
Copy-Item (Join-Path $PSScriptRoot 'BoundlessLayerPanel.h') (Join-Path $target 'libs/ui')
& (Join-Path $PSScriptRoot 'sync-android.ps1') -Source $target
Write-Output "Prepared Krita $revision in $target"
