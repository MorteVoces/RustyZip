$ErrorActionPreference = 'Stop'

Write-Host "=== Step 1/2: Building Rust Core (librpr_core.so) ==="
& (Join-Path $PSScriptRoot 'build-rust.ps1')

Write-Host "=== Step 2/2: Building Android Debug APK ==="
& (Join-Path $PSScriptRoot 'build-apk.ps1')
