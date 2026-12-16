# RustyZip Exclusive Archive Format (`.rzx` v1) Specification

**Status:** Stable v1  
**Extension:** `.rzx`  
**Magic Bytes:** `RZX\0` (`0x52 0x5A 0x58 0x00`)

---

## Design Goals

1. **Extreme Lossless Compression + Cross-File Deduplication:** Content-defined chunking (`FastCDC` v2020: 16 KB min / 64 KB avg / 256 KB max) + `BLAKE3` deduplication eliminates duplicate blocks across files, versions, and folders before solid Zstd compression.
2. **Fast Random Access (`< 50 ms`):** Unique chunks are packed into **4 MB Solid Blocks** with a compact **Footer Index**, allowing single-file extraction, listing, and in-app preview without decompressing the entire archive.
3. **Zero-Metadata-Leak Authenticated Encryption:** `Argon2id` (mobile-safe parameters: 32 MiB RAM, 3 iterations, 2 lanes, 16-byte random salt) derives a 256-bit key for **`XChaCha20-Poly1305`** (192-bit random nonces, in-place AEAD). Every solid block and the entire footer index (filenames, directory tree, sizes, hashes) are encrypted with AAD binding (`magic || version || block_index`). Without the password, the archive reveals no filenames or structure.
4. **Single-File Embedded Self-Healing:** Striped Reed-Solomon (`reed-solomon-simd`) + per-shard `BLAKE3` parity records are embedded inside the `.rzx` file itself (no external `.rprrec` sidecar required).
5. **Streaming & Forward-Compatible:** Designed for 100% streaming ingestion (`StreamCDC`) and versioned headers (`version: u16 = 1`, `flags: u32`) so future RustyZip releases stay backwards-compatible.

---

## Binary Layout

```text
+------------------------------------------------------------+
| 1. Fixed Header (64 bytes)                                 |
+------------------------------------------------------------+
| 2. Solid Blocks [0 .. N-1]                                 |
|    - Packed unique FastCDC chunks (~4 MB uncompressed)     |
|    - Zstd compressed                                       |
|    - Optional XChaCha20-Poly1305 AEAD (24B XNonce + tag)   |
+------------------------------------------------------------+
| 3. Footer Index (at index_offset)                          |
|    - Compressed JSON (blocks, chunks, entries, stats)      |
|    - Optional XChaCha20-Poly1305 AEAD (Zero-Metadata Leak) |
+------------------------------------------------------------+
| 4. Embedded Striped Reed-Solomon Recovery Trailer (opt.)   |
|    - Starts with magic "RZXR"                              |
|    - Protects bytes [0 .. index_offset + index_stored_len] |
+------------------------------------------------------------+
| 5. End-of-Archive Tail Locator (48 bytes)                  |
|    - Offsets, lengths, BLAKE3-32 checksum, magic "RZXE"    |
+------------------------------------------------------------+
```

### 1. Fixed Header (64 bytes, little-endian)

| Offset | Size | Field | Description |
| --- | --- | --- | --- |
| `0` | `4` | `magic` | `b"RZX\0"` |
| `4` | `2` | `version` | `1u16` |
| `6` | `4` | `flags` | Bit `0`: `ENCRYPTED`, Bit `1`: `DEDUP`, Bit `2`: `RECOVERY` |
| `10` | `2` | `codec` | `0` = Store, `1` = Zstd |
| `12` | `4` | `argon2_m_kib` | Argon2id memory in KiB (default `32768` = 32 MiB; `0` if unencrypted) |
| `16` | `4` | `argon2_t_cost` | Argon2id iterations (default `3`; `0` if unencrypted) |
| `20` | `4` | `argon2_p_cost` | Argon2id parallelism (default `2`; `0` if unencrypted) |
| `24` | `16` | `salt` | 16-byte CSPRNG salt (`[0; 16]` if unencrypted) |
| `40` | `4` | `solid_block_size` | Target uncompressed solid block size (default `4_194_304` bytes) |
| `44` | `20` | `reserved` | Zeroed for future extensions |

### 2. Solid Blocks

Each block begins with a 9-byte frame header followed by payload bytes:
- `raw_len: u32` (uncompressed byte length)
- `stored_len: u32` (payload byte length on disk, including 24B `XNonce` + 16B Poly1305 tag if encrypted)
- `block_flags: u8` (bit `0`: `1` if Zstd-compressed, `0` if stored raw when incompressible)
- `payload: [u8; stored_len]`

When `FLAG_ENCRYPTED` is set:
- AAD = `b"RZX\0" || version.to_le_bytes() || block_idx.to_le_bytes() || b"BLK"`
- `payload = XNonce (24 bytes) || XChaCha20Poly1305_encrypt_in_place(key, nonce, aad, compressed_bytes)`

### 3. Footer Index

JSON structure compressed with Zstd (and encrypted with `XChaCha20-Poly1305` using AAD `b"RZX\0" || version.to_le_bytes() || b"IDX"` when `FLAG_ENCRYPTED` is set):
- `blocks`: offset, stored length, raw length, compressed flag, BLAKE3 hash of raw block
- `chunks`: BLAKE3 hash, `block_idx`, `offset_in_block`, `len`
- `entries`: relative path, `is_dir`, `size`, `mtime`, file `blake3` hash, `chunk_indices`
- `stats`: `total_raw_bytes`, `unique_chunk_bytes`, `dedup_saved_bytes`

### 4. Embedded Striped Reed-Solomon Recovery Trailer

Starts with `b"RZXR"` magic and stores striped Reed-Solomon (`reed-solomon-simd`) parity shards + per-shard BLAKE3 hashes covering `[0 .. protected_len]`. Allows automatic bit-for-bit repair of damaged sectors inside a single `.rzx` file.

### 5. End-of-Archive Tail Locator (48 bytes, little-endian)

| Offset | Size | Field |
| --- | --- | --- |
| `0` | `8` | `index_offset: u64` |
| `8` | `8` | `index_stored_len: u64` |
| `16` | `8` | `recovery_offset: u64` (`0` if none) |
| `24` | `8` | `recovery_len: u64` (`0` if none) |
| `32` | `8` | `protected_len: u64` |
| `40` | `4` | `tail_hash: [u8; 4]` (first 4 bytes of BLAKE3 over bytes `0..40`) |
| `44` | `4` | `tail_magic: b"RZXE"` |
