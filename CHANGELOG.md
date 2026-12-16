# Changelog

All notable changes to **RustyPhoneRar (RPR)** are documented in this file.

## [1.0.0] - 2026-12-16

### Added
- **Rust Core Engine (`rpr_core`):**
  - Read, extract, and verify `.rar`, `.zip`, `.7z`, `.tar`, `.tar.gz`, `.tar.bz2`, `.tar.xz`, `.tar.zst`, `.zst`, `.gz`, `.bz2`, `.xz`, `.apk`/`.xapk`/`.apks`, `.iso` (ISO-9660 + Joliet + Rock Ridge), and split volumes (`.001`, `.part1.rar`).
  - 100% lossless compression to `ZIP` (Smart Lossless), `7Z` (LZMA2), `TAR.ZST` (Zstandard), and `TAR.GZ` with optional AES-256 encryption.
  - Single-pass `SplittingWriter` for `.001`–`.NNN` split archives, automatic ZIP64 (>4 GB), adaptive 256 KB–2 MB I/O buffers + `posix_fadvise`, and parallel multi-core ZIP extraction (`rayon`).
  - **Self-Healing & Anti-Corrupt:** Atomic `.rprtmp` writes + `sync_all`, constant-memory striped Reed-Solomon + BLAKE3 `.rprrec` recovery records, Auto-Heal, ZIP Central Directory Salvage, and RAR Keep-Broken salvage.
  - In-place `.zip` editing (add, rename, delete), zero-temp-file text/code reader, and fast BLAKE3 file hasher.
- **Android UI (Kotlin + Jetpack Compose + Material 3):**
  - Home Dashboard (`Beranda`) + 3-Tab navigation (**Home** | **Archives (`Folders | List`)** | **Files**).
  - Quick-Zip Bottom Sheet from Gallery & Share Sheet (short `Compress` label + zero-copy URI resolution).
  - Progressive disclosure `Advanced ▾` (`Lanjutan ▾`) menus across Compress, Extract, and Settings.
  - Live Background Progress Foreground Service (`PARTIAL_WAKE_LOCK`, `%` progress + Cancel action + completion notification + in-app mini progress bar).
  - In-app Swipe Image Gallery, monospace Text/Code Viewer, Batch Extract Queue, Duplicate Archive Cleaner, and Biometric Password Vault (Android Keystore AES-256-GCM).
  - 5 curated themes (**Rusty Copper** default, **Material You**, **Midnight Ocean**, **Emerald Forest**, **Royal Violet**) and automatic EN/ID system localization.
  - Modern adaptive vector app icon with Material You monochrome layer.
- **CI/CD:** GitHub Actions workflow automatically running Rust stress tests, Android unit tests, NDK `.so` symbol verification, and APK builds on push to `main`.
