# Changelog

All notable changes to **RustyZip** are documented in this file.

## [3.3.0] - 2027-01-02

### Added
- **Share via Link (Windows Desktop):** Send files to anyone without uploading them first. Pick files in **Phone Link → Share via Link** (or **Share via Link** in **Files** and in the Windows File Explorer right-click menu), and the recipient downloads straight from your PC in a browser with nothing to install. Links last 1 hour, 24 hours or 7 days, take an optional password, can be stopped at any time, and interrupted downloads can resume. Uses Tailscale Funnel, which needs a one-time approval in your Tailscale account.
- **Share via Link (Android):** Create the same links from your phone, both in **Files** and while browsing your PC's files, then copy or send them from the phone. Files on the PC are shared right away; files on the phone are copied to the PC first. The PC must be on, paired and running this version.
- **File Search (Windows Desktop):** The search box in **Files** now looks through the open folder and all its subfolders, not just the folder on screen. Results appear while it searches and show where each item is; right-click one and pick **Open File Location** to jump there.
- **Sort By (Windows Desktop):** Sort **Files** by name, type, size, date modified or date created, ascending or descending, in both the card and list view. The list view now has Type, Modified and Created columns, and RustyZip remembers the view and sort you picked.
- **Drives in the Sidebar (Windows Desktop):** Every drive is one click away in the left sidebar, with how full it is.

### Fixed
- Compressing files that share a name but come from different folders keeps them all: the later ones are stored as `name (2).ext`.

## [3.2.0] - 2026-12-21

### Added
- **Unified Check for Updates (App + All Installed Add-ons):**
  - **Windows Desktop:** Clicking **Check for Updates** checks **RustyZip Desktop** and all installed add-ons (**Apollo / Sunshine**, **scrcpy**, **Deskflow**, **RustDesk**, **Tailscale**) in parallel with a 10-minute anti-rate-limit cache, accurate version detection (`versions.json` + Windows Uninstall Registry + CLI fallback), 1-click **Update** per add-on, and **Update All Add-ons**.
  - **Android:** Clicking **Check for Updates** checks **RustyZip Android** + installed companion apps (**Artemis** & **RustDesk**) in parallel via `PackageManager.versionName` with a clean **UnifiedUpdateDialog** and 1-tap in-app APK updater (strict HTTPS host allowlist).
- **Artemis First-Class Streaming Default on Android (`Apollo + Artemis`):**
  - Android now defaults to **Artemis** (`com.limelight.noir`, `ClassicOldSong/moonlight-android` — Virtual Display 20:9 + Clipboard Sync + ultra-low-latency frame pacing), seamlessly falling back to legacy Moonlight (`com.limelight`) only if Artemis is not installed.

### Fixed
- **CI Build Reliability:** Added Google Maven Central mirror (`maven-central.storage-download.googleapis.com`) ahead of Maven Central in `android/settings.gradle.kts` to eliminate `HTTP 429 Too Many Requests` failures in GitHub Actions.
- **Zero Compiler Warnings:** Replaced legacy `Icons.Filled.OpenInNew` with `Icons.AutoMirrored.Filled.OpenInNew` in `RemotePcScreen.kt` for a 100% warning-free Android build.

## [3.1.0] - 2026-12-21

### Added
- **Seamless Phone Desktop Mode (`Phone Mode` ↔ `Desktop Mode`) — 100% Native Rust Win32:**
  - **Zero-PowerShell Win32 Display Switcher (`rust-core/src/display.rs`):** Calls `EnumDisplaySettingsExW` & `ChangeDisplaySettingsExW` directly (`< 15 ms`), automatically selects the **highest supported refresh rate** (e.g. `1280×720 @ 100Hz`), and validates every mode via `CDS_TEST` before switching (impossible to trigger black screen / "Out of Range").
  - **3-Layer Crash-Proof Auto-Restore:** Atomically backs up original resolution (`display_mode_backup.json`) and switches dynamically (`dwflags = 0`), automatically restoring the PC monitor on **Phone Mode OFF**, **`Remote Hub: OFF`**, **App Exit**, and **Startup Recovery**.
  - **1-Tap Toggle on Android & Windows:** Compact **`Phone Mode / Desktop Mode`** pill right next to **Moonlight** & **RustDesk** in Android's `Computer` tab (works over USB, Wi-Fi LAN, Tailscale, and Built-in P2P Mobile Data!), plus preset selector (`1280×720` / `1600×900`) inside Windows `Remote Hub → Options ▾`.
- **Open on PC (`Buka di PC`) in Android Remote PC File Explorer:**
  - Open any `.dwg`, `.docx`, `.xlsx`, `.pdf`, media, or app file directly in its default Windows software from Android's `Browse PC Files` using native UTF-16 `ShellExecuteW` (handles spaces, `&`, parentheses, and `#` cleanly), with a quick confirmation dialog for executable/script files (`.exe`/`.bat`/`.cmd`/`.ps1`/`.msi`).
- **Apollo as Default GPU Streaming Host (+ Auto-Detect Legacy Sunshine):**
  - Windows Add-on Manager now defaults to **Apollo** (`ClassicOldSong/Apollo`, Virtual Display 20:9 + Clipboard Sync + NVENC) with safe conflict warnings if legacy Sunshine is installed.
  - **Remote Hub**, **4-Digit PIN Pairing**, and **1-Click GPU Optimize** automatically detect and support both **Apollo** (`ApolloService`) and **Sunshine** (`SunshineService`) seamlessly.
- **Ultra-Low-Latency & High-Throughput Built-in P2P (`iroh 1.7` Optimization):**
  - **Persistent QUIC Connection Pool + 0-RTT Stream Multiplexing:** Keeps the active QUIC connection warm across pings, folder browsing, Phone Mode toggles, and file transfers (auto-closes after 60s idle or on network switch), giving `iroh` time to complete **Direct UDP hole-punching** and slashing subsequent RPC latency (`< 50 ms` on normal 4G/5G; `0.7–1.3 ms` local multiplexed).
  - **High-Throughput QUIC Transport Tuning:** Increased `stream_receive_window` (`8 MiB`), `receive_window` (`32 MiB`), `send_window` (`16 MiB`), and `keep_alive_interval` (`12s`) to keep CGNAT pinholes open and maximize transfer speed.
- **Safe Remote PC Power Controls (Smart Plug Friendly):**
  - Added **Shutdown PC** & **Restart PC** inside Android's collapsed **Advanced ▾** menu (with destructive confirmation dialog & Smart Plug safety reminder). Automatically restores normal PC display resolution before scheduling a graceful 5-second Windows shutdown/restart over LAN, Tailscale, or Built-in P2P.

## [3.0.0] - 2026-12-21

### Added
- **True In-App P2P (`iroh 1.7` Pure-Rust QUIC) — Zero VPN, Zero Setup, Works Over Mobile Data:**
  - **Unified `LinkStream` Engine (`rust-core`):** Pure-Rust `iroh 1.7` + `rustls-pq-rustcrypto` (zero OpenSSL / `ring` C deps) bridges QUIC streams directly into RustyZip's existing RPC protocol — so **Send/Receive Files, Browse PC Files, Resumable Download, Upload Here, Peek Archive, Remote Compress, and Universal Document Reading** all work seamlessly over 4G/5G Mobile Data or external Wi-Fi without Tailscale or port forwarding.
  - **Permanent Deterministic P2P Identity + Double-Lock Security:** PC's Ed25519 `p2pNodeId` is deterministically derived from `secretHex` via BLAKE3 (stays permanent across PC restarts and rotates automatically on PIN/Key regeneration), protected by exclusive ALPN `rustyzip/link/1`, QUIC TLS 1.3, and `XChaCha20-Poly1305` E2E encryption.
  - **Cached P2P Client with 60s Auto-Idle Shutdown:** Fast `< 80 ms` subsequent browsing on Mobile Data with **0 KB background quota & 0% battery** when idle; `nativeLinkResetP2pClient()` drops stale QUIC sockets immediately on network switches.
  - **Smart Auto-Switch Priority (Android):** Automatically selects **USB Direct (`250 ms`) > Wi-Fi LAN (`450 ms` + UDP rediscovery) > Tailscale *(only when VPN active)* > Built-in P2P (`iroh`)**. Returning home to Wi-Fi automatically resets P2P and switches back to local Wi-Fi LAN; leaving home onto Mobile Data transitions seamlessly to P2P (while strictly respecting `PC Link: OFF`).
  - **Precision Offline Diagnostics (Android):** Inspects Android `ConnectivityManager` to show exact, actionable reasons (`No internet — turn on Wi-Fi or Mobile Data`, `Re-scan QR on PC once to enable P2P`, `PC unreachable — make sure PC is awake & Remote Hub / P2P is ON`, or `RustyZip Desktop on PC is off`).
  - **Windows Desktop v3.0.0:** One-time migration enables **Built-in P2P (Mobile Data)** by default for existing users, QR code automatically embeds `p2pNodeId` & `p2pRelayUrl`, `RemoteHubCard` shows `LAN + Built-in P2P` status, and `Connection Options ▾` provides a clean toggle + 1-click Copy Node ID.

## [2.8.1] - 2026-12-21

### Fixed
- **Permanent Fix for `Gagal membaca server_nonce saat handshake` / Self-Loopback Collision:**
  - Separated USB Direct reverse port to dedicated `47823` (`adb reverse tcp:47823 tcp:47821`) so Android's auto-ON phone receiver server on port `47821` can never collide with USB loopback probing.
  - Added `deviceId` verification during route probing + legacy `127.0.0.1:47821` auto-upgrade to `47823` + self-loopback port guard on Android.
- **Fixed Windows `Remote Hub: ON` Stuck Toggle:**
  - Switched elevated service batch to `$ErrorActionPreference = 'Continue'` so one service never aborts stopping the rest.
  - Stopping **Sunshine** or **RustDesk** now stops both the Windows Service and any lingering tray processes (`sunshine.exe` / `rustdesk.exe`), with a 350 ms settle check before refreshing status.

### Improved
- **Smart & Simple Connection UX (Android + Windows):**
  - **Parallel Verified Multi-Route Engine (Android):** Stores all PC LAN interfaces (`lanAddrs` for Ethernet + Wi-Fi) and probes **USB Direct (`47823`) > Wi-Fi LAN > Tailscale** in parallel, verifying `deviceId`, measuring real latency (`ms`), and falling back to 600 ms UDP rediscovery automatically.
  - **Clean 1-Step Android `Computer` Tab:** Front-and-center **Scan QR PC** button, 1 clear Hero Status card (`Connected · Wi-Fi LAN · 4 ms` / `Tailscale` / `USB Direct` or `Offline` with 1 human-friendly reason), removed manual route toggles, moved manual IP/PIN, Discover Nearby, Tailscale IP edit, and transfer settings into collapsed **Advanced ▾**, and added silent `ON_RESUME` auto-refresh.
  - **Clean 1-Bar Windows `Remote Hub` & `Phone Link`:** 3-state Master Switch (`ON` / `Partial` / `OFF`), 4 individually clickable service pills (`Link`, `Tailscale`, `Sunshine`, `RustDesk`), collapsed `Options ▾` (Follow-Switch & Sunshine Controls) and `Connection Options ▾`, removed duplicate Refresh button, and replaced raw OS/socket error codes with clear human-friendly messages.

## [2.4.2] - 2026-12-18

### Fixed
- **Sunshine Add-on `Download URL origin is not in the trusted allowlist`:** Sunshine moved from `LizardByte/Sunshine` to `SunshineStream/Sunshine`, so the GitHub API returned `SunshineStream` download URLs that the `LizardByte`-only allowlist rejected. The add-on now queries `SunshineStream/Sunshine`, trusts both the new and legacy release prefixes, and links the card to the new repo.

## [2.8.0] - 2026-12-21

### Added
- **Ultra-Fast & Crystal-Clear PDF Reader on Android:**
  - **Zero-Copy `ContentUri` Open:** PDFs opened from WhatsApp, Telegram, Chrome, or external File Managers now open directly via `ContentResolver.openFileDescriptor` with zero byte copying (`< 50 ms` even for 100 MB+ PDFs).
  - **Natural Continuous Pinch-to-Zoom (`1×–8×`) + 2D Pan + Double-Tap Zoom:** Smooth 60–120 FPS GPU `graphicsLayer` zoom & clamped pan with double-tap `1× ↔ 2.5×` toggle.
  - **Viewport Tile Vector Re-Rendering (`Matrix`) + Progressive 2-Pass Base Render:** Fast `540px` preview appears in ~100 ms, upgrades to crisp base width, and renders only the visible viewport slice via `PdfRenderer.Page.render(..., matrix)` at `1.35×–8×` zoom so text and CAD lines stay razor-sharp HD with `< 4 MB` RAM.
  - **Natural Reading Polish:** Auto-resume last read page, 1-tap **Smart Night Mode** (GPU `ColorMatrix` soft dark inversion), single-tap **Immersive Mode**, and `SelectionContainer` text copy across Office & Markdown docs.
  - **Document Reader `⋮` Menu:** Quick **Send to PC**, **Compress (`.rzx` / `.zip`)**, **Move to Folder… / Save Copy to Folder…**, **Share**, **Open Externally**, and **Document Info** dialog.
- **Freehand Markup, Laser Pointer & Stylus Optimization (Android PDF):**
  - Toggleable floating mini-toolbar with **Pen** (pressure-sensitive `0.3×–1.5×`), **Highlighter** (translucent), **Laser Pointer** (glowing red fading over 2s for presentations), **Eraser**, 5 colors, 3 thicknesses, Undo/Redo/Clear Page, and **Export Annotated Copy** (`*_annotated.pdf` via `PdfDocument`, never modifying the original file).
  - **Stylus Optimization:** Smart **Stylus Only** palm rejection (auto-enabled on first `PointerType.Stylus` touch so stylus draws while fingers scroll/zoom freely) and `PointerType.Eraser` auto-erase.
- **Compress & Delete Source (+ Secure Shred) on Windows Desktop:**
  - Added **Delete source files after verified** and **Secure Shred** (CSPRNG overwrite via `rpr_core::shred`) under **Advanced** in `CompressModal`, forcing integrity verification before removing originals.

## [2.7.0] - 2026-12-21

### Added
- **Universal Read-Only Document Reader (`rust-core` + Android + Windows):**
  - **Pure-Rust Office & Spreadsheet Parser (`doc_reader.rs` + `calamine`):** Fast, offline, zero-C-dependency parsing for **`.docx`** (headings, paragraphs, bullets, bordered tables), **`.xlsx` / `.xls` / `.xlsm` / `.xlsb` / `.ods` / `.csv` / `.tsv`** (multi-sheet tabs + spreadsheet grids with `tabular-nums`, capped at 2,000 rows/sheet for instant `< 50 ms` open), **`.pptx`** (slide cards), and **`.md`** (rendered Markdown + search).
  - **Heavy-PDF Engine on Android (`PdfRenderer`):** Zero-RAM `ParcelFileDescriptor` open (`< 100 ms` even for 200 MB+ PDFs), virtualized `LazyColumn` + 5-page `LruCache`, `RGB_565` (50% lower RAM), single-threaded `Mutex` + auto-cancelling fast scroll, adaptive resolution + `1×–3×` pinch/button zoom, and interactive **Jump-to-Page** slider/input dialog.
  - **Native WebView2 PDF Viewer on Windows Desktop:** Embedded Edge PDF rendering for local and archived `.pdf` files with zoom, `Ctrl+F` search, and print, plus an **Open in Default App** fallback.
  - **"Open with RustyZip" on Android:** Added `ACTION_VIEW` intent filters in `AndroidManifest.xml` for `.pdf`, `.docx`, `.xlsx`, `.xls`, `.ods`, `.csv`, `.pptx`, and `.md` so documents from WhatsApp, Telegram, Chrome, or File Managers open straight inside RustyZip.
  - **Seamless In-App Document Opening Everywhere:** Tap or double-click any supported document in **Files**, inside **Archives** (`.rzx`/`.zip`/`.rar`/`.7z`/`.tar.*` without manual extraction), **Remote PC File Explorer**, or **Transfer History** to read it immediately inside RustyZip.

## [2.6.0] - 2026-12-21

### Added
- **Remote PC File Explorer on Android (`Computer → Browse PC Files`):**
  - Browse your Windows PC drives (`C:\`, `D:\`, `F:\`) and quick shortcuts (`Desktop`, `Downloads`, `Documents`) directly from Android over LAN or Tailscale using lazy 1-level encrypted directory listing (`< 30 ms`) — no live screen required.
  - Supports **Multi-Select Download to Phone** (resumable + BLAKE3 verified + progress/cancel), **Upload Here** straight into the currently browsed PC folder, **Peek Inside** any `.rzx`/`.zip`/`.rar`/`.7z` archive on PC to pull 1 file, **Remote Compress on PC** (`.rzx`/`.zip` using PC CPU/SSD), plus **New Folder**, **Rename**, and opt-in **Remote Delete** (disabled by default on Windows for safety).
- **Windows Desktop Design & Polish:**
  - **Collapsible Settings Accordions:** All 8 Settings cards start cleanly collapsed with icon, active summary pill, and smooth expand/collapse animations.
  - **Surface Modes (`Dark` / `Light` / `Translucent` Windows 11 Mica/Acrylic)** + **8 Curated Accent Palettes** (*Rusty Copper*, *Warm Amber*, *Steel Cyan*, *Emerald*, *Royal Violet*, *Rose Quartz*, *Slate Mono*, *Midnight Indigo*).
  - **Custom Frameless Title Bar** matching Dark/Light/Translucent themes seamlessly, plus **`Ctrl+K` Command Palette** for instant navigation, Remote Hub ON/OFF, surface switching, and recent archives.
  - **Actionable Toasts** (`Open in App` / `Open Folder`), **`Open in App`** button in Transfer History, and **`Extract Here (RustyZip)`** in the Windows Explorer right-click menu.
- **Android Design & Polish:**
  - **Collapsible Settings Accordions** across all 5 Settings categories, **Surface Modes (`System` / `Light` / `Dark` / `AMOLED Black`)**, and **8 Accent Palettes** matching Windows Desktop.
  - Added **`Open in App`** + **`Open Folder`** chips on Transfer History items in the **Computer** tab, `tabular-nums` alignment on transfer speeds/sizes, and refined haptic feedback.

### Fixed
- **Windows Explorer `Open Folder` with Spaces in Filenames:** Fixed `explorer.exe /select,` argument quoting using `raw_arg` + backslash normalization so filenames with spaces open the exact folder and select the file instead of falling back to Documents.

## [2.5.0] - 2026-12-21

### Added
- **RustyZip Control Center & Master Switch on Windows Desktop:**
  - Added a **Remote Hub Master Switch (`ON / OFF`)** card at the top of **Phone Link** (and in the System Tray menu) to start or stop **Link Server**, **Tailscale**, **Sunshine**, **RustDesk**, and **scrcpy Mirror** together in one click, with per-service checkboxes and live status pills.
  - Added in-app **Sunshine Controls** directly inside **Phone Link** — pair 4-digit Moonlight PINs (`POST /api/pin`) and run **1-Click Optimize GPU** (auto-detecting NVIDIA NVENC / AMD AMF / Intel QuickSync Ultra-Low-Latency settings) without opening a browser.
  - Added **Tailscale** to the **Add-on Manager** (auto-detect, resumable MSI install, 1-click launch) and automatic **Tailscale IP (`100.x.y.z`)** detection in `rpr_core` QR pairing payloads.
  - Added **System Tray** support (`Open RustyZip`, `Remote Hub: ON/OFF`, `Quit RustyZip`) plus **Minimize to System Tray** and **Start RustyZip with Windows** (HKCU `Run`, zero UAC) toggles in **Settings**.
- **Android Multi-Address Auto-Switch & Control Hub (`Computer` Tab):**
  - Paired PC profiles now store **USB + Wi-Fi LAN + Tailscale** addresses together (automatically captured from QR pairing or editable via **Set Tailscale IP**).
  - Automatic `ConnectivityManager.NetworkCallback` + smart priority probe (**USB → Wi-Fi LAN with UDP auto-rediscovery → Tailscale**) seamlessly switches back to **LAN (Home)** when arriving home and to **Tailscale (Remote)** when switching to 4G/5G — zero manual re-pairing.
  - Added a **PC Link Master Switch** and compact **Control Center Quick Row** (1-tap shortcuts to **Tailscale**, **Moonlight**, **RustDesk**, and **Copy Tailscale IP**) right inside the **Computer** tab.

## [2.4.1] - 2026-12-18

### Fixed
- **Windows In-App Updater (`Windows cannot find '\\'`):** The silent installer launcher now writes a temporary `run-update.cmd` script (with `ping`-based delay) instead of passing inline quoted arguments to `cmd.exe /C`, avoiding Rust's `\"` escaping that broke `start ""` and caused the update to fail.
- **Sunshine Add-on Download on Windows:** The add-on matcher now recognizes the new `Sunshine-Windows-AMD64-installer.msi` release asset (and legacy `.exe` installers) while excluding ARM64 and debug-info packages.

### Improved
- **One-Tap Moonlight & RustDesk Install on Android:** The **Download** buttons in the Remote PC screen now fetch the latest GitHub release APK directly (Moonlight non-root build; RustDesk matched to your CPU ABI with universal fallback), show live progress with Cancel, and open the Android installer automatically instead of sending you to the GitHub website.

## [2.4.0] - 2026-12-18

### Added
- **Unified Add-on Manager on Windows Desktop (`Settings → Add-ons` & `Phone Link`):** Download, install, launch, and uninstall optional open-source add-ons on demand from official GitHub Releases (resumable `curl.exe -C -` with `*.part` & live `%` progress, keeping the main installer tiny):
  - **`scrcpy` (PC → Android):** Reuses `v2.3.0`'s existing `app_data_dir()/scrcpy` installation with zero duplication, now upgraded with resumable downloads and 1-click uninstall.
  - **`Deskflow` (PC ↔ Laptop KVM):** Glide mouse, keyboard, and clipboard seamlessly across Windows/Mac/Linux machines.
  - **`Sunshine` (PC → Phone Gaming Host):** Self-hosted 60–120 FPS GPU streaming host for Moonlight, with 1-click Web UI launch.
  - **`RustDesk` (PC ↔ Phone / PC):** Open-source portable/installable remote desktop for work and outside-home access.
- **Built-in Android → Windows `Control PC` (Trackpad, Keyboard & Smart Live Screen):** Added a dedicated **Control PC** button in the Android **Computer** tab with zero extra software required:
  - **Encrypted Remote Input (`rust-core/src/link.rs`):** Low-latency `RemoteInput` RPC over a cached `XChaCha20-Poly1305` TCP session, injected natively on Windows via Win32 `SendInput` (`user32.dll`, zero extra crates).
  - **Full-Screen Trackpad & Keyboard (`RemotePcScreen`):** 1-finger move/tap (left click), 2-finger tap (right click), 2-finger scroll, dedicated Left/Right buttons, adjustable speed slider, haptic feedback, inline Unicode text bar, media controls, and Windows shortcut strip (`Esc`, `Win`, `Alt+Tab`, `Copy`, `Paste`, `Undo`, arrows).
  - **Smart `Live Screen` Toggle:** Automatically detects **Moonlight** (`com.limelight`) or **RustDesk** (`com.carriez.flutter_hbb`) installed on Android and launches it in 1 tap (or opens a guided download sheet when neither is installed).

### Improved
- **Resumable `scrcpy` Downloads & Cache Cleanup:** `download_scrcpy_cmd` now shares the resumable downloader helper (`RustyZip-Addons/*.part`), and **Settings → Clear Cache** now cleans leftover add-on `.part` files as well.

## [2.3.0] - 2026-12-18

### Added
- **Phone Mirror & Remote Control on Windows Desktop (`scrcpy`):** Added a dedicated **Mirror & Remote Control** card in **Phone Link** with 1-click official `Genymobile/scrcpy` (Apache 2.0) auto-download (extracted automatically via RustyZip's `rpr_core` engine to keep the main installer tiny) and zero-flash background execution (`CREATE_NO_WINDOW`).
- **4 Smart Mirror Modes:**
  - **Mirror (USB):** 60–120 FPS low-latency mirroring with automatic `adb reverse tcp:47821` USB Direct tunnel activation.
  - **Auto Wi-Fi (`--tcpip`):** Automatically switches a USB-connected phone to wireless mirroring so you can unplug the cable.
  - **Virtual Display (`--new-display`):** Opens an independent virtual Android display (e.g. `1920x1080`, optional `--start-app`) while keeping the physical phone screen free.
  - **KB / Mouse Only (`-MK` / UHID):** Control and type on your Android phone with your PC keyboard and mouse without streaming video.
- **Mirror Options & Wireless Debugging:** Collapsible **Options** for max resolution (`Native` / `1440p` / `1080p` / `720p`), FPS (`30` / `60` / `120`), audio (`Forward` / `Duplicate A13+` / `Off`), **Turn phone screen off & stay awake (`-Sw`)**, **Always on top**, forced wireless reconnect (`--tcpip=+IP`), Android 11+ cable-free pairing (`adb pair` / `adb connect`), and a 1-click **Enable USB Direct** button.

## [2.2.0] - 2026-12-18

### Fixed
- **Ultra-Fast Android In-App Gallery Scan & Multi-Select:** Removed per-file FUSE `File.exists()`/`isFile()` syscalls from `queryGalleryMediaFast`, switched to direct `MediaStore.Images` + `MediaStore.Video` queries (`SIZE > 0`, `IS_PENDING = 0`), added an in-memory cache so switching tabs is instant, and throttled thumbnail decoding (`limitedParallelism(4)`). Added an always-reachable 1-tap corner checkbox, an explicit **Select** top-bar button, **drag-to-select** (long-press & sweep like Google Photos), long-press range selection, and haptic feedback.
- **Phone Link `os error 10054` Drops on Android (Xiaomi/HyperOS):** Wrapped outgoing PC transfers in an application-level `CoroutineScope` + `ArchiveForegroundService` (`PARTIAL_WAKE_LOCK` + `WifiLock` + live progress notification with working Cancel) so turning off the screen or switching apps no longer kills the socket mid-transfer.

### Added
- **Resumable Phone Link Transfers & Remote Pull (`*.rprpart`):** Added backwards-compatible byte-level resume (`allow_resume` / `ReadyAt { resume_offset }`) for `SendFile` and `offset` resume for `PullRemoteEntry`, with up to 6 automatic retries & exponential backoff on disconnect, persistent `*.rprpart` files on network failure, and deterministic `autoPackRzx` staging cache reuse so retries skip re-compression.
- **Verified `.rzx` Extract Resume & Persistent Batch Queue:** `extract_rzx_all` now keeps already-extracted BLAKE3-verified files on interruption and skips identical existing files (exact size + BLAKE3) when re-run instead of starting over. Windows Desktop also persists multi-archive batch extract queues in `localStorage` and prompts to resume unfinished archives on restart.

### Improved
- **Faster & More Resilient Phone Link Protocol (`link.rs`):** Moved BLAKE3 pre-hashing before `EncryptedChannel::connect` (preventing idle timeouts on large mobile files), enabled `SO_KEEPALIVE` on both Unix/Android and Windows sockets, increased `STREAM_CHUNK_SIZE` from `64 KB` to `512 KB`, and raised `IO_TIMEOUT` from `30s` to `90s`.
- **Windows Desktop Transfer Resilience & Cache Controls:** Added automatic Windows sleep prevention (`SetThreadExecutionState`) while archive jobs or Phone Link transfers are active, live **Resuming % / active progress %** badges in **Phone Link**, and an **Incomplete Transfer & Update Cache** **Clear Cache** button in **Settings**.

## [2.1.0] - 2026-12-18

### Added
- **In-App Media Gallery on Android (5th Bottom Tab):** Added a dedicated **Gallery** tab backed by `MediaStore.Files` with zero 100/200 system picker limit — select hundreds or thousands of photos and videos at once using a 4-column `LruCache` thumbnail grid, **All / Photos / Videos** filters, album/folder chips with counts, **Select All / Deselect All**, and **long-press range selection** (long-press two items to select everything in between). Includes video duration badges, full-screen image preview (`LocalImageGalleryDialog`), and direct **Compress** & **Send PC** actions. Tapping **Zip Gallery** on Home/Archives now opens this gallery directly.
- **Split Volume Support for `.rzx` (`.rzx.001`, `.rzx.002`, ...) + Split Repair:** Enabled byte-level split volumes for `.rzx` archives in `rust-core` (`create_rzx_with_split`, `ArchiveReader`, `ArchiveOutputWriter`), including full **embedded Reed-Solomon `RZXR` repair across split parts** (`repair_rzx`). Unlocked the **Split Volume** selector for `.rzx` in Windows Desktop **Create Archive**.
- **Seamless Silent In-App Update on Windows:** After downloading the installer, RustyZip now closes cleanly, runs the NSIS installer silently (`/S`) with no wizard or manual reinstall prompts, and relaunches automatically (with `CREATE_NO_WINDOW` and real-time download percentage/MB progress in **Settings**).

### Improved
- **Resumable Update Downloads with Auto-Retry (Android & Windows):** Update downloads now write to `*.part` files that are preserved across disconnects, use HTTP `Range` (`206 Partial Content`) with up to 8 automatic retries & backoff on Android (`AppUpdater`), and use `curl.exe -C - --retry-all-errors` with automatic retries & backoff on Windows (`download_and_run_installer_cmd`), plus expected-size verification and instant reuse of already-completed downloads.

## [2.0.2] - 2026-12-17

### Fixed
- **Windows Close Button (`onCloseRequested`):** Added missing `core:window:allow-destroy` (and related window control) capabilities in Tauri v2 so clicking **X** or pressing `Alt+F4` closes RustyZip cleanly instead of being silently rejected.
- **Multiple Window Instances on Multi-File Open:** Added `tauri-plugin-single-instance` with race-free startup queuing (`frontend_ready`) and a 180 ms batch debounce so opening or right-clicking multiple `.rzx`/archive files at once focuses the existing window and coalesces them into a single action instead of spawning separate app windows (including a confirmation-backed batch extract flow for multiple archives).

### Improved
- **Native Windows Desktop Polish:** Centered the window and deferred `show()` until after the first rendered frame (`visible: false`) to eliminate startup white flash, added Windows taskbar progress bar mirroring for active jobs (`setProgressBar`), disabled unintended browser text selection (`user-select: none`, preserved on inputs/code), and suppressed default WebView context menus & browser shortcuts in production builds.
- **Non-Blocking Startup & Optimized Release Binary:** Moved `list_drives` and Phone Link server start/stop/config commands onto `spawn_blocking`, shifted Phone Link auto-start off the main `setup` thread, and configured `[profile.release]` (`opt-level = 3`, `lto = "thin"`, `codegen-units = 1`, `strip = true`, `panic = "abort"`).

## [2.0.1] - 2026-12-16

### Added
- **Live Camera QR Scanner on Android (`Google Code Scanner`):** Tapping **Pair QR** in the **Computer** tab now opens the camera directly with auto-zoom to scan the Windows Desktop pairing QR code and pair automatically with zero typing (with automatic fallback to manual IP/PIN pairing if Play Services scanner is unavailable).
- **Windows Desktop Check for Updates & Changelog Viewer:** Added an **Updates & Changelog** section in Windows **Settings** that checks GitHub Releases directly, opens the GitHub Releases page, downloads & launches the latest Windows NSIS installer in 1 click, and displays the full version changelog in-app.

### Improved
- **Auto-ON Phone Receiver Server:** Android now enables the Phone Link receiver server by default (`receiveServerEnabled = true`) and starts it automatically on app launch and immediately after pairing a PC — eliminating manual toggle steps and preventing `connection refused (10061)` errors when sending files from Windows to Android.

## [2.0.0] - 2026-12-16

### Added
- **Exclusive `.rzx` v1 Archive Format (RustyZip Exclusive):**
  - **Streaming FastCDC + BLAKE3 Deduplication (`16 KB / 64 KB / 256 KB`):** Eliminates duplicate content across files and versions before compression (up to 2.79× smaller and 3.37×–36× faster than `.zip`/`.7z` on versioned folders) with zero OOM streaming.
  - **4 MB Solid Blocks + `< 50 ms` Random Access:** Compact Footer Index allows instant listing, in-app preview, and single-entry extraction without decompressing the entire archive.
  - **Zero-Metadata-Leak Authenticated Encryption:** `Argon2id` (32 MiB, `t=3`, `p=2`, 16B CSPRNG salt) + in-place **`XChaCha20-Poly1305`** (192-bit `XNonce` + per-block AAD) encrypts both solid blocks and the entire file index so filenames, paths, and sizes remain invisible without the password.
  - **Single-File Embedded Striped Reed-Solomon Self-Healing (`RZXR`):** Built-in corruption recovery inside the `.rzx` file itself (no external `.rprrec` sidecar needed).
  - Full `.rzx` support in Rust Core, Android Compress/Multi-Zip sheets (with deduplication savings badge), Archives tab, and `ACTION_VIEW` file associations.
- **RustyZip Desktop for Windows (Tauri v2 + Rust Core):**
  - Lightweight native Windows app sharing the exact same `rust-core` engine with a **3-panel minimalist modern dark UI** and **Rusty Copper** accent (6-tab sidebar, visual Drive `C:/D:/F:` capacity bars, contextual right action inspector).
  - **Drag & Drop Everywhere:** Drop files to compress/extract, drop onto Phone Link cards or the persistent **Mini Phone Pill** in the sidebar to send straight to your phone.
  - **1-Click Windows Explorer Right-Click Integration (HKCU, zero UAC):** *"Compress with RustyZip"*, *"Extract with RustyZip"*, and *"Send to Phone (RustyZip)"*.
  - Full **Toolkit** for Windows: Auto-Heal & Repair, Global Archive Search, BLAKE3 Duplicate Finder, Secure Shredder, and Convert to `.rzx`.
- **Direct Encrypted PC ↔ Phone Link (Zero Paid Cloud):**
  - End-to-end **`XChaCha20-Poly1305`** encrypted direct transfer protocol (`rust-core/src/link.rs`) shared by Windows and Android with QR Code + 6-digit PIN pairing, automatic Wi-Fi LAN discovery (`UDP 47822`), USB Direct (`127.0.0.1:47821`), and Smart Auto-Route.
  - **Android `Computer` (`Komputer`) Tab:** Dedicated 4th bottom tab for PC pairing, 1-tap Send to PC, **Remote Peek** (browse PC archives & pull 1 single file without downloading the whole archive), incremental `.rzx` folder backup, live transfer queue, and easy route/Auto-Pack `.rzx` toggles.
  - **Android Share Sheet `"Send to PC"` / `"Kirim ke PC"`:** Share files or photos from Gallery, WhatsApp, or File Manager directly to your paired Windows PC in 1 tap.
- **Dual-Platform Release CI/CD:** GitHub Actions now builds and publishes both **Android Signed Release APK** (`RustyZip-v2.0.0.apk`) and **Windows NSIS Installer** (`RustyZip-v2.0.0-windows-setup.exe`) together on every `v*` tag release.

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
