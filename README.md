<div align="center">

<img src="docs/logo.svg" alt="RustyZip Logo" width="112" height="112" />

# RustyZip

**Blazing-fast, 100% lossless archive manager, self-healing `.rzx` compressor, universal offline document reader, and zero-setup P2P PC ↔ Phone Link — for Android & Windows.**

[![Release](https://img.shields.io/github/v/release/MorteVoces/RustyZip?color=C44D1B&label=Release)](https://github.com/MorteVoces/RustyZip/releases/latest)
[![Build Release](https://github.com/MorteVoces/RustyZip/actions/workflows/build-apk.yml/badge.svg)](https://github.com/MorteVoces/RustyZip/actions/workflows/build-apk.yml)
[![License: MIT](https://img.shields.io/badge/License-MIT-C44D1B.svg)](LICENSE)
[![Rust](https://img.shields.io/badge/Core-Rust-orange.svg?logo=rust)](rust-core/)
[![Android](https://img.shields.io/badge/Android-8.0%2B-3DDC84.svg?logo=android)](android/)
[![Windows](https://img.shields.io/badge/Windows-10%20%7C%2011%20(Tauri%20v2)-0078D4.svg?logo=windows)](desktop/)
[![Support](https://img.shields.io/badge/Support-SociaBuzz%20TRIBE-FF5E5B.svg?logo=heart)](https://sociabuzz.com/mortevoces/tribe)

[Download](#-download) · [Why RustyZip?](#why-rustyzip) · [.rzx Format](#-the-rzx-format) · [PC ↔ Phone Link & P2P](#-pc--phone-link-p2p--remote-control) · [Document Reader](#-universal-document--pdf-reader) · [Features](#-features) · [Benchmarks](#-verified-benchmarks) · [Architecture](#-architecture) · [Build](#-building-from-source) · [Support](#-support-rustyzip)

</div>

---

## 📥 Download

Pre-built, signed releases for **Android** and **Windows** are published together on every version tag (`v*`):

| Platform | Package | Notes |
| --- | --- | --- |
| **Android 8.0+ (API 26)** | [`RustyZip-v*.apk`](https://github.com/MorteVoces/RustyZip/releases/latest) | Signed Release APK (R8 minified), `arm64-v8a` & `x86_64`, unified in-app updater (App + Artemis & RustDesk) |
| **Windows 10 / 11 (x64)** | [`RustyZip-v*-windows-setup.exe`](https://github.com/MorteVoces/RustyZip/releases/latest) | Native NSIS Installer, silent resumable updater + unified Add-on Manager |

👉 [**View Latest Release & Downloads**](https://github.com/MorteVoces/RustyZip/releases/latest) · [**Full Changelog**](CHANGELOG.md)

---

## Why RustyZip?

Most archive apps feel stuck in 2013—cluttered with ads, slow single-threaded loops, zero protection against corrupted downloads, and completely disconnected between phone and PC.

**RustyZip** shares one **native Rust core engine** (`rpr_core`) across **Android (Jetpack Compose / Material 3)** and **Windows Desktop (Tauri v2)**—combining pro-grade lossless archiving, an offline Office/PDF reader, and **zero-setup encrypted P2P PC ↔ Phone connectivity** that works over USB, Wi-Fi LAN, Tailscale, and **4G/5G Mobile Data** with zero paid cloud.

| Capability | RustyZip | Traditional Archivers |
| --- | :---: | :---: |
| **Cross-Platform Shared Rust Core** (Android + Windows Desktop) | ✅ | Separate / Legacy |
| **100% Lossless Engine** (`RZX`, `ZIP`, `7Z`, `TAR.ZST`, `TAR.GZ`, `RAR`, `ISO`, `XAPK`) | ✅ | Partial |
| **Exclusive `.rzx` Deduplication** (FastCDC + BLAKE3, up to 2.79× smaller) | ✅ | ❌ |
| **Self-Healing Recovery** (Striped Reed-Solomon `RZXR` / `.rprrec` + BLAKE3) | ✅ Auto-Heal | Proprietary / None |
| **True In-App P2P (`iroh 1.7` QUIC)** — Works Over 4G/5G Mobile Data, Zero VPN | ✅ Built-in | ❌ |
| **Remote PC File Explorer, Trackpad/KB Control, Phone Mode & `scrcpy` Mirror** | ✅ Built-in | ❌ |
| **Offline Office & HD PDF Reader + Stylus Markup** (`.pdf`, `.docx`, `.xlsx`, `.pptx`, `.md`) | ✅ Built-in | ❌ |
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
- **Split Volumes & Verified Resume:** Byte-level split volumes (`.rzx.001`, `.rzx.002`, …) including full **Reed-Solomon repair across split parts**, plus BLAKE3-verified resume when an extraction is interrupted.

---

## 🔗 PC ↔ Phone Link, P2P & Remote Control

Connect your Android phone and Windows PC directly with **zero paid cloud, zero port forwarding, and zero VPN setup**:

### True In-App P2P (`iroh 1.7` Pure-Rust QUIC) & Smart Auto-Route
- **Works Everywhere (4G/5G Mobile Data, External Wi-Fi, LAN & USB):** Pure-Rust `iroh 1.7` QUIC with persistent connection pooling, 0-RTT stream multiplexing (`< 50 ms` on 4G/5G), and 60s auto-idle shutdown (`0 KB` background quota & `0%` battery when idle).
- **Double-Lock Security:** Permanent deterministic Ed25519 `p2pNodeId` (rotates on PIN/Key reset), exclusive ALPN `rustyzip/link/1`, QUIC TLS 1.3, and end-to-end **`XChaCha20-Poly1305`** encryption.
- **Smart Parallel Multi-Route Auto-Switch:** Automatically picks the fastest verified route — **USB Direct (`47823`) > Wi-Fi LAN (`UDP 47822`) > Tailscale *(if active)* > Built-in P2P (`iroh`)** — with live Camera QR pairing, Auto-ON Android receiver, and precision offline diagnostics.
- **Resumable & Background-Safe Transfers (`*.rprpart`):** Byte-level resume with auto-retry & backoff, backed by Android `ForegroundService` (`PARTIAL_WAKE_LOCK` + `WifiLock`) so turning off the screen (including Xiaomi/HyperOS) won't drop transfers.

### Remote PC File Explorer, Built-in Control PC & Phone Desktop Mode
- **Browse PC Files from Android (`Computer → Browse PC Files`):** Lazily browse `C:\`, `D:\`, `F:\` and shortcuts (`< 30 ms`), multi-select **Resumable Download**, **Upload Here**, **Peek Inside** PC archives to pull 1 file, **Remote Compress** using PC CPU/SSD, and **Open on PC (`Buka di PC`)** via native Win32 `ShellExecuteW`.
- **Built-in Android → Windows `Control PC`:** Full-screen encrypted Trackpad & Keyboard (`RemoteInput` over `XChaCha20-Poly1305` → native Win32 `SendInput`) with 1/2-finger gestures, haptics, inline Unicode typing, media controls, Windows shortcut strip (`Win`, `Alt+Tab`, `Copy`/`Paste`, arrows), and 1-tap **Live Screen** launcher (**Artemis** default / Moonlight / RustDesk).
- **Seamless Phone Desktop Mode (`Phone Mode` ↔ `Desktop Mode`):** 100% native Rust Win32 display switcher (`< 15 ms`, auto highest refresh rate, `CDS_TEST` black-screen guard, 3-layer crash-proof auto-restore) plus **Safe Remote PC Power Controls** (graceful Shutdown / Restart PC — Smart Plug friendly).
- **Windows Remote Hub & Unified Add-on Manager:** 1-click **Remote Hub Master Switch** (`ON` / `Partial` / `OFF`) in Phone Link & System Tray, in-app 4-digit PIN pairing & **1-Click GPU Optimize** (NVENC/AMF/QuickSync), plus on-demand resumable install/update/uninstall for **Apollo** (default GPU host, Virtual Display 20:9 + Clipboard Sync) / **Sunshine**, **`scrcpy`**, **Deskflow** (KVM), **RustDesk**, and **Tailscale**.

### Phone Mirror & Remote Control on Windows (`scrcpy`)
1-click official `Genymobile/scrcpy` auto-download with **4 Smart Mirror Modes**, resolution/FPS/audio options, **turn phone screen off & stay awake (`-Sw`)**, and Android 11+ wireless pairing:

| Mode | What it does |
| --- | --- |
| **Mirror (USB)** | 60–120 FPS low-latency mirroring with automatic `adb reverse` USB Direct tunnel |
| **Auto Wi-Fi (`--tcpip`)** | Switches a USB-connected phone to wireless mirroring so you can unplug the cable |
| **Virtual Display (`--new-display`)** | Opens an independent virtual Android display (e.g. `1920×1080`) while keeping the physical screen free |
| **KB / Mouse Only (`-MK` / UHID)** | Control and type on your phone with your PC keyboard & mouse without streaming video |

---

## 📄 Universal Document & PDF Reader

Read documents instantly and offline—from local storage, **directly inside archives without manual extraction**, from **Remote PC Files**, or via **"Open with RustyZip"** (WhatsApp, Telegram, Chrome):

- **Pure-Rust Office & Markdown Parser (`doc_reader.rs` + `calamine`):** Instant `< 50 ms` offline rendering for **`.docx`** (headings, bullets, bordered tables), **`.xlsx` / `.xls` / `.xlsm` / `.xlsb` / `.ods` / `.csv` / `.tsv`** (multi-sheet tabs + spreadsheet grids), **`.pptx`** (slide cards), and **`.md`** (rendered Markdown + text search & copy).
- **Ultra-Fast HD PDF Reader & Stylus Markup (Android):** Zero-copy `ContentUri` open (`< 50 ms` even for 100–200 MB+ PDFs), continuous **`1×–8×` pinch-to-zoom** with viewport tile vector re-rendering (razor-sharp text & CAD lines, `< 4 MB` RAM), **Smart Night Mode**, auto-resume last page, Jump-to-Page, plus **Pen (pressure-sensitive), Highlighter, Laser Pointer, Eraser, Stylus Palm Rejection**, and **Export Annotated Copy** (`*_annotated.pdf`).
- **Native WebView2 PDF Viewer (Windows Desktop):** Embedded Edge PDF rendering for local and archived `.pdf` files with zoom, `Ctrl+F` search, and print.

---

## ✨ Features

### Core Engine (`rust-core/`)
- **Wide Format Support:** Read, extract, and verify `.rzx`, `.rar` (incl. RAR5 & `.part1.rar`), `.zip`, `.7z`, `.tar`, `.tar.gz`/`.tgz`, `.tar.bz2`, `.tar.xz`, `.tar.zst`/`.zst`, `.gz`, `.bz2`, `.xz`, `.apk`/`.xapk`/`.apks`, `.iso` (ISO-9660 + Joliet + Rock Ridge), and split volumes (`.001`, `.rzx.001`).
- **100% Lossless Smart Compression:** Compress to `RZX`, `ZIP` (**Smart Lossless** auto-stores already-compressed media like `.jpg`/`.mp4`/`.pdf` at full flash speed), `7Z` (LZMA2 Ultra), `TAR.ZST` (Zstandard), and `TAR.GZ`, with optional **AES-256** / **XChaCha20-Poly1305** encryption.
- **Anti-Corrupt & Large Files (10–100 GB Ready):** Atomic writes (`.rprtmp` + `sync_all`), constant-memory striped Reed-Solomon (`RZXR` / `.rprrec`, `< 16 MB` RAM), **ZIP Central Directory Salvage**, **RAR Keep-Broken**, single-pass `SplittingWriter`, automatic **ZIP64**, memory-mapped I/O (`memmap2`), and parallel multi-core ZIP extraction (`rayon`).
- **Global Parallel Search & Privacy Tools:** Search filenames across all archives simultaneously (`rayon` + `memchr`), pure-Rust **lossless EXIF/GPS/XMP/IPTC stripper** (JPEG & PNG), multi-core **`oxipng`** lossless PNG optimizer (15–40% smaller), and **Secure File Shredder** (`getrandom` overwrite + `sync_all` + filename obfuscation).

### Android App (`android/` — Jetpack Compose & Material 3)
- **Instant 5-Tab Navigation (`< 16 ms` / 60–120 fps):** **Home (`Beranda`)**, **Archives (`Folders | List`)**, **Gallery**, **Computer (`Komputer`)**, and **File Manager** — backed by indexed `MediaStore` queries (`< 50 ms` scan) with zero main-thread disk I/O.
- **In-App Media Gallery:** Select hundreds or thousands of photos & videos with **zero 100/200 system picker limit**, 4-column thumbnail grid (`LruCache`), `All / Photos / Videos` filters, album chips, **drag-to-select**, **long-press range selection**, and direct **Compress** / **Send PC** actions.
- **Quick-Zip, Multi-Zip Batch & In-Place ZIP Editing:** Zip from Android Share Sheet, queue multiple packs across folders, edit `.zip` files in-place, run Batch Extract Queues, and clean duplicates via BLAKE3.
- **App Backup & Direct-Stream APK Installer:** Back up installed apps (including **Split APKs**) to `.zip`/`.apks` in `< 1 s`, and install `.apk`/`.apks`/`.xapk`/`.zip` directly via zero-disk-extract streaming into `PackageInstaller.Session`.
- **Security, Unified Updater & Personalization:** **Biometric Password Vault** (Android Keystore `AES-256-GCM`), **Unified Check for Updates** (RustyZip + Artemis & RustDesk), **Surface Modes (`System` / `Light` / `Dark` / `AMOLED Black`)**, **8 Curated Accent Palettes**, collapsible Settings accordions, and automatic **English / Indonesian** localization.

### Windows Desktop (`desktop/` — Tauri v2 + React 19)
- **Native Modern UI:** Frameless custom title bar, **Surface Modes (`Dark` / `Light` / `Translucent` Windows 11 Mica/Acrylic)**, **8 Curated Accent Palettes**, **`Ctrl+K` Command Palette**, 3-panel layout with visual Drive capacity bars, single-instance window with multi-file batch debounce, and Windows **taskbar progress** mirroring.
- **Drag & Drop + Windows Explorer Integration (HKCU, zero UAC):** *"Compress with RustyZip"*, *"Extract Here (RustyZip)"*, *"Extract with RustyZip"*, and *"Send to Phone (RustyZip)"*, plus **Delete source files after verified (+ Secure Shred)** in Compress.
- **Built-In Toolkit:** Auto-Heal & Repair, Global Archive Search, BLAKE3 Duplicate Finder, Secure Shredder, and Convert to `.rzx`.
- **System Tray, Resilience & Unified Updates:** Minimize to System Tray, Start with Windows (HKCU, zero UAC), automatic sleep prevention during active jobs, persistent batch extract queue, and **Unified Check for Updates** (silent resumable app update + 1-click **Update All Add-ons**).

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
    Android["Android App (Jetpack Compose / Material 3)<br/>Home · Archives · Gallery · Computer · File Manager · Control PC · PDF/Office Reader"]
    Desktop["Windows Desktop (Tauri v2 + React 19)<br/>Mica/Dark/Light UI · Ctrl+K · Remote Hub · Add-on Manager · scrcpy · Toolkit"]
    Link["Unified LinkStream (PC ↔ Phone)<br/>iroh 1.7 QUIC P2P (4G/5G) · LAN/USB Direct · Tailscale · XChaCha20-Poly1305"]
    Core["Shared Rust Core Engine (rpr_core)<br/>RZX (FastCDC + BLAKE3 + Argon2id + RZXR) · doc_reader (calamine) · Win32 Display/Input<br/>SplittingWriter · memmap2 · Rayon ZIP/Search · Zstd · 7z · UnRAR · ISO-9660 · oxipng · Shredder"]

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
- Optional on-demand add-ons are downloaded directly from their official open-source GitHub Releases: [**scrcpy**](https://github.com/Genymobile/scrcpy) (Apache-2.0), [**Apollo**](https://github.com/ClassicOldSong/Apollo) / [**Sunshine**](https://github.com/SunshineStream/Sunshine) (GPL-3.0), [**Deskflow**](https://github.com/deskflow/deskflow) (GPL-2.0), [**RustDesk**](https://github.com/rustdesk/rustdesk) (AGPL-3.0), and [**Tailscale**](https://tailscale.com/).
- Third-party components—including the **UnRAR License** (used strictly for `.rar` extraction, never for `.rar` compression)—are documented in [THIRD_PARTY_LICENSES.md](THIRD_PARTY_LICENSES.md).
- *RustyZip is an independent open-source project and is not affiliated with RARLAB / WinRAR.*
