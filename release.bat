@echo off
setlocal enabledelayedexpansion
chcp 65001 >nul
title RustyZip - Release (Push main + Tag)

pushd "%~dp0"

where git >nul 2>&1
if errorlevel 1 (
    echo [ERROR] git tidak ditemukan di PATH.
    pause
    popd
    exit /b 1
)

for /f "delims=" %%b in ('git rev-parse --abbrev-ref HEAD') do set "BRANCH=%%b"
for /f "delims=" %%t in ('git tag --sort=-creatordate') do (
    if not defined LAST_TAG set "LAST_TAG=%%t"
)
if not defined LAST_TAG set "LAST_TAG=(belum ada)"

for /f "delims=" %%v in ('powershell -NoProfile -Command "try { (Get-Content 'desktop\src-tauri\tauri.conf.json' -Raw | ConvertFrom-Json).version } catch { '' }"') do set "CONF_VER=%%v"

echo ==============================================
echo   RustyZip Release Helper (Push main + Tag)
echo ==============================================
echo   Branch aktif     : !BRANCH!
echo   Tag terakhir     : !LAST_TAG!
if defined CONF_VER echo   Versi di config  : v!CONF_VER!
echo ==============================================
echo.

if /i not "!BRANCH!"=="main" (
    echo [PERINGATAN] Kamu sedang di branch '!BRANCH!', bukan 'main'.
    set /p "CONT_BRANCH=Tetap lanjut push '!BRANCH!'? (y/N): "
    if /i not "!CONT_BRANCH!"=="y" (
        echo Dibatalkan.
        pause
        popd
        exit /b 0
    )
)

echo Status file lokal:
git status -s
echo.

set "HAS_CHANGES="
for /f "delims=" %%s in ('git status --porcelain') do set "HAS_CHANGES=1"

if defined CONF_VER (
    set "DEFAULT_TAG=v!CONF_VER!"
) else (
    set "DEFAULT_TAG="
)

if defined DEFAULT_TAG (
    set /p "INPUT_TAG=Masukkan versi/tag [Enter = !DEFAULT_TAG!]: "
    if "!INPUT_TAG!"=="" set "INPUT_TAG=!DEFAULT_TAG!"
) else (
    set /p "INPUT_TAG=Masukkan versi/tag, contoh 2.1.1 atau v2.1.1: "
)

set "INPUT_TAG=!INPUT_TAG: =!"
if "!INPUT_TAG!"=="" (
    echo [ERROR] Versi/tag tidak boleh kosong.
    pause
    popd
    exit /b 1
)

if /i "!INPUT_TAG:~0,1!"=="v" (
    set "TAG=v!INPUT_TAG:~1!"
) else (
    set "TAG=v!INPUT_TAG!"
)

git rev-parse -q --verify "refs/tags/!TAG!" >nul 2>&1
if not errorlevel 1 (
    echo [ERROR] Tag '!TAG!' sudah ada! Gunakan versi lain, mis. bump versi dulu.
    pause
    popd
    exit /b 1
)

set "DEFAULT_MSG=Release !TAG!"
if exist "tools\scripts\get-release-summary.ps1" (
    for /f "usebackq delims=" %%m in (`powershell -NoProfile -ExecutionPolicy Bypass -File "tools\scripts\get-release-summary.ps1" -Tag "!TAG!"`) do set "DEFAULT_MSG=%%m"
)

if defined HAS_CHANGES (
    echo Default pesan commit:
    echo   !DEFAULT_MSG!
    set /p "COMMIT_MSG=Pesan commit [Enter = pakai default]: "
    if "!COMMIT_MSG!"=="" set "COMMIT_MSG=!DEFAULT_MSG!"
) else (
    echo [INFO] Tidak ada perubahan baru yang belum di-commit.
    echo        Script akan langsung push '!BRANCH!' dan buat tag '!TAG!' di commit terakhir.
)

echo.
echo ----------------------------------------------
echo   Ringkasan:
if defined HAS_CHANGES echo   - Commit : !COMMIT_MSG!
echo   - Push   : origin !BRANCH!
echo   - Tag    : !TAG!
echo ----------------------------------------------
set /p "CONFIRM=Lanjutkan? (y/N): "
if /i not "!CONFIRM!"=="y" (
    echo Dibatalkan.
    pause
    popd
    exit /b 0
)

echo.
if defined HAS_CHANGES (
    echo [1/3] Menjalankan git add & commit...
    git add -A
    if errorlevel 1 goto :fail
    git commit -m "!COMMIT_MSG!"
    if errorlevel 1 goto :fail
)

echo [2/3] Membuat tag !TAG!...
git tag "!TAG!"
if errorlevel 1 goto :fail

echo [3/3] Push ke origin !BRANCH! dan tag !TAG!...
git push origin "!BRANCH!" "!TAG!"
if errorlevel 1 (
    echo.
    echo [ERROR] Push gagal. Menghapus tag lokal '!TAG!' agar bisa diulang...
    git tag -d "!TAG!" >nul 2>&1
    goto :fail
)

echo.
echo ==============================================
echo   SUKSES! '!TAG!' sudah di-push ke GitHub.
echo   Cek progress build di:
echo   https://github.com/MorteVoces/RustyZip/actions
echo ==============================================
echo.
pause
popd
exit /b 0

:fail
echo.
echo [GAGAL] Proses dihentikan karena terjadi error di atas.
pause
popd
exit /b 1
