param([string]$Source = (Join-Path $PSScriptRoot '../../.tools/krita-full'))
$ErrorActionPreference = 'Stop'
$src = Join-Path $Source 'packaging/android/apk/src'
$drive = Join-Path $src 'app/painter/drive'
New-Item -ItemType Directory -Force -Path $drive | Out-Null
foreach ($name in 'DriveApi.kt','DriveModels.kt','DriveSettings.kt','DriveAuthController.kt') {
    Copy-Item (Join-Path $PSScriptRoot "../../app/src/main/kotlin/app/painter/drive/$name") $drive
}
Copy-Item (Join-Path $PSScriptRoot 'android/*.kt') (Join-Path $src 'org/krita/android')
