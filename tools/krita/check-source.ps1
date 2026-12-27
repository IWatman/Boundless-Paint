param([string]$Source = (Join-Path $PSScriptRoot '../..'))
$ErrorActionPreference = 'Stop'
python (Join-Path $PSScriptRoot 'check-source.py') $Source
if ($LASTEXITCODE) { throw 'Invalid Krita source tree.' }
