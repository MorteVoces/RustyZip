# RustyPhoneRar (RPR) — Product & Architecture Spec

Dokumen ini menggabungkan **spesifikasi produk** (hasil `/grill-me`) dan **desain arsitektur deep-module** (hasil `/codebase-design`) sebagai satu sumber acuan (*single source of truth*) untuk **RustyPhoneRar (RPR)**.

---

## 1. Spesifikasi Produk & UX (`/grill-me`)

1. **Quick-Zip dari Gallery / App Lain (Share Sheet):**
   - Menerima `ACTION_SEND` & `ACTION_SEND_MULTIPLE` melalui `QuickZipActivity`.
   - Menampilkan Material 3 **Modal Bottom Sheet** ringkas di atas aplikasi pemanggil: nama arsip otomatis, pilih format, mode kompresi, folder tujuan, opsional password, dan 1 klik **Kompres**.
2. **Folder Output Default:**
   - Default ke `Download/RustyPhoneRar/`.
   - Bisa diubah kapan saja di *Bottom Sheet* / *Folder Picker* (termasuk membuat **Folder Baru** langsung di dalam picker), dan aplikasi otomatis mengingat folder terakhir yang dipilih.
3. **Format & Kompresi 100% Lossless:**
   - Default **ZIP** dengan preset **Smart Lossless** (otomatis *Store* file yang sudah terkompresi seperti `.jpg`, `.heic`, `.png`, `.mp4`, `.mkv`, `.pdf`, `.zip`, `.rar`, `.7z` agar super cepat, sambil mengompres file lain secara lossless).
   - **1-tap switch** ke **7Z (LZMA2 Ultra)** untuk kompresi maksimal 100% lossless tanpa merusak file, plus dukungan `.tar.gz` dan password AES-256.
4. **Tab Arsip (Auto-Detect):**
   - Pindai otomatis seluruh file arsip (`.rar`, `.zip`, `.7z`, `.tar`, `.gz`, `.tgz`, `.bz2`, `.xz`, `.cbz`, `.cbr`), melewati folder sistem/tersembunyi (`Android/data`, `Android/obb`, `.thumbnails`, dot-folders).
   - Default tampilan **Grup per Folder Asal** dengan 1-tap toggle ke **Semua dalam 1 List**.
   - Dilengkapi **Sort By** (Folder: *Jumlah Arsip, Terbaru, Nama*; File: *Terbaru, Nama A–Z, Ukuran Terbesar, Tipe/Ekstensi*).
   - Tombol cepat **Zip dari Galeri** (`PickMultipleVisualMedia`).
5. **Buka Arsip & File di Dalamnya (Open With) + Cache 200 MB:**
   - Ketuk `.rar`/`.zip`/`.7z`/dll. di RPR atau dari aplikasi lain (WhatsApp, Files, dll.) untuk menjelajahi isinya di `ArchiveViewerScreen`.
   - Ketuk file di dalam arsip untuk ekstrak 1 file ke cache & langsung buka di aplikasi lain (`FileProvider` + `Intent.ACTION_VIEW`).
   - Cache disimpan agar buka ulang instan, dengan batas otomatis **LRU 200 MB** + menu **Pengaturan** menampilkan ukuran cache saat ini dan tombol **"Bersihkan Cache"**.
6. **Multi-Select / Pilih Semua → Move ke 1 Folder:**
   - Tersedia di Tab Arsip maupun Tab File Manager.
   - Konflik nama file default **Auto-Rename** (`file (1).rar`) agar tidak ada file yang tertimpa/hilang, dengan opsi checkbox untuk timpa (*overwrite*) jika diinginkan.
7. **Tema Visual:**
   - **Full Material You (Dynamic Color)** mengikuti warna wallpaper HP (Android 12+) dengan fallback Material 3 bersih dan Dark/Light mengikuti sistem.

---

## 2. Desain Arsitektur Deep-Module (`/codebase-design`)

1. **Seam `ArchiveEngine` (Testability):**
   - Ekstrak **Interface** `ArchiveEngine` dengan 2 **Adapter**:
     - `JniArchiveEngine` (produksi, memanggil `librpr_core.so`).
     - `FakeArchiveEngine` (unit test JVM & Compose Preview tanpa JNI/emulator).
2. **Pecah `FileOps` menjadi 3 Deep Module (High Locality, No Hidden UI Side-Effects):**
   - `StorageModule`: scan arsip, list direktori, move/copy/delete/rename yang mengembalikan hasil terstruktur (`MoveResult(moved, renamed, failed)`), bukan sekadar `Int`.
   - `CacheManager`: **satu pintu** untuk seluruh cache (`archive_preview_cache`, `stage_*`, `opened_archives`) dengan auto-eviction **LRU 200 MB** dan pelaporan total ukuran cache.
   - `ExternalLauncher`: khusus `FileProvider` + `ACTION_VIEW` / `ACTION_SEND`, mengembalikan `Result<Unit>` tanpa memanggil `Toast.makeText` langsung di layer core.
3. **Hardening Seam JNI (`rust-core/src/lib.rs`) + Cancel:**
   - Bungkus **semua** entry point JNI (`nativeExtractAll` & `nativeCompress` termasuk yang lain) dengan `panic::catch_unwind` agar tidak pernah *force close* di Android.
   - Tambahkan dukungan pembatalan (**Cancel**) via `isCancelled(): Boolean` pada `ProgressCallback` sehingga Rust menghentikan proses kompres/ekstrak panjang secara bersih dan menghapus file parsial jika dibatalkan.
4. **Deep Module `ArchiveJobRunner` (Background Foreground Service):**
   - Menangani operasi kompres/ekstrak panjang melalui Android **Foreground Service** (`dataSync` foregroundServiceType + `POST_NOTIFICATIONS` pada Android 13+) dengan notifikasi progress real-time & tombol **Batal**.
   - Dipakai bersama oleh `QuickZipActivity`, `FileManagerTab`, dan `ArchiveViewerScreen` lewat 1 **Interface** yang sama.
5. **Single Source of Truth Format Arsip:**
   - Satukan definisi ekstensi/format arsip di `ArchiveFormat` sebagai satu sumber acuan di Kotlin yang sinkron dengan `rust-core/src/format.rs`.
