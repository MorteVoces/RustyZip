$ErrorActionPreference = 'Stop'

$Root = Split-Path -Parent (Split-Path -Parent $PSScriptRoot)
$env:RUSTUP_HOME = Join-Path $Root 'tools\rustup'
$env:CARGO_HOME  = Join-Path $Root 'tools\cargo'
$env:PATH        = "$(Join-Path $Root 'tools\cargo\bin');$env:PATH"

if (-not $env:ANDROID_NDK_HOME) {
    $env:ANDROID_NDK_HOME = Join-Path $env:LOCALAPPDATA 'Android\Sdk\ndk\28.2.13676358'
}

$RustCoreDir = Join-Path $Root 'rust-core'
$JniLibsDir  = Join-Path $Root 'android\app\src\main\jniLibs'

New-Item -ItemType Directory -Force -Path $JniLibsDir | Out-Null

Push-Location $RustCoreDir
try {
    Write-Host "Building librpr_core.so for arm64-v8a and x86_64..."
    cargo ndk -t arm64-v8a -t x86_64 --platform 26 -o $JniLibsDir build --release
    if ($LASTEXITCODE -ne 0) {
        throw "cargo ndk build failed with exit code $LASTEXITCODE"
    }
    Write-Host "Build succeeded! Output libraries:"
    Get-ChildItem -Recurse $JniLibsDir -Filter '*.so' | Select-Object FullName, Length
} finally {
    Pop-Location
}
