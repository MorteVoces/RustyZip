<div align="center">

<img src="docs/logo.svg" alt="RustyZip Logo" width="112" height="112" />

# RustyZip

**Blazing-fast, 100% lossless archive manager, self-healing `.rzx` compressor, and encrypted PC ↔ Phone Link — for Android & Windows.**

[![Release](https://img.shields.io/github/v/release/MorteVoces/RustyZip?color=C44D1B&label=Release)](https://github.com/MorteVoces/RustyZip/releases/latest)
[![Build Release](https://github.com/MorteVoces/RustyZip/actions/workflows/build-apk.yml/badge.svg)](https://github.com/MorteVoces/RustyZip/actions/workflows/build-apk.yml)
[![License: MIT](https://img.shields.io/badge/License-MIT-C44D1B.svg)](LICENSE)
[![Rust](https://img.shields.io/badge/Core-Rust-orange.svg?logo=rust)](rust-core/)
[![Android](https://img.shields.io/badge/Android-8.0%2B-3DDC84.svg?logo=android)](android/)
[![Windows](https://img.shields.io/badge/Windows-10%20%7C%2011%20(Tauri%20v2)-0078D4.svg?logo=windows)](desktop/)
[![Support](https://img.shields.io/badge/Support-SociaBuzz%20TRIBE-FF5E5B.svg?logo=heart)](https://sociabuzz.com/mortevoces/tribe)

[Download](#-download) · [Why RustyZip?](#why-rustyzip) · [.rzx Format](#-the-rzx-format) · [Features](#-features) · [PC ↔ Phone Link](#-pc--phone-link--mirroring) · [Benchmarks](#-verified-benchmarks) · [Architecture](#-architecture) · [Build](#-building-from-source) · [Support](#-support-rustyzip)

</div>

---

## 📥 Download

Pre-built, signed releases for **Android** and **Windows** are published together on every version tag (`v*`):

| Platform | Package | Notes |
| --- | --- | --- |
| **Android 8.0+ (API 26)** | [`RustyZip-v*.apk`](https://github.com/MorteVoces/RustyZip/releases/latest) | Signed Release APK (R8 minified), `arm64-v8a` & `x86_64`, resumable in-app updater |
| **Windows 10 / 11 (x64)** | [`RustyZip-v*-windows-setup.exe`](https://github.com/MorteVoces/RustyZip/releases/latest) | Native NSIS Installer, silent resumable in-app updater |

👉 [**View Latest Release & Downloads**](https://github.com/MorteVoces/RustyZip/releases/latest) · [**Full Changelog**](CHANGELOG.md)

---

## Why RustyZip?

Most archive apps feel stuck in 2013—cluttered with ads, slow single-threaded loops, zero protection against corrupted downloads, and disconnected between phone and PC.

**RustyZip** shares one **native Rust core engine** (`rpr_core`) across **Android (Jetpack Compose / Material 3)** and **Windows Desktop (Tauri v2)**—giving you clean 1-tap defaults, pro-grade compression hidden neatly under **Advanced (`Lanjutan ▾`)**, and direct encrypted transfers between your devices with zero cloud dependency.

| Capability | RustyZip | Traditional Archivers |
| --- | :---: | :---: |
| **Cross-Platform Shared Rust Core** (Android + Windows Desktop) | ✅ | Separate / Legacy |
| **100% Lossless Engine** (`RZX`, `ZIP`, `7Z`, `TAR.ZST`, `TAR.GZ`, `RAR`, `ISO`, `XAPK`) | ✅ | Partial |
| **Exclusive `.rzx` Deduplication** (FastCDC + BLAKE3, up to 2.79× smaller) | ✅ | ❌ |
| **Self-Healing Recovery** (Striped Reed-Solomon `RZXR` / `.rprrec` + BLAKE3) | ✅ Auto-Heal | Proprietary / None |
| **Encrypted PC ↔ Phone Link + `scrcpy` Mirroring** (`XChaCha20-Poly1305`) | ✅ Built-in | ❌ |
| **In-App Android Gallery** (Zero 100/200 system picker limit, drag-to-select) | ✅ | ❌ |
| **App Backup & Direct-Stream APK/APKS/XAPK Installer** | ✅ | ❌ |
| **Privacy Suite** (Biometric Vault, EXIF/GPS Stripper, `oxipng`, Secure Shredder) | ✅ | ❌ |
| **Ads, Accounts & Trackers** | **Zero** | Banner / Interstitial |

---

## 🧬 The `.rzx` Format

**RustyZip Exclusive Archive (`.rzx` v1)** is engineered for modern backups, versioned folders, and large archives ([full specification → `docs/RZX-SPEC.md`](docs/RZX-SPEC.md)):

- **Streaming FastCDC + BLAKE3 Deduplication (`16 KB / 64 KB / 256 KB`):** Removes duplicate chunks across files and versions before compression — **up to 2.79× smaller** and **3.37×–36× faster** than `.zip`/`.7z` on versioned folders with zero-OOM streaming.
- **4 MB Solid Blocks + `< 50 ms` Random Access:** Compact Footer Index enables instant listing, in-app preview, and single-entry extraction without decompressing the entire archive.
- **Zero-Metadata-Leak Authenticated Encryption:** `Argon2id` (`32 MiB`, `t=3`, `p=2`, 16-byte CSPRNG salt) + in-place **`XChaCha20-Poly1305`** (`192-bit XNonce` + per-block AAD) encrypts both solid blocks and the entire file index — filenames, paths, and sizes remain invisible without the password.
- **Embedded Striped Reed-Solomon Self-Healing (`RZXR`):** Built-in corruption recovery inside the `.rzx` file itself (no external `.rprrec` sidecar needed).
- **Split Volumes & Verified Resume:** Supports byte-level split volumes (`.rzx.001`, `.rzx.002`, …) including full **Reed-Solomon repair across split parts**, plus BLAKE3-verified resume when an extraction is interrupted.

---

## ✨ Features

### Core Engine (`rust-core/`)
- **Wide Format Support:** Read, extract, and verify `.rzx`, `.rar` (incl. RAR5 & `.part1.rar`), `.zip`, `.7z`, `.tar`, `.tar.gz`/`.tgz`, `.tar.bz2`, `.tar.xz`, `.tar.zst`/`.zst`, `.gz`, `.bz2`, `.xz`, `.apk`/`.xapk`/`.apks`, `.iso` (ISO-9660 + Joliet + Rock Ridge), and split volumes (`.001`, `.rzx.001`).
- **100% Lossless Smart Compression:** Compress to `RZX`, `ZIP` (**Smart Lossless** auto-stores already-compressed media like `.jpg`/`.mp4`/`.pdf` at full flash speed while compressing documents maximally), `7Z` (LZMA2 Ultra), `TAR.ZST` (Zstandard), and `TAR.GZ`, with optional **AES-256** / **XChaCha20-Poly1305** encryption.
- **Anti-Corrupt & Self-Healing:** Atomic writes (`.rprtmp` + `sync_all`), constant-memory striped Reed-Solomon recovery (`RZXR` / `.rprrec`, `< 16 MB` RAM), **ZIP Central Directory Salvage**, and **RAR Keep-Broken**.
- **Built for Large Files (10–100 GB Ready):** Single-pass `SplittingWriter`, automatic **ZIP64**, memory-mapped I/O (`memmap2`, `< 10 ms` random-access on large `.zip`/`.iso`), adaptive buffers with `posix_fadvise`, and thermal-safe parallel ZIP extraction (`rayon`).
- **Global Parallel Archive Search:** Search filenames across all `.zip`, `.rar`, `.7z`, `.tar`, `.tar.zst`, `.rzx`, and `.iso` archives simultaneously (`rayon` + `memchr`).
- **Privacy & Media Optimization:** Pure-Rust **lossless EXIF/GPS/XMP/IPTC metadata stripper** (JPEG & PNG), multi-core **`oxipng`** lossless PNG optimizer (15–40% smaller), and **Secure File Shredder** (`getrandom` overwrite + `sync_all` + filename obfuscation).

### Android App (`android/` — Jetpack Compose & Material 3)
- **Instant 5-Tab Navigation (`< 16 ms` / 60–120 fps):** **Home (`Beranda`)**, **Archives (`Folders | List`)**, **Gallery**, **Computer (`Komputer`)**, and **File Manager** — backed by indexed `MediaStore` queries (`< 50 ms` scan) with zero main-thread disk I/O.
- **In-App Media Gallery:** Browse and select hundreds or thousands of photos & videos with **zero 100/200 system picker limit**, 4-column thumbnail grid (`LruCache`), `All / Photos / Videos` filters, album chips, **drag-to-select**, **long-press range selection**, and direct **Compress** / **Send PC** actions.
- **Quick-Zip & Multi-Zip Batch Builder:** Zip directly from the Android Share Sheet, or create multiple separate archives across different folders in one queued session.
- **In-App Preview & In-Place ZIP Editing:** Swipeable image gallery (`HorizontalPager`), instant monospace text/code viewer, in-place `.zip` editing (add, rename, delete), Batch Extract Queue, and BLAKE3 Duplicate Archive Cleaner.
- **App Backup & Direct-Stream APK Installer:** Back up installed apps (including **Split APKs**) to `.zip`/`.apks` in `< 1 s` (`STORE` mode), and install `.apk`, `.apks`, `.xapk`, or APK-containing `.zip` directly via zero-disk-extract streaming into `PackageInstaller.Session`.
- **Security, Updates & Personalization:** **Biometric Password Vault** (Android Keystore `AES-256-GCM`), resumable in-app updater with changelog viewer, **5 curated themes** (*Rusty Copper*, *Material You*, *Midnight Ocean*, *Emerald Forest*, *Royal Violet*), and automatic **English / Indonesian** localization.

### Windows Desktop (`desktop/` — Tauri v2 + React 19)
- **Native Modern Dark UI:** Lightweight 3-panel layout with **Rusty Copper** accent, 6-tab sidebar, visual Drive (`C:/D:/F:`) capacity bars, contextual right action inspector, zero white-flash startup, **single-instance window** with multi-file batch debounce, and Windows **taskbar progress** mirroring.
- **Drag & Drop Everywhere:** Drop files to compress/extract, or drop directly onto Phone Link cards / the persistent **Mini Phone Pill** in the sidebar to send straight to your phone.
- **1-Click Windows Explorer Integration (HKCU, zero UAC):** *"Compress with RustyZip"*, *"Extract with RustyZip"*, and *"Send to Phone (RustyZip)"*.
- **Built-In Toolkit:** Auto-Heal & Repair, Global Archive Search, BLAKE3 Duplicate Finder, Secure Shredder, and Convert to `.rzx`.
- **Resilient Background Jobs & Silent Updates:** Automatic Windows sleep prevention during active transfers/jobs, persistent multi-archive batch extract queue across restarts, cache cleanup controls, and seamless **silent resumable in-app updates**.

---

## 🔗 PC ↔ Phone Link & Mirroring

Transfer files and mirror your Android phone directly with **zero paid cloud**:

- **End-to-End Encrypted Protocol (`rust-core/src/link.rs`):** All transfers use **`XChaCha20-Poly1305`** over TCP (`512 KB` chunks, `SO_KEEPALIVE`, BLAKE3 pre-hashing).
- **Zero-Friction Pairing & Routing:** Live **camera QR scanner** on Android (with 6-digit PIN fallback), automatic Wi-Fi LAN discovery (`UDP 47822`), **USB Direct** (`127.0.0.1:47821`), Smart Auto-Route, and an **Auto-ON** Android receiver server.
- **Resumable & Background-Safe Transfers (`*.rprpart`):** Byte-level resume with up to 6 automatic retries & exponential backoff, wrapped in Android's `ForegroundService` (`PARTIAL_WAKE_LOCK` + `WifiLock`) so turning off the screen or switching apps (including on Xiaomi/HyperOS) won't kill transfers.
- **Remote Peek & 1-Tap Send:** Browse archives stored on your PC from your phone and pull **one single file** without downloading the whole archive, or share any photo/file from Android via **"Send to PC"**.
- **Phone Mirror & Remote Control (`scrcpy`):** Integrated on Windows Desktop with 1-click official `Genymobile/scrcpy` (Apache 2.0) auto-download (keeping the main installer tiny) and **4 Smart Mirror Modes**:

| Mode | What it does |
| --- | --- |
| **Mirror (USB)** | 60–120 FPS low-latency mirroring with automatic `adb reverse tcp:47821` USB Direct tunnel |
| **Auto Wi-Fi (`--tcpip`)** | Switches a USB-connected phone to wireless mirroring so you can unplug the cable |
| **Virtual Display (`--new-display`)** | Opens an independent virtual Android display (e.g. `1920x1080`) while keeping the physical screen free |
| **KB / Mouse Only (`-MK` / UHID)** | Control and type on your phone with your PC keyboard & mouse without streaming video |

Includes collapsible options for max resolution (`Native` / `1440p` / `1080p` / `720p`), FPS (`30` / `60` / `120`), audio (`Forward` / `Duplicate A13+` / `Off`), **turn phone screen off & stay awake (`-Sw`)**, always-on-top, and Android 11+ cable-free pairing (`adb pair` / `adb connect`).

---

## ⚡ Verified Benchmarks

Measured directly via `cargo test --no-default-features --release --test stress_tests` with **bit-for-bit SHA-256 verification** on every file:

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
    Android["Android App (Jetpack Compose / Material 3)<br/>Home · Archives · Gallery · Computer · File Manager · QuickZip · SendToPc"]
    Desktop["Windows Desktop (Tauri v2 + React 19)<br/>3-Panel UI · Explorer Integration · Toolkit · Phone Link · scrcpy Mirror"]
    Link["Encrypted PC ↔ Phone Link<br/>XChaCha20-Poly1305 · QR/PIN · LAN/USB Direct · *.rprpart Resume"]
    Core["Shared Rust Core Engine (rpr_core)<br/>RZX (FastCDC + BLAKE3 + Argon2id + RZXR) · SplittingWriter · memmap2<br/>Rayon Parallel ZIP/Search · Zstd · 7z LZMA2 · UnRAR · ISO-9660 · oxipng · Shredder"]

    Android -->|JNI| Core
    Desktop -->|Native Rust| Core
    Android <--> Link
    Desktop <--> Link
    Link --- Core
```

Read the technical docs in [docs/RZX-SPEC.md](docs/RZX-SPEC.md), [SPEC.md](SPEC.md), [GLOSSARY.md](GLOSSARY.md), and [SECURITY.md](SECURITY.md).

---

## 🛠️ Building from Source

### Prerequisites
- **Rust** (`stable`) — plus Android targets (`aarch64-linux-android`, `x86_64-linux-android`) & `cargo-ndk` for Android builds
- **JDK 21**, **Android SDK (API 35)** & **Android NDK (`28.2.13676358`+)** (for Android)
- **Node.js 20+** & **Windows MSVC Build Tools** (for Windows Desktop / Tauri v2)

### Run Rust Core Tests
```bash
cd rust-core
cargo test --no-default-features --release --test stress_tests -- --nocapture
```

### Build Android (Windows PowerShell)
```powershell
.\tools\scripts\build-all.ps1
```

### Build Android (Linux / macOS)
```bash
cd rust-core
cargo ndk -P 26 -t arm64-v8a -t x86_64 -o ../android/app/src/main/jniLibs build --release
cd ../android
./gradlew testDebugUnitTest assembleDebug
```

### Build Windows Desktop (Tauri v2)
```powershell
cd desktop
npm install
npm run tauri build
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
- Optional on-demand phone mirroring downloads official [**scrcpy**](https://github.com/Genymobile/scrcpy) (Apache-2.0).
- Third-party components—including the **UnRAR License** (used strictly for `.rar` extraction, never for `.rar` compression)—are documented in [THIRD_PARTY_LICENSES.md](THIRD_PARTY_LICENSES.md).
- *RustyZip is an independent open-source project and is not affiliated with RARLAB / WinRAR.*
