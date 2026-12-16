# RustyPhoneRar (RPR)

Modern Android archive manager & 100% lossless compressor powered by a **Rust** core engine (`rpr_core`) and **Kotlin + Jetpack Compose (Material You)** UI.

## Features

- **Rust Core Engine (`rust-core/`):**
  - Read, list, integrity-test, full-extract, and single-entry-extract for `.rar`, `.zip`, `.7z`, `.tar`, `.tar.gz`/`.tgz`, `.tar.bz2`, `.tar.xz`, `.gz`, `.bz2`, `.xz`.
  - **100% Lossless Compression:**
    - Default **ZIP** with **Smart Lossless** mode (auto-stores already-compressed media like `.jpg`, `.heic`, `.png`, `.mp4`, `.pdf` for speed while compressing other files maximally).
    - 1-tap switch to **7Z (LZMA2 Ultra)** for maximum lossless compression + optional **AES-256** password protection.
- **Quick-Zip from Gallery & Any App (Share Sheet):**
  - Select photos/videos in Gallery → *Share* → **RustyPhoneRar** → compact Material 3 Bottom Sheet directly over the calling app.
  - Default output `Download/RustyPhoneRar/` (remembers last chosen folder).
- **Auto-Detect Archives Tab:**
  - Automatically scans all archive files on device storage (skipping system/hidden folders).
  - Default **Grouped by Source Folder** view with 1-tap toggle to **All in 1 List** + **Sort By** controls.
  - **Select All / Multi-Select → Move to 1 Folder** (create new folders inline, safe **Auto-Rename** on conflict).
- **Archive Viewer & Open With:**
  - Open `.rar`, `.zip`, `.7z`, etc. directly from RPR or external apps (WhatsApp, Files).
  - Tap any file inside an archive to extract & immediately open it in another app via `FileProvider`.
  - Smart preview cache with automatic **200 MB LRU eviction** + manual **Clear Cache** in Settings.
- **Full Material You (Dynamic Color):** Adapts to the phone's wallpaper with system Dark/Light mode.

## Project Structure

```text
├── android/          # Android app (Kotlin + Jetpack Compose + Material 3)
├── rust-core/        # Rust archive engine (rpr_core, compiled via cargo-ndk)
├── tools/scripts/    # Helper PowerShell build scripts (build-rust, build-apk, build-all)
└── SPEC.md           # Full product & deep-module architecture specification
```

## Building from Source

Requires **Rust** (`aarch64-linux-android`, `x86_64-linux-android` + `cargo-ndk`), **Android SDK & NDK**, and **JDK 21**.

```powershell
# Build Rust native libraries (.so) and Android Debug APK
.\tools\scripts\build-all.ps1
```
