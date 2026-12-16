$ErrorActionPreference = 'Stop'

$Root = Split-Path -Parent (Split-Path -Parent $PSScriptRoot)
$AndroidDir = Join-Path $Root 'android'
$env:GRADLE_USER_HOME = Join-Path $Root 'tools\gradle-home'

Push-Location $AndroidDir
try {
    Write-Host "Building RustyPhoneRar Debug APK..."
    & '.\gradlew.bat' assembleDebug
    if ($LASTEXITCODE -ne 0) {
        throw "Gradle assembleDebug failed with exit code $LASTEXITCODE"
    }
    $apk = Join-Path $AndroidDir 'app\build\outputs\apk\debug\app-debug.apk'
    if (Test-Path $apk) {
        Write-Host "APK built successfully:"
        Get-Item $apk | Select-Object FullName, Length
    }
} finally {
    Pop-Location
}
