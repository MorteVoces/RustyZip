# Changelog

All notable changes to **RustyZip** are documented in this file.

## [1.2.0] - 2026-12-16

### Added
- **Global Parallel Search Inside All Archives (`rayon` + `memchr`):** Search for any filename across all `.zip`, `.rar`, `.7z`, `.tar`, `.tar.zst`, and `.iso` archives simultaneously in milliseconds from the Archives tab search bar (*Search inside archives* toggle).
- **Lossless EXIF/GPS Privacy Stripper & PNG Optimizer (`oxipng`):**
  - Pure-Rust lossless JPEG segment stripper (`APP1`/EXIF/GPS/XMP, `APP13`/IPTC, `COM`) with zero pixel re-encoding and PNG metadata chunk stripping.
  - Multi-core pure-Rust `oxipng` lossless PNG optimization (15–40% smaller PNGs), cleanly accessible under **Advanced (`Lanjutan ▾`)** in Compress, Quick-Zip, and Multi-Zip Batch sheets.
- **Secure File Shredder (`getrandom`):** Permanently overwrite sensitive files with cryptographically random bytes + `sync_all` + random filename obfuscation before unlinking. Available in the File Manager `⋮` menu, Delete confirmation dialog, and as an optional mode for *Delete source files after verified*.

### Performance
- **Memory-Mapped I/O (`memmap2`):** Instant `< 10 ms` random-access listing and single-entry extraction for large `.zip` and `.iso` archives (`>= 64 MB`) with minimal RAM usage.

## [1.1.0] - 2026-12-16

### Performance
- **Instant Tab Switching (< 16 ms / 60–120fps):** Eliminated all Main-Thread disk I/O (`file.list()`, `length()`, `lastModified()`) by pre-computing immutable `ArchiveItem` and `FileItem` models on `Dispatchers.IO` and preserving tab state across switches.
- **Ultra-Fast Storage Scanning (< 50 ms):** Added indexed `MediaStore.Files` SQLite queries for instant archive discovery and File Manager category filters with automatic filesystem fallback.

### Added
- **App Backup & Direct-Stream APK Installer:**
  - Backup installed Android apps (including modern **Split APKs**) to `.zip` or `.apks` in `< 1s` using zero-recompression `STORE` mode, with lazy-loaded icons (`LruCache`) and Search/Filter/Sort.
  - Install `.apk`, `.apks`, `.xapk`, and `.zip` archives containing APKs directly via zero-disk-extract 256 KB streaming into Android's `PackageInstaller.Session` API.
  - Added **Install from ZIP** quick action on the Home Dashboard.
- **Dedicated Categorized Settings Screen:** Full-screen Material 3 Settings organized into 5 clean categories (*Appearance*, *Compression & Storage*, *Tools & Security*, *Updates & Changelog*, *About RustyZip*).
- **In-App Changelog & Self-Updater:** View full version history right inside Settings and check/download/install new updates directly from GitHub Releases.
- **File Manager Quick Filters & Photo Thumbnails:** Single-line category filter bar (`All | Photos | Videos | APK | Docs`), lazy-loaded photo thumbnails (`LruCache`), and full-screen in-app swipe image gallery for local folders.
- **Multi-Zip Batch Builder:** Create multiple separate archives across different folders in one session (`[ Pack 1 ] [ Pack 2 ] [ + ]`), review/rename all packs in a confirmation sheet, and compress sequentially in the background.
- **Natural Android UX Polish:** Hierarchical Back navigation with 2-second double-back exit on Home, Gallery App Chooser popup (`Intent.createChooser`), quick `⋮` row action menus + File Details dialog, Pull-to-Refresh, haptic feedback, and interactive empty states.
- **Rebrand & Licensing:** Rebranded to **RustyZip** (`com.rustyzip.app`), added `THIRD_PARTY_LICENSES.md` with full UnRAR License & MIT/Apache-2.0 attribution, and configured R8 Signed Release builds with English GitHub Actions release summaries.

## [1.0.0] - 2026-12-16

### Added
- **Rust Core Engine (`rpr_core`):**
  - Read, extract, and verify `.rar`, `.zip`, `.7z`, `.tar`, `.tar.gz`/`.tgz`, `.tar.bz2`, `.tar.xz`, `.tar.zst`, `.zst`, `.gz`, `.bz2`, `.xz`, `.apk`/`.xapk`/`.apks`, `.iso` (ISO-9660 + Joliet + Rock Ridge), and split volumes (`.001`, `.part1.rar`).
  - 100% lossless compression to `ZIP` (Smart Lossless), `7Z` (LZMA2), `TAR.ZST` (Zstandard), and `TAR.GZ` with optional AES-256 encryption.
  - Single-pass `SplittingWriter`, automatic ZIP64 (>4 GB), adaptive 256 KB–2 MB I/O buffers + `posix_fadvise`, and parallel multi-core ZIP extraction (`rayon`).
  - **Self-Healing & Anti-Corrupt:** Atomic `.rprtmp` writes + `sync_all`, constant-memory striped Reed-Solomon + BLAKE3 `.rprrec` recovery records, Auto-Heal, ZIP Central Directory Salvage, and RAR Keep-Broken salvage.
  - In-place `.zip` editing (add, rename, delete), zero-temp-file text/code reader, and fast BLAKE3 file hasher.
- **Android Material 3 App:** Home Dashboard, 5 curated themes (**Rusty Copper** default, **Material You**, **Midnight Ocean**, **Emerald Forest**, **Royal Violet**), Quick-Zip Share Sheet, Progressive Disclosure `Advanced ▾`, Live Background Progress (`ForegroundService` + `PARTIAL_WAKE_LOCK`), Swipe Image Gallery & Text Viewer inside archives, Batch Extract Queue, Duplicate Archive Cleaner, Biometric Password Vault, and automatic EN/ID localization.
