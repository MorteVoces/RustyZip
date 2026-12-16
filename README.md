<div align="center">

<img src="docs/logo.svg" alt="RustyZip Logo" width="112" height="112" />

# RustyZip

**Blazing-fast, 100% lossless Android archive manager & self-healing compressor powered by Rust + Jetpack Compose.**

[![Build APK](https://github.com/MorteVoces/RustyZip/actions/workflows/build-apk.yml/badge.svg)](https://github.com/MorteVoces/RustyZip/actions/workflows/build-apk.yml)
[![License: MIT](https://img.shields.io/badge/License-MIT-C44D1B.svg)](LICENSE)
[![Rust](https://img.shields.io/badge/Core-Rust-orange.svg?logo=rust)](rust-core/)
[![Kotlin](https://img.shields.io/badge/UI-Jetpack%20Compose-7F52FF.svg?logo=kotlin)](android/)
[![Android](https://img.shields.io/badge/Android-8.0%2B%20(API%2026)-3DDC84.svg?logo=android)](android/)
[![Support](https://img.shields.io/badge/Support-SociaBuzz%20TRIBE-FF5E5B.svg?logo=heart)](https://sociabuzz.com/mortevoces/tribe)

[Features](#-features) · [Benchmarks](#-verified-benchmarks) · [Architecture](#-architecture) · [Download](#-download-apk) · [Build](#-building-from-source) · [Support](#-support-rustyzip) · [Contributing](CONTRIBUTING.md)

</div>

---

## Why RustyZip?

Most Android archive apps feel stuck in 2013—cluttered with ads, slow single-threaded Java loops, and clunky workflows when you just want to zip photos from Gallery or organize scattered `.rar`/`.zip` downloads.

**RustyZip** combines a **native Rust core engine** (`rpr_core`) with a **modern Material 3 / Jetpack Compose UI** designed around zero-clutter defaults and pro-grade power hidden cleanly under **Advanced (`Lanjutan ▾`)**.

| Capability | RustyZip | Traditional Android Archivers |
| --- | :---: | :---: |
| **100% Lossless Engine** (`ZIP`, `7Z`, `TAR.ZST`, `TAR.GZ`, `RAR`, `ISO`, `XAPK`) | ✅ | Partial |
| **Self-Healing Recovery** (Striped Reed-Solomon + BLAKE3) | ✅ Auto-Heal | Proprietary / None |
| **Quick-Zip from Gallery / Share Sheet** (Bottom Sheet + Zero-Copy) | ✅ 1-Tap | ❌ Multi-step |
| **Auto-Detect Archives** (`Folders \| List` + Batch Move & Extract Queue) | ✅ | ❌ Manual browse |
| **In-App Swipe Image Gallery & Text/Code Viewer** | ✅ | ❌ External only |
| **In-Place ZIP Editing** (Add, Rename, Delete without full re-extract) | ✅ | Partial |
| **Biometric Password Vault** (Android Keystore AES-256-GCM) | ✅ | ❌ |
| **Ads & Trackers** | **Zero** | Banner / Interstitial |

---

## ✨ Features

### Core Engine (`rust-core/`)
- **Wide Format Support:** Read, extract, and verify `.rar`, `.zip`, `.7z`, `.tar`, `.tar.gz`/`.tgz`, `.tar.bz2`, `.tar.xz`, `.tar.zst`/`.zst`, `.gz`, `.bz2`, `.xz`, `.apk`/`.xapk`/`.apks`, `.iso` (ISO-9660 + Joliet + Rock Ridge), and split volumes (`.001`, `.part1.rar`).
- **100% Lossless Smart Compression:** Compress to `ZIP` (**Smart Lossless** auto-stores already-compressed media like `.jpg`/`.mp4`/`.pdf` at full flash speed while compressing documents maximally), `7Z` (LZMA2 Ultra), `TAR.ZST` (Zstandard), and `TAR.GZ`, with optional **AES-256** encryption.
- **Anti-Corrupt & Self-Healing:**
  - **Atomic Writes (`.rprtmp` + `sync_all`):** Never leaves corrupted or half-written files on cancel, low storage, or power loss.
  - **Striped Reed-Solomon Recovery (`.rprrec`):** Constant-memory (`< 16 MB` RAM even on 10–100 GB archives) with BLAKE3 shard verification and automatic **Auto-Heal** restoration.
  - **ZIP Central Directory Salvage & RAR Keep-Broken:** Rescues intact entries even from damaged external archives without recovery records.
- **Built for Large Files (10–100 GB Ready):** Single-pass `SplittingWriter` (`.001`, `.002`, …), automatic **ZIP64**, adaptive 256 KB–2 MB buffers with `posix_fadvise`, and thermal-safe multi-core ZIP extraction (`rayon`).

### Modern Android Experience (`android/`)
- **Home Dashboard (`Beranda`) + 3-Tab Navigation:** Storage overview card, 2×2 Quick Actions, Recent Archives, plus dedicated **Archives (`Folders | List`)** and **File Manager** tabs.
- **Progressive Disclosure (`Advanced ▾`):** Clean 1-tap defaults on top; expand **Advanced** for Split Volume (`25 MB` / `100 MB` / `500 MB` / `2 GB` / Custom + Auto-Subfolder), Recovery %, Auto-Verify, Smart Extract, and Safe Auto-Delete.
- **Live Background Progress:** Foreground Service (`dataSync`) + `PARTIAL_WAKE_LOCK` with live percentage notification, **Cancel** action, completion notification, and non-blocking in-app mini progress bar.
- **In-App Preview & Editing:** Swipeable image gallery (`HorizontalPager`), instant monospace text/code viewer, in-place `.zip` editing, **Batch Extract Queue**, and **BLAKE3 Duplicate Archive Cleaner**.
- **5 Curated Themes & Auto Localization:** **Rusty Copper** (default), **Material You** (Dynamic Color), **Midnight Ocean**, **Emerald Forest**, and **Royal Violet** — automatically adapts to English & Indonesian system language.

---

## ⚡ Verified Benchmarks

Measured directly via `cargo test --release --test stress_tests` with **bit-for-bit SHA-256 verification** on every single file:

| Scenario | Throughput / Timing | Integrity |
| --- | --- | --- |
| **Small Mixed `< 5 MB`** (`ZIP`, `7Z`, `TAR.GZ`) | Compress `9–48 ms` · Extract `7–8 ms` | 100% SHA-256 |
| **60 MB Gallery Media** (`Smart Lossless`) | Compress **844.7 MB/s** · Extract **1,488.2 MB/s** | 100% SHA-256 |
| **1 GiB Streaming + Mid-Stream Cancel** | Compress **1,000.9 MB/s** · Extract **1,762.5 MB/s** | 100% SHA-256 + 0 temp residue |
| **Split Volume Single-Pass** (`.001`–`.004`) | Compress `57 ms` · Extract `17 ms` | 100% SHA-256 |
| **Reed-Solomon Auto-Heal** (`32 KB` corrupted) | Repaired & verified in **`39 ms`** | 100% SHA-256 restored |
| **ZIP Salvage** (truncated Central Directory) | Rescued all intact entries automatically | 100% SHA-256 |

---

## 🧱 Architecture

```mermaid
flowchart TB
    UI["Jetpack Compose UI (Material 3)<br/>HomeTab · ArchivesTab · FileManagerTab · ArchiveViewer · QuickZipActivity"]
    Runner["ArchiveJobRunner<br/>ForegroundService + PARTIAL_WAKE_LOCK + Live Progress"]
    Seam["ArchiveEngine Seam<br/>JniArchiveEngine (Prod) | FakeArchiveEngine (JVM Tests)"]
    Core["Rust Core Engine (librpr_core.so)<br/>SplittingWriter · Rayon Parallel ZIP · Striped Reed-Solomon + BLAKE3<br/>Zstd · 7z LZMA2 · UnRAR · Pure-Rust ISO-9660 · ZIP Salvage"]
    Modules["Android Core Modules<br/>StorageModule · CacheManager (LRU 200 MB) · PasswordVault (Keystore AES-GCM) · ExternalLauncher"]

    UI --> Runner
    UI --> Modules
    Runner --> Seam
    Seam --> Core
```

Read the full product & deep-module design docs in [SPEC.md](SPEC.md) and domain vocabulary in [GLOSSARY.md](GLOSSARY.md).

---

## 📥 Download APK

Every push to `main` automatically runs all Rust & Android tests and publishes a fresh APK via GitHub Actions:

1. Open the [**Actions**](https://github.com/MorteVoces/RustyZip/actions/workflows/build-apk.yml) tab (or [**Releases**](https://github.com/MorteVoces/RustyZip/releases) for tagged builds).
2. Select the latest green **Build RustyZip APK** run.
3. Download **`RustyZip-debug-apk`** from **Artifacts** and install on Android 8.0+ (`arm64-v8a` / `x86_64`).

---

## 🛠️ Building from Source

### Prerequisites
- **JDK 21**
- **Rust** (`stable`) with Android targets (`aarch64-linux-android`, `x86_64-linux-android`) + `cargo-ndk`
- **Android SDK** (API 35) & **Android NDK** (`28.2.13676358` or compatible)

### Build Commands
```powershell
# 1. Run Rust Core stress & recovery tests
cd rust-core
cargo test --no-default-features --release --test stress_tests -- --nocapture

# 2. Build Android native libraries (.so) & Debug APK (Windows PowerShell)
cd ..
.\tools\scripts\build-all.ps1
```

On Linux / macOS:
```bash
cd rust-core
cargo ndk -P 26 -t arm64-v8a -t x86_64 -o ../android/app/src/main/jniLibs build --release
cd ../android
./gradlew testDebugUnitTest assembleDebug
```

---

## ☕ Support RustyZip

**RustyZip** is completely free and open-source, with zero ads, zero trackers, and every feature unlocked for everyone. If RustyZip is useful to you and you'd like to support its development, you can leave a tip via **SociaBuzz TRIBE** (supports international PayPal & cards, as well as QRIS & local e-wallets):

<div align="center">
  <a href="https://sociabuzz.com/mortevoces/tribe">
    <img src="docs/donate-qr.svg" alt="Scan to support RustyZip on SociaBuzz TRIBE" width="180" height="180" />
  </a>
  <br />
  <a href="https://sociabuzz.com/mortevoces/tribe"><strong>Support on SociaBuzz TRIBE →</strong></a>
</div>

---

## 📄 License & Notices

- **RustyZip** is released under the [MIT License](LICENSE).
- Third-party components—including the **UnRAR License** (used strictly for `.rar` extraction, never for `.rar` compression)—are documented in [THIRD_PARTY_LICENSES.md](THIRD_PARTY_LICENSES.md).
- *RustyZip is an independent open-source project and is not affiliated with RARLAB / WinRAR.*
