# Third-Party Licenses & Notices

**RustyZip** is released under the [MIT License](LICENSE). It incorporates the following open-source and third-party components, each governed by its respective license.

> **Trademark Notice:** RustyZip is an independent open-source project and is **not affiliated with, endorsed by, or sponsored by RARLAB / win.rar GmbH (WinRAR)**. All trademarks belong to their respective owners.

---

## 1. UnRAR Decompression Source Code (UnRAR License)

RustyZip uses the `unrar` / `unrar_sys` crate solely for **reading and extracting** `.rar` archives. RustyZip does **not** create `.rar` archives and does **not** use UnRAR source code to re-create the RAR compression algorithm.

- **Upstream:** UnRAR portable source code by Alexander Roshal (`rust-core/vendor/unrar_sys/vendor/unrar/`)
- **License:** Freeware UnRAR License (full original license text is preserved in `rust-core/vendor/unrar_sys/vendor/unrar/license.txt`)
- **Key Terms:**
  - The UnRAR sources may be used in any software to handle RAR archives without limitations free of charge, **except** that they may not be used to re-create the RAR compression algorithm, which is proprietary.
  - Distribution of modified UnRAR sources in separate form or as a part of other software is permitted, provided that it is clearly stated in the documentation and source comments that the code may not be used to develop a RAR (WinRAR) compatible archiver.

---

## 2. Rust Crates (MIT / Apache-2.0 / CC0)

| Crate | License | Purpose |
| --- | --- | --- |
| `zip` | MIT | ZIP reading, writing, AES-256 encryption |
| `sevenz-rust2` | Apache-2.0 | 7Z LZMA2 reading & writing |
| `rusty_zstd` | MIT | Pure-Rust Zstandard (`.zst` / `.tar.zst`) |
| `tar`, `flate2`, `bzip2-rs`, `lzma-rs` | MIT / Apache-2.0 | TAR, GZIP, BZIP2, XZ archive formats |
| `reed-solomon-simd` | MIT / Apache-2.0 | SIMD Reed-Solomon erasure coding for `.rprrec` |
| `blake3` | CC0-1.0 / Apache-2.0 | High-speed cryptographic hashing & integrity |
| `rayon`, `walkdir`, `crc32fast`, `memchr` | MIT / Apache-2.0 | Multi-core parallelism & fast I/O utilities |
| `jni`, `serde`, `serde_json`, `anyhow` | MIT / Apache-2.0 | Android JNI bridge & serialization |

---

## 3. Android & Kotlin Libraries (Apache-2.0)

- **Jetpack Compose & Material 3** (`androidx.compose.*`) — Apache-2.0
- **AndroidX Core, Activity, Fragment, Lifecycle, Biometric** (`androidx.*`) — Apache-2.0
- **Kotlin Standard Library & Coroutines** (`org.jetbrains.kotlinx.*`) — Apache-2.0
