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
    if ($LASTEXITCODE -or $extra -ne 'libs/ui/BoundlessLayerPanel.h' -or @($extra).Count -ne 1) { throw "Untracked files: $extra" }
    $header = Get-FileHash (Join-Path $PSScriptRoot 'BoundlessLayerPanel.h')
    if ($header.Hash -ne (Get-FileHash (Join-Path $Source 'libs/ui/BoundlessLayerPanel.h')).Hash) {
        throw 'Layer panel differs from the tracked header.'
    }
    Write-Output "Verified $revision and both patches."
} finally {
    $env:GIT_INDEX_FILE = $previousIndex
    [IO.File]::Delete($index)
}
