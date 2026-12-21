@echo off
chcp 65001 >nul
setlocal enabledelayedexpansion
title RustyZip - Build lokal (tanpa push)
set "ROOT=%~dp0"
set "ROOT=%ROOT:~0,-1%"

rem --- Toolchain Rust lokal proyek (tools\rustup + tools\cargo) ---
set "RUSTUP_HOME=%ROOT%\tools\rustup"
set "CARGO_HOME=%ROOT%\tools\cargo"
set "PATH=%ROOT%\tools\cargo\bin;%ROOT%\tools\bin;%PATH%"

rem --- llvm-ar dari Android NDK (dipakai .cargo\config.toml) ---
set "SDK=%ANDROID_HOME%"
if not defined SDK set "SDK=%LOCALAPPDATA%\Android\Sdk"
if exist "%SDK%\ndk" (
    for /f "delims=" %%n in ('dir /b /ad /o-n "%SDK%\ndk"') do (
        if not defined NDKBIN set "NDKBIN=%SDK%\ndk\%%n\toolchains\llvm\prebuilt\windows-x86_64\bin"
    )
)
if defined NDKBIN set "PATH=!NDKBIN!;!PATH!"

pushd "%ROOT%\desktop"
echo [1/3] Build RustyZip (release, tanpa installer)... bisa beberapa menit.
echo NDKBIN=!NDKBIN!> "%ROOT%\build-lokal.log"
call npm run tauri build -- --no-bundle >> "%ROOT%\build-lokal.log" 2>&1
if errorlevel 1 (
    echo [GAGAL] Build error. Cek build-lokal.log
    echo BUILD_FAILED>> "%ROOT%\build-lokal.log"
    popd
    exit /b 1
)
echo BUILD_OK>> "%ROOT%\build-lokal.log"

echo [2/3] Menutup RustyZip yang sedang jalan...
taskkill /IM rustyzip-desktop.exe /F >nul 2>&1
timeout /t 2 >nul

echo [3/3] Menjalankan RustyZip hasil build baru...
start "" "%ROOT%\desktop\src-tauri\target\release\rustyzip-desktop.exe"
popd
exit /b 0
