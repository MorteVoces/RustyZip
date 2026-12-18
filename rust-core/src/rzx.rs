use std::collections::{HashMap, HashSet, VecDeque};
use std::fs::{self, File, OpenOptions};
use std::io::{self, BufReader, BufWriter, Read, Seek, SeekFrom, Write};
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicBool, AtomicU64, Ordering};

use anyhow::{anyhow, Context, Result};
use argon2::{Algorithm, Argon2, Params, Version};
use chacha20poly1305::aead::{AeadCore, AeadInPlace, KeyInit, OsRng};
use chacha20poly1305::{XChaCha20Poly1305, XNonce};
use fastcdc::v2020::{Normalization, StreamCDC};
use memchr::memmem;
use reed_solomon_simd::{ReedSolomonDecoder, ReedSolomonEncoder};
use serde::{Deserialize, Deserializer, Serialize, Serializer};

use crate::archive::{
    collect_inputs, decode_utf8_lossy_clean, ExtractProOutcome, ProgressFn, CANCELLED_ERR_MARKER,
};
use crate::format::{is_already_compressed, normalize_entry_path, safe_join};
use crate::models::{ArchiveEntry, CompressionMode};
use crate::recovery::{resolve_recovery_percent, RepairStats};
use crate::stream_io::{
    adaptive_buf_size, advise_sequential, collect_split_parts, open_sequential, temp_path_for,
    ArchiveOutputWriter, ArchiveReader,
};

pub const RZX_MAGIC: &[u8; 4] = b"RZX\0";
const RZX_VERSION: u16 = 1;
const RZX_HEADER_SIZE: usize = 64;
const RZX_TAIL_MAGIC: &[u8; 4] = b"RZXE";
const RZX_TAIL_SIZE: usize = 48;
const RZX_RECOVERY_MAGIC: &[u8; 4] = b"RZXR";
const RZX_RECOVERY_VERSION: u32 = 1;
const RZX_RECOVERY_HEADER_SIZE: usize = 64;

const FLAG_ENCRYPTED: u32 = 1 << 0;
const FLAG_DEDUP: u32 = 1 << 1;
const FLAG_RECOVERY: u32 = 1 << 2;

const CODEC_STORE: u16 = 0;
const CODEC_ZSTD: u16 = 1;

const ARGON2_M_KIB: u32 = 32 * 1024; // 32 MiB
const ARGON2_T_COST: u32 = 3;
const ARGON2_P_COST: u32 = 2;

const DEFAULT_SOLID_BLOCK_SIZE: u32 = 4 * 1024 * 1024; // 4 MB
const CDC_MIN_SIZE: u32 = 16 * 1024;
const CDC_AVG_SIZE: u32 = 64 * 1024;
const CDC_MAX_SIZE: u32 = 256 * 1024;

const STRIPE_MAX_BYTES: u64 = 8 * 1024 * 1024; // 8 MB Reed-Solomon stripe
const BLOCK_CACHE_CAPACITY: usize = 8; // <= 32 MB peak RAM cache for solid blocks
const MAX_INDEX_BYTES: usize = 256 * 1024 * 1024;
const MAX_SOLID_BLOCK_BYTES: usize = 64 * 1024 * 1024;

/// 32-byte BLAKE3 digest stored compactly in memory and serialized as 64-char lowercase hex in JSON.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
pub struct Hash32(pub [u8; 32]);

impl Serialize for Hash32 {
    fn serialize<S: Serializer>(&self, serializer: S) -> std::result::Result<S::Ok, S::Error> {
        let mut hex = [0u8; 64];
        const HEX: &[u8; 16] = b"0123456789abcdef";
        for (i, &b) in self.0.iter().enumerate() {
            hex[i * 2] = HEX[(b >> 4) as usize];
            hex[i * 2 + 1] = HEX[(b & 0x0f) as usize];
        }
        let s = std::str::from_utf8(&hex).expect("ascii hex");
        serializer.serialize_str(s)
    }
}

impl<'de> Deserialize<'de> for Hash32 {
    fn deserialize<D: Deserializer<'de>>(deserializer: D) -> std::result::Result<Self, D::Error> {
        let s = String::deserialize(deserializer)?;
        let bytes = s.as_bytes();
        if bytes.len() != 64 {
            return Err(serde::de::Error::custom("Hash32 hex harus 64 karakter"));
        }
        let mut out = [0u8; 32];
        for i in 0..32 {
            let hi = hex_nibble(bytes[i * 2])
                .ok_or_else(|| serde::de::Error::custom("Karakter hex tidak valid"))?;
            let lo = hex_nibble(bytes[i * 2 + 1])
                .ok_or_else(|| serde::de::Error::custom("Karakter hex tidak valid"))?;
            out[i] = (hi << 4) | lo;
        }
        Ok(Hash32(out))
    }
}

fn hex_nibble(b: u8) -> Option<u8> {
    match b {
        b'0'..=b'9' => Some(b - b'0'),
        b'a'..=b'f' => Some(b - b'a' + 10),
        b'A'..=b'F' => Some(b - b'A' + 10),
        _ => None,
    }
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct RzxBlockMeta {
    pub offset: u64,
    pub stored_len: u32,
    pub raw_len: u32,
    pub compressed: bool,
    pub blake3: Hash32,
}

#[derive(Debug, Clone, Copy, Serialize, Deserialize)]
pub struct RzxChunkMeta {
    pub blake3: Hash32,
    pub block_idx: u32,
    pub offset_in_block: u32,
    pub len: u32,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct RzxEntryMeta {
    pub path: String,
    pub is_dir: bool,
    pub size: u64,
    pub mtime: i64,
    pub blake3: Hash32,
    pub chunk_indices: Vec<u32>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct RzxStats {
    pub total_raw_bytes: u64,
    pub unique_chunk_bytes: u64,
    pub dedup_saved_bytes: u64,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct RzxFooterIndex {
    pub blocks: Vec<RzxBlockMeta>,
    pub chunks: Vec<RzxChunkMeta>,
    pub entries: Vec<RzxEntryMeta>,
    pub stats: RzxStats,
}

impl RzxFooterIndex {
    fn validate(&self) -> Result<()> {
        for (b_idx, blk) in self.blocks.iter().enumerate() {
            if blk.raw_len as usize > MAX_SOLID_BLOCK_BYTES
                || blk.stored_len as usize > MAX_SOLID_BLOCK_BYTES + 64
            {
                anyhow::bail!("Ukuran solid block {} tidak valid pada indeks RZX", b_idx);
            }
        }
        for (c_idx, chunk) in self.chunks.iter().enumerate() {
            let blk = self
                .blocks
                .get(chunk.block_idx as usize)
                .ok_or_else(|| anyhow!("Chunk {} merujuk ke block {} yang tidak ada", c_idx, chunk.block_idx))?;
            let end = (chunk.offset_in_block as u64)
                .checked_add(chunk.len as u64)
                .ok_or_else(|| anyhow!("Offset chunk {} overflow", c_idx))?;
            if end > blk.raw_len as u64 {
                anyhow::bail!("Chunk {} melampaui batas solid block {}", c_idx, chunk.block_idx);
            }
        }
        for entry in &self.entries {
            if entry.is_dir {
                continue;
            }
            let mut sum = 0u64;
            for &c_idx in &entry.chunk_indices {
                let c = self.chunks.get(c_idx as usize).ok_or_else(|| {
                    anyhow!(
                        "Entri '{}' merujuk ke chunk {} yang tidak ada",
                        entry.path,
                        c_idx
                    )
                })?;
                sum = sum
                    .checked_add(c.len as u64)
                    .ok_or_else(|| anyhow!("Ukuran total entri '{}' overflow", entry.path))?;
            }
            if sum != entry.size {
                anyhow::bail!(
                    "Ukuran entri '{}' ({}) tidak cocok dengan total chunk ({})",
                    entry.path,
                    entry.size,
                    sum
                );
            }
        }
        Ok(())
    }
}

#[derive(Debug, Clone)]
struct RzxHeader {
    version: u16,
    flags: u32,
    _codec: u16,
    argon2_m_kib: u32,
    argon2_t_cost: u32,
    argon2_p_cost: u32,
    salt: [u8; 16],
    _solid_block_size: u32,
}

#[derive(Debug, Clone)]
struct RzxTail {
    index_offset: u64,
    index_stored_len: u64,
    recovery_offset: u64,
    recovery_len: u64,
    protected_len: u64,
}

#[derive(Debug, Clone)]
struct RzxrHeader {
    _recovery_pct: u32,
    protected_len: u64,
    index_offset: u64,
    index_stored_len: u64,
    _stripe_max_bytes: u64,
    num_stripes: u64,
}

struct TempGuard(Option<PathBuf>);
impl TempGuard {
    fn disarm(&mut self) {
        self.0 = None;
    }
}
impl Drop for TempGuard {
    fn drop(&mut self) {
        if let Some(p) = self.0.take() {
            let _ = fs::remove_file(p);
        }
    }
}

static RZX_WORK_SEQ: AtomicU64 = AtomicU64::new(1);

struct TempDirGuard(Option<PathBuf>);
impl Drop for TempDirGuard {
    fn drop(&mut self) {
        if let Some(p) = self.0.take() {
            let _ = fs::remove_dir_all(p);
        }
    }
}

fn create_rzx_work_dir(near_path: &Path, tag: &str) -> Result<(PathBuf, TempDirGuard)> {
    let parent = near_path
        .parent()
        .filter(|p| !p.as_os_str().is_empty())
        .unwrap_or_else(|| Path::new("."));
    fs::create_dir_all(parent)?;
    let seq = RZX_WORK_SEQ.fetch_add(1, Ordering::Relaxed);
    let dir = parent.join(format!(".rpr_{}_{}_{}", tag, std::process::id(), seq));
    if dir.exists() {
        let _ = fs::remove_dir_all(&dir);
    }
    fs::create_dir_all(&dir)?;
    Ok((dir.clone(), TempDirGuard(Some(dir))))
}

fn check_cancel_and_progress(
    progress: &mut Option<ProgressFn<'_>>,
    cancel_flag: Option<&AtomicBool>,
    cur: u64,
    tot: u64,
    name: &str,
) -> Result<()> {
    if cancel_flag.map_or(false, |f| f.load(Ordering::Relaxed)) {
        anyhow::bail!("{}", CANCELLED_ERR_MARKER);
    }
    if let Some(cb) = progress.as_mut() {
        if !cb(cur, tot, name) {
            anyhow::bail!("{}", CANCELLED_ERR_MARKER);
        }
    }
    Ok(())
}

fn block_aad(version: u16, block_idx: u32) -> [u8; 13] {
    let mut aad = [0u8; 13];
    aad[0..4].copy_from_slice(RZX_MAGIC);
    aad[4..6].copy_from_slice(&version.to_le_bytes());
    aad[6..10].copy_from_slice(&block_idx.to_le_bytes());
    aad[10..13].copy_from_slice(b"BLK");
    aad
}

fn index_aad(version: u16) -> [u8; 9] {
    let mut aad = [0u8; 9];
    aad[0..4].copy_from_slice(RZX_MAGIC);
    aad[4..6].copy_from_slice(&version.to_le_bytes());
    aad[6..9].copy_from_slice(b"IDX");
    aad
}

fn derive_cipher(
    password: &str,
    salt: &[u8; 16],
    m_kib: u32,
    t_cost: u32,
    p_cost: u32,
) -> Result<XChaCha20Poly1305> {
    let params = Params::new(m_kib, t_cost, p_cost, Some(32))
        .map_err(|e| anyhow!("Parameter Argon2id tidak valid: {}", e))?;
    let argon2 = Argon2::new(Algorithm::Argon2id, Version::V0x13, params);
    let mut key = [0u8; 32];
    argon2
        .hash_password_into(password.as_bytes(), salt, &mut key)
        .map_err(|e| anyhow!("Gagal derivasi kunci Argon2id: {}", e))?;
    let cipher = XChaCha20Poly1305::new((&key).into());
    key.fill(0);
    Ok(cipher)
}

struct RzxHeaderFields {
    version: u16,
    flags: u32,
    codec: u16,
    argon2_m_kib: u32,
    argon2_t_cost: u32,
    argon2_p_cost: u32,
    salt: [u8; 16],
    solid_block_size: u32,
}

fn serialize_header(hdr: &RzxHeaderFields) -> [u8; RZX_HEADER_SIZE] {
    let mut buf = [0u8; RZX_HEADER_SIZE];
    buf[0..4].copy_from_slice(RZX_MAGIC);
    buf[4..6].copy_from_slice(&hdr.version.to_le_bytes());
    buf[6..10].copy_from_slice(&hdr.flags.to_le_bytes());
    buf[10..12].copy_from_slice(&hdr.codec.to_le_bytes());
    buf[12..16].copy_from_slice(&hdr.argon2_m_kib.to_le_bytes());
    buf[16..20].copy_from_slice(&hdr.argon2_t_cost.to_le_bytes());
    buf[20..24].copy_from_slice(&hdr.argon2_p_cost.to_le_bytes());
    buf[24..40].copy_from_slice(&hdr.salt);
    buf[40..44].copy_from_slice(&hdr.solid_block_size.to_le_bytes());
    buf
}

fn parse_header(buf: &[u8; RZX_HEADER_SIZE]) -> Result<RzxHeader> {
    if &buf[0..4] != RZX_MAGIC {
        anyhow::bail!("Header arsip RZX tidak valid (magic RZX\\0 tidak ditemukan)");
    }
    let version = u16::from_le_bytes([buf[4], buf[5]]);
    if version != RZX_VERSION {
        anyhow::bail!("Versi RZX tidak didukung: {}", version);
    }
    let flags = u32::from_le_bytes(buf[6..10].try_into().unwrap());
    let codec = u16::from_le_bytes(buf[10..12].try_into().unwrap());
    if codec != CODEC_STORE && codec != CODEC_ZSTD {
        anyhow::bail!("Codec RZX tidak dikenal: {}", codec);
    }
    let argon2_m_kib = u32::from_le_bytes(buf[12..16].try_into().unwrap());
    let argon2_t_cost = u32::from_le_bytes(buf[16..20].try_into().unwrap());
    let argon2_p_cost = u32::from_le_bytes(buf[20..24].try_into().unwrap());
    let mut salt = [0u8; 16];
    salt.copy_from_slice(&buf[24..40]);
    let solid_block_size = u32::from_le_bytes(buf[40..44].try_into().unwrap());
    if solid_block_size == 0 || solid_block_size as usize > MAX_SOLID_BLOCK_BYTES {
        anyhow::bail!("Ukuran solid block RZX tidak valid: {}", solid_block_size);
    }
    if (flags & FLAG_ENCRYPTED) != 0 {
        if argon2_p_cost == 0
            || argon2_p_cost > 16
            || argon2_t_cost == 0
            || argon2_t_cost > 64
            || argon2_m_kib < argon2_p_cost * 8
            || argon2_m_kib > 512 * 1024
        {
            anyhow::bail!("Parameter Argon2id pada header RZX tidak valid atau korup");
        }
    }
    Ok(RzxHeader {
        version,
        flags,
        _codec: codec,
        argon2_m_kib,
        argon2_t_cost,
        argon2_p_cost,
        salt,
        _solid_block_size: solid_block_size,
    })
}

fn serialize_tail(tail: &RzxTail) -> [u8; RZX_TAIL_SIZE] {
    let mut buf = [0u8; RZX_TAIL_SIZE];
    buf[0..8].copy_from_slice(&tail.index_offset.to_le_bytes());
    buf[8..16].copy_from_slice(&tail.index_stored_len.to_le_bytes());
    buf[16..24].copy_from_slice(&tail.recovery_offset.to_le_bytes());
    buf[24..32].copy_from_slice(&tail.recovery_len.to_le_bytes());
    buf[32..40].copy_from_slice(&tail.protected_len.to_le_bytes());
    let hash = blake3::hash(&buf[0..40]);
    buf[40..44].copy_from_slice(&hash.as_bytes()[0..4]);
    buf[44..48].copy_from_slice(RZX_TAIL_MAGIC);
    buf
}

fn parse_tail(buf: &[u8; RZX_TAIL_SIZE], file_len: u64) -> Result<RzxTail> {
    if &buf[44..48] != RZX_TAIL_MAGIC {
        anyhow::bail!("Tail locator RZXE tidak valid atau arsip terpotong");
    }
    let expected = blake3::hash(&buf[0..40]);
    if &buf[40..44] != &expected.as_bytes()[0..4] {
        anyhow::bail!("Checksum tail locator RZX tidak cocok (arsip korup)");
    }
    let index_offset = u64::from_le_bytes(buf[0..8].try_into().unwrap());
    let index_stored_len = u64::from_le_bytes(buf[8..16].try_into().unwrap());
    let recovery_offset = u64::from_le_bytes(buf[16..24].try_into().unwrap());
    let recovery_len = u64::from_le_bytes(buf[24..32].try_into().unwrap());
    let protected_len = u64::from_le_bytes(buf[32..40].try_into().unwrap());

    let idx_end = index_offset
        .checked_add(index_stored_len)
        .ok_or_else(|| anyhow!("Offset indeks RZX overflow"))?;
    let body_end = file_len
        .checked_sub(RZX_TAIL_SIZE as u64)
        .ok_or_else(|| anyhow!("Ukuran file RZX terlalu kecil"))?;

    if index_offset < RZX_HEADER_SIZE as u64
        || index_stored_len == 0
        || index_stored_len as usize > MAX_INDEX_BYTES
        || idx_end > body_end
        || protected_len != idx_end
    {
        anyhow::bail!("Batas indeks pada tail locator RZX tidak valid");
    }

    if recovery_len > 0 {
        let rec_end = recovery_offset
            .checked_add(recovery_len)
            .ok_or_else(|| anyhow!("Offset recovery RZXR overflow"))?;
        if recovery_offset < protected_len || rec_end > body_end {
            anyhow::bail!("Batas recovery trailer pada tail locator RZX tidak valid");
        }
    }

    Ok(RzxTail {
        index_offset,
        index_stored_len,
        recovery_offset,
        recovery_len,
        protected_len,
    })
}

fn file_mtime_secs(path: &Path) -> i64 {
    fs::metadata(path)
        .and_then(|m| m.modified())
        .ok()
        .and_then(|t| t.duration_since(std::time::UNIX_EPOCH).ok())
        .map(|d| d.as_secs() as i64)
        .unwrap_or(0)
}

fn entry_name_from_path(p: &str) -> String {
    let trimmed = p.trim_end_matches('/');
    trimmed.rsplit('/').next().unwrap_or(trimmed).to_string()
}

fn stripe_geometry(stripe_len: u64, recovery_pct: u32) -> (usize, usize, usize) {
    let data_shards: usize = if stripe_len < 64 * 1024 { 20 } else { 100 };
    let parity_shards: usize = ((data_shards * recovery_pct as usize) + 99) / 100;
    let parity_shards = parity_shards.max(1);
    let raw_shard = stripe_len.div_ceil(data_shards as u64).max(2);
    let shard_bytes = (((raw_shard + 63) / 64) * 64) as usize;
    (data_shards, parity_shards, shard_bytes)
}

fn write_u16_le<W: Write>(w: &mut W, v: u16) -> io::Result<()> {
    w.write_all(&v.to_le_bytes())
}

fn write_u32_le<W: Write>(w: &mut W, v: u32) -> io::Result<()> {
    w.write_all(&v.to_le_bytes())
}

fn write_u64_le<W: Write>(w: &mut W, v: u64) -> io::Result<()> {
    w.write_all(&v.to_le_bytes())
}

fn read_u16_le<R: Read>(r: &mut R) -> io::Result<u16> {
    let mut b = [0u8; 2];
    r.read_exact(&mut b)?;
    Ok(u16::from_le_bytes(b))
}

fn read_u32_le<R: Read>(r: &mut R) -> io::Result<u32> {
    let mut b = [0u8; 4];
    r.read_exact(&mut b)?;
    Ok(u32::from_le_bytes(b))
}

fn read_u64_le<R: Read>(r: &mut R) -> io::Result<u64> {
    let mut b = [0u8; 8];
    r.read_exact(&mut b)?;
    Ok(u64::from_le_bytes(b))
}

fn parse_rzxr_header(buf: &[u8; RZX_RECOVERY_HEADER_SIZE]) -> Result<RzxrHeader> {
    if &buf[0..4] != RZX_RECOVERY_MAGIC {
        anyhow::bail!("Magic RZXR tidak cocok");
    }
    let version = u32::from_le_bytes(buf[4..8].try_into().unwrap());
    if version != RZX_RECOVERY_VERSION {
        anyhow::bail!("Versi RZXR tidak didukung: {}", version);
    }
    let expected = blake3::hash(&buf[0..52]);
    if &buf[52..64] != &expected.as_bytes()[0..12] {
        anyhow::bail!("Checksum header RZXR tidak cocok");
    }
    let recovery_pct = u32::from_le_bytes(buf[8..12].try_into().unwrap());
    let protected_len = u64::from_le_bytes(buf[12..20].try_into().unwrap());
    let index_offset = u64::from_le_bytes(buf[20..28].try_into().unwrap());
    let index_stored_len = u64::from_le_bytes(buf[28..36].try_into().unwrap());
    let stripe_max_bytes = u64::from_le_bytes(buf[36..44].try_into().unwrap());
    let num_stripes = u64::from_le_bytes(buf[44..52].try_into().unwrap());
    if recovery_pct == 0
        || recovery_pct > 50
        || protected_len < RZX_HEADER_SIZE as u64
        || stripe_max_bytes == 0
        || num_stripes != protected_len.div_ceil(stripe_max_bytes)
        || index_offset.saturating_add(index_stored_len) != protected_len
    {
        anyhow::bail!("Metadata header RZXR tidak konsisten");
    }
    Ok(RzxrHeader {
        _recovery_pct: recovery_pct,
        protected_len,
        index_offset,
        index_stored_len,
        _stripe_max_bytes: stripe_max_bytes,
        num_stripes,
    })
}

fn write_rzxr_trailer<W: Write>(
    src: &mut File,
    protected_len: u64,
    index_offset: u64,
    index_stored_len: u64,
    recovery_pct: u32,
    w: &mut W,
) -> Result<u64> {
    src.seek(SeekFrom::Start(0))?;
    let num_stripes = protected_len.div_ceil(STRIPE_MAX_BYTES);

    let mut hdr = [0u8; RZX_RECOVERY_HEADER_SIZE];
    hdr[0..4].copy_from_slice(RZX_RECOVERY_MAGIC);
    hdr[4..8].copy_from_slice(&RZX_RECOVERY_VERSION.to_le_bytes());
    hdr[8..12].copy_from_slice(&recovery_pct.to_le_bytes());
    hdr[12..20].copy_from_slice(&protected_len.to_le_bytes());
    hdr[20..28].copy_from_slice(&index_offset.to_le_bytes());
    hdr[28..36].copy_from_slice(&index_stored_len.to_le_bytes());
    hdr[36..44].copy_from_slice(&STRIPE_MAX_BYTES.to_le_bytes());
    hdr[44..52].copy_from_slice(&num_stripes.to_le_bytes());
    let hdr_hash = blake3::hash(&hdr[0..52]);
    hdr[52..64].copy_from_slice(&hdr_hash.as_bytes()[0..12]);
    w.write_all(&hdr)?;

    let mut written = RZX_RECOVERY_HEADER_SIZE as u64;
    let mut remaining = protected_len;
    let mut stripe_buf = Vec::new();

    for _ in 0..num_stripes {
        let stripe_len = remaining.min(STRIPE_MAX_BYTES);
        remaining -= stripe_len;

        let (data_shards, parity_shards, shard_bytes) = stripe_geometry(stripe_len, recovery_pct);
        let total_padded = data_shards * shard_bytes;
        stripe_buf.resize(total_padded, 0);
        stripe_buf[stripe_len as usize..].fill(0);
        src.read_exact(&mut stripe_buf[..stripe_len as usize])?;

        let mut encoder = ReedSolomonEncoder::new(data_shards, parity_shards, shard_bytes)
            .map_err(|e| anyhow!("Gagal inisialisasi encoder Reed-Solomon RZXR: {}", e))?;

        let mut data_hashes = Vec::with_capacity(data_shards * 32);
        for i in 0..data_shards {
            let start = i * shard_bytes;
            let shard = &stripe_buf[start..start + shard_bytes];
            data_hashes.extend_from_slice(blake3::hash(shard).as_bytes());
            encoder
                .add_original_shard(shard)
                .map_err(|e| anyhow!("Encoder shard error: {}", e))?;
        }

        let encoded = encoder
            .encode()
            .map_err(|e| anyhow!("Gagal encode Reed-Solomon RZXR: {}", e))?;

        let mut parity_hashes = Vec::with_capacity(parity_shards * 32);
        let mut parity_bytes = Vec::with_capacity(parity_shards * shard_bytes);
        for rec_shard in encoded.recovery_iter() {
            parity_hashes.extend_from_slice(blake3::hash(rec_shard).as_bytes());
            parity_bytes.extend_from_slice(rec_shard);
        }

        write_u64_le(w, stripe_len)?;
        write_u16_le(w, data_shards as u16)?;
        write_u16_le(w, parity_shards as u16)?;
        write_u32_le(w, shard_bytes as u32)?;
        w.write_all(&data_hashes)?;
        w.write_all(&parity_hashes)?;
        w.write_all(&parity_bytes)?;

        written += 16 + data_hashes.len() as u64 + parity_hashes.len() as u64 + parity_bytes.len() as u64;
    }

    Ok(written)
}

fn flush_solid_block<W: Write>(
    writer: &mut W,
    cursor: &mut u64,
    solid_buf: &mut Vec<u8>,
    solid_all_media: &mut bool,
    mode: CompressionMode,
    cipher: Option<&XChaCha20Poly1305>,
    blocks: &mut Vec<RzxBlockMeta>,
) -> Result<()> {
    if solid_buf.is_empty() {
        return Ok(());
    }
    let block_idx = blocks.len() as u32;
    let raw_len = u32::try_from(solid_buf.len())
        .map_err(|_| anyhow!("Solid block melebihi kapasitas u32"))?;
    let raw_blake3 = Hash32(*blake3::hash(solid_buf).as_bytes());

    let (mut comp_buf, compressed) = match mode {
        CompressionMode::Store => (None, false),
        CompressionMode::FastSmart => {
            if *solid_all_media {
                (None, false)
            } else {
                let comp = rusty_zstd::compress(solid_buf, 3)
                    .map_err(|e| anyhow!("Gagal kompresi Zstd solid block: {:?}", e))?;
                if comp.len() < solid_buf.len() {
                    (Some(comp), true)
                } else {
                    (None, false)
                }
            }
        }
        CompressionMode::Balanced => {
            let comp = rusty_zstd::compress(solid_buf, 9)
                .map_err(|e| anyhow!("Gagal kompresi Zstd solid block: {:?}", e))?;
            if comp.len() < solid_buf.len() {
                (Some(comp), true)
            } else {
                (None, false)
            }
        }
        CompressionMode::Max => {
            let comp = rusty_zstd::compress(solid_buf, 15)
                .map_err(|e| anyhow!("Gagal kompresi Zstd solid block: {:?}", e))?;
            if comp.len() < solid_buf.len() {
                (Some(comp), true)
            } else {
                (None, false)
            }
        }
    };

    let block_flags = u8::from(compressed);
    let block_offset = *cursor;

    let stored_len: u32 = if let Some(c) = cipher {
        let payload: &mut Vec<u8> = match comp_buf.as_mut() {
            Some(cb) => cb,
            None => solid_buf,
        };
        let nonce = XChaCha20Poly1305::generate_nonce(&mut OsRng);
        let aad = block_aad(RZX_VERSION, block_idx);
        c.encrypt_in_place(&nonce, &aad, payload)
            .map_err(|e| anyhow!("Gagal enkripsi XChaCha20Poly1305 solid block: {}", e))?;
        let total = 24usize
            .checked_add(payload.len())
            .and_then(|v| u32::try_from(v).ok())
            .ok_or_else(|| anyhow!("Ukuran block terenkripsi overflow"))?;
        writer.write_all(&raw_len.to_le_bytes())?;
        writer.write_all(&total.to_le_bytes())?;
        writer.write_all(&[block_flags])?;
        writer.write_all(nonce.as_slice())?;
        writer.write_all(payload)?;
        total
    } else {
        let payload: &[u8] = match comp_buf.as_deref() {
            Some(cb) => cb,
            None => solid_buf.as_slice(),
        };
        let total = u32::try_from(payload.len())
            .map_err(|_| anyhow!("Ukuran solid block terkompresi overflow"))?;
        writer.write_all(&raw_len.to_le_bytes())?;
        writer.write_all(&total.to_le_bytes())?;
        writer.write_all(&[block_flags])?;
        writer.write_all(payload)?;
        total
    };

    blocks.push(RzxBlockMeta {
        offset: block_offset,
        stored_len,
        raw_len,
        compressed,
        blake3: raw_blake3,
    });
    *cursor += 9 + stored_len as u64;
    solid_buf.clear();
    *solid_all_media = true;
    Ok(())
}

/// Create a `.rzx` v1 archive with FastCDC + BLAKE3 deduplication, 4 MB solid Zstd blocks,
/// optional Argon2id + XChaCha20-Poly1305 zero-metadata-leak encryption, and optional embedded
/// Striped Reed-Solomon recovery trailer (`RZXR`).
///
/// Returns `(file_count, output_size, dedup_saved_bytes)`.
pub fn create_rzx(
    input_paths: &[PathBuf],
    output_path: &Path,
    mode: CompressionMode,
    password: Option<&str>,
    recovery_percent: i32,
    progress: Option<ProgressFn<'_>>,
    cancel_flag: Option<&AtomicBool>,
) -> Result<(usize, u64, u64)> {
    let (_paths, count, output_size, dedup_saved) = create_rzx_with_split(
        input_paths,
        output_path,
        mode,
        password,
        recovery_percent,
        None,
        progress,
        cancel_flag,
    )?;
    Ok((count, output_size, dedup_saved))
}

/// Create a `.rzx` v1 archive with optional byte-level split volumes (`.rzx.001`, `.rzx.002`, ...).
///
/// Returns `(output_paths, file_count, total_output_size, dedup_saved_bytes)`.
#[allow(clippy::too_many_arguments)]
pub fn create_rzx_with_split(
    input_paths: &[PathBuf],
    output_path: &Path,
    mode: CompressionMode,
    password: Option<&str>,
    recovery_percent: i32,
    split_size_bytes: Option<u64>,
    progress: Option<ProgressFn<'_>>,
    cancel_flag: Option<&AtomicBool>,
) -> Result<(Vec<PathBuf>, usize, u64, u64)> {
    let items = collect_inputs(input_paths)?;
    create_rzx_from_items(
        &items,
        output_path,
        mode,
        password,
        recovery_percent,
        split_size_bytes,
        progress,
        cancel_flag,
    )
}

#[allow(clippy::too_many_arguments)]
fn create_rzx_from_items(
    items: &[(PathBuf, String, bool)],
    output_path: &Path,
    mode: CompressionMode,
    password: Option<&str>,
    recovery_percent: i32,
    split_size_bytes: Option<u64>,
    mut progress: Option<ProgressFn<'_>>,
    cancel_flag: Option<&AtomicBool>,
) -> Result<(Vec<PathBuf>, usize, u64, u64)> {
    if let Some(parent) = output_path.parent().filter(|p| !p.as_os_str().is_empty()) {
        fs::create_dir_all(parent)?;
    }

    let total_files = items.iter().filter(|(_, _, is_dir)| !*is_dir).count() as u64;
    let total_input_bytes: u64 = items
        .iter()
        .filter(|(_, _, is_dir)| !*is_dir)
        .map(|(p, _, _)| fs::metadata(p).map(|m| m.len()).unwrap_or(0))
        .sum();
    let io_buf = adaptive_buf_size(total_input_bytes);

    let pw_opt = password.filter(|s| !s.is_empty());
    let (cipher, salt, m_kib, t_cost, p_cost) = if let Some(pw) = pw_opt {
        let mut s = [0u8; 16];
        getrandom::fill(&mut s)
            .map_err(|e| anyhow!("Gagal menghasilkan salt CSPRNG: {}", e))?;
        let c = derive_cipher(pw, &s, ARGON2_M_KIB, ARGON2_T_COST, ARGON2_P_COST)?;
        (Some(c), s, ARGON2_M_KIB, ARGON2_T_COST, ARGON2_P_COST)
    } else {
        (None, [0u8; 16], 0, 0, 0)
    };

    let has_recovery = recovery_percent != 0;
    let flags = FLAG_DEDUP
        | if cipher.is_some() { FLAG_ENCRYPTED } else { 0 }
        | if has_recovery { FLAG_RECOVERY } else { 0 };
    let codec = if mode == CompressionMode::Store {
        CODEC_STORE
    } else {
        CODEC_ZSTD
    };

    let header = RzxHeaderFields {
        version: RZX_VERSION,
        flags,
        codec,
        argon2_m_kib: m_kib,
        argon2_t_cost: t_cost,
        argon2_p_cost: p_cost,
        salt,
        solid_block_size: DEFAULT_SOLID_BLOCK_SIZE,
    };

    let tmp_path = temp_path_for(output_path);
    let mut guard = TempGuard(Some(tmp_path.clone()));

    let mut file = OpenOptions::new()
        .create(true)
        .truncate(true)
        .read(true)
        .write(true)
        .open(&tmp_path)?;
    advise_sequential(&file);
    let mut writer = BufWriter::with_capacity(io_buf, file);

    writer.write_all(&serialize_header(&header))?;
    let mut cursor = RZX_HEADER_SIZE as u64;

    let mut blocks: Vec<RzxBlockMeta> = Vec::new();
    let mut chunks: Vec<RzxChunkMeta> = Vec::new();
    let mut chunk_map: HashMap<[u8; 32], u32> = HashMap::new();
    let mut entries: Vec<RzxEntryMeta> = Vec::with_capacity(items.len());

    let mut solid_buf: Vec<u8> = Vec::with_capacity(DEFAULT_SOLID_BLOCK_SIZE as usize);
    let mut solid_all_media = true;
    let mut total_raw_bytes = 0u64;
    let mut unique_chunk_bytes = 0u64;
    let mut done_files = 0u64;

    for (src_path, raw_arc_name, is_dir) in items {
        check_cancel_and_progress(
            &mut progress,
            cancel_flag,
            done_files,
            total_files.max(1),
            raw_arc_name,
        )?;

        let norm_path = normalize_entry_path(raw_arc_name);
        if norm_path.is_empty() {
            continue;
        }
        let mtime = file_mtime_secs(src_path);

        if *is_dir {
            entries.push(RzxEntryMeta {
                path: norm_path,
                is_dir: true,
                size: 0,
                mtime,
                blake3: Hash32([0u8; 32]),
                chunk_indices: Vec::new(),
            });
            continue;
        }

        let file_is_media = is_already_compressed(src_path);
        let src_file = open_sequential(src_path)
            .with_context(|| format!("Gagal membuka file input: {}", src_path.display()))?;
        let reader = BufReader::with_capacity(256 * 1024, src_file);
        let cdc = StreamCDC::with_level(
            reader,
            CDC_MIN_SIZE,
            CDC_AVG_SIZE,
            CDC_MAX_SIZE,
            Normalization::Level1,
        );

        let mut file_hasher = blake3::Hasher::new();
        let mut file_size = 0u64;
        let mut entry_chunk_indices = Vec::new();

        for chunk_res in cdc {
            if cancel_flag.map_or(false, |f| f.load(Ordering::Relaxed)) {
                anyhow::bail!("{}", CANCELLED_ERR_MARKER);
            }
            let chunk = chunk_res.map_err(|e| anyhow!("FastCDC error pada {}: {}", norm_path, e))?;
            file_hasher.update(&chunk.data);
            file_size += chunk.length as u64;
            total_raw_bytes += chunk.length as u64;

            let chunk_hash = *blake3::hash(&chunk.data).as_bytes();
            if let Some(&existing_idx) = chunk_map.get(&chunk_hash) {
                entry_chunk_indices.push(existing_idx);
            } else {
                if solid_buf.len() + chunk.data.len() > DEFAULT_SOLID_BLOCK_SIZE as usize
                    && !solid_buf.is_empty()
                {
                    flush_solid_block(
                        &mut writer,
                        &mut cursor,
                        &mut solid_buf,
                        &mut solid_all_media,
                        mode,
                        cipher.as_ref(),
                        &mut blocks,
                    )?;
                }

                let offset_in_block = solid_buf.len() as u32;
                let current_block_idx = blocks.len() as u32;
                solid_buf.extend_from_slice(&chunk.data);
                solid_all_media &= file_is_media;
                unique_chunk_bytes += chunk.length as u64;

                let chunk_idx = u32::try_from(chunks.len())
                    .map_err(|_| anyhow!("Jumlah chunk RZX melebihi batas u32"))?;
                chunks.push(RzxChunkMeta {
                    blake3: Hash32(chunk_hash),
                    block_idx: current_block_idx,
                    offset_in_block,
                    len: chunk.length as u32,
                });
                chunk_map.insert(chunk_hash, chunk_idx);
                entry_chunk_indices.push(chunk_idx);
            }
        }

        let file_blake3 = Hash32(*file_hasher.finalize().as_bytes());
        entries.push(RzxEntryMeta {
            path: norm_path.clone(),
            is_dir: false,
            size: file_size,
            mtime,
            blake3: file_blake3,
            chunk_indices: entry_chunk_indices,
        });

        done_files += 1;
        check_cancel_and_progress(
            &mut progress,
            cancel_flag,
            done_files,
            total_files.max(1),
            &norm_path,
        )?;
    }

    flush_solid_block(
        &mut writer,
        &mut cursor,
        &mut solid_buf,
        &mut solid_all_media,
        mode,
        cipher.as_ref(),
        &mut blocks,
    )?;

    check_cancel_and_progress(
        &mut progress,
        cancel_flag,
        done_files,
        total_files.max(1),
        "index",
    )?;

    let dedup_saved_bytes = total_raw_bytes.saturating_sub(unique_chunk_bytes);
    let footer = RzxFooterIndex {
        blocks,
        chunks,
        entries,
        stats: RzxStats {
            total_raw_bytes,
            unique_chunk_bytes,
            dedup_saved_bytes,
        },
    };
    let json_bytes = serde_json::to_vec(&footer)?;
    let mut idx_payload = rusty_zstd::compress(&json_bytes, 3)
        .map_err(|e| anyhow!("Gagal kompresi Footer Index RZX: {:?}", e))?;

    let index_offset = cursor;
    let index_stored_len: u64 = if let Some(ref c) = cipher {
        let nonce = XChaCha20Poly1305::generate_nonce(&mut OsRng);
        c.encrypt_in_place(&nonce, &index_aad(RZX_VERSION), &mut idx_payload)
            .map_err(|e| anyhow!("Gagal enkripsi Footer Index RZX: {}", e))?;
        writer.write_all(nonce.as_slice())?;
        writer.write_all(&idx_payload)?;
        (24 + idx_payload.len()) as u64
    } else {
        writer.write_all(&idx_payload)?;
        idx_payload.len() as u64
    };
    cursor += index_stored_len;
    let protected_len = cursor;

    writer.flush()?;

    let (recovery_offset, recovery_len) = if let Some(pct) =
        resolve_recovery_percent(recovery_percent, protected_len)
    {
        check_cancel_and_progress(
            &mut progress,
            cancel_flag,
            done_files,
            total_files.max(1),
            "recovery",
        )?;
        let mut rec_src = open_sequential(&tmp_path)?;
        let rec_len = write_rzxr_trailer(
            &mut rec_src,
            protected_len,
            index_offset,
            index_stored_len,
            pct,
            &mut writer,
        )?;
        (protected_len, rec_len)
    } else {
        (0u64, 0u64)
    };

    let tail = RzxTail {
        index_offset,
        index_stored_len,
        recovery_offset,
        recovery_len,
        protected_len,
    };
    writer.write_all(&serialize_tail(&tail))?;
    writer.flush()?;

    file = writer
        .into_inner()
        .map_err(|e| anyhow!("Gagal flush writer RZX: {}", e.error()))?;
    file.sync_all()?;
    drop(file);

    check_cancel_and_progress(
        &mut progress,
        cancel_flag,
        done_files,
        total_files.max(1),
        "commit",
    )?;

    if let Some(part_size) = split_size_bytes.filter(|&s| s > 0) {
        let total_len = fs::metadata(&tmp_path)?.len();
        let mut src = open_sequential(&tmp_path)?;
        let mut out_writer =
            ArchiveOutputWriter::new(output_path, Some(part_size), adaptive_buf_size(total_len))?;
        std::io::copy(&mut src, &mut out_writer)?;
        drop(src);
        let (final_paths, output_size) = out_writer.commit()?;
        let _ = fs::remove_file(&tmp_path);
        guard.disarm();
        Ok((final_paths, done_files as usize, output_size, dedup_saved_bytes))
    } else {
        if output_path.exists() {
            let _ = fs::remove_file(output_path);
        }
        fs::rename(&tmp_path, output_path)?;
        guard.disarm();

        let output_size = fs::metadata(output_path)?.len();
        Ok((
            vec![output_path.to_path_buf()],
            done_files as usize,
            output_size,
            dedup_saved_bytes,
        ))
    }
}

struct OpenedRzx {
    file: ArchiveReader,
    header: RzxHeader,
    cipher: Option<XChaCha20Poly1305>,
    footer: RzxFooterIndex,
}

fn open_header_and_tail(path: &Path) -> Result<(ArchiveReader, u64, RzxHeader, RzxTail)> {
    let (mut file, file_len) = ArchiveReader::open(path)
        .with_context(|| format!("Gagal membuka arsip RZX: {}", path.display()))?;
    if file_len < (RZX_HEADER_SIZE + RZX_TAIL_SIZE) as u64 {
        anyhow::bail!("File arsip RZX terpotong atau terlalu kecil");
    }

    let mut hdr_buf = [0u8; RZX_HEADER_SIZE];
    file.read_exact(&mut hdr_buf)?;
    let header = parse_header(&hdr_buf)?;

    file.seek(SeekFrom::End(-(RZX_TAIL_SIZE as i64)))?;
    let mut tail_buf = [0u8; RZX_TAIL_SIZE];
    file.read_exact(&mut tail_buf)?;
    let tail = parse_tail(&tail_buf, file_len)?;

    Ok((file, file_len, header, tail))
}

fn open_rzx(path: &Path, password: Option<&str>) -> Result<OpenedRzx> {
    let (mut file, _file_len, header, tail) = open_header_and_tail(path)?;
    let is_encrypted = (header.flags & FLAG_ENCRYPTED) != 0;

    let cipher = if is_encrypted {
        let pw = password
            .filter(|s| !s.is_empty())
            .ok_or_else(|| anyhow!("Password required: arsip RZX terenkripsi"))?;
        Some(derive_cipher(
            pw,
            &header.salt,
            header.argon2_m_kib,
            header.argon2_t_cost,
            header.argon2_p_cost,
        )?)
    } else {
        None
    };

    file.seek(SeekFrom::Start(tail.index_offset))?;
    let mut idx_buf = vec![0u8; tail.index_stored_len as usize];
    file.read_exact(&mut idx_buf)?;

    if let Some(ref c) = cipher {
        if idx_buf.len() < 24 + 16 {
            anyhow::bail!("Indeks terenkripsi RZX terpotong atau rusak");
        }
        let nonce = *XNonce::from_slice(&idx_buf[..24]);
        idx_buf.copy_within(24.., 0);
        idx_buf.truncate(idx_buf.len() - 24);
        c.decrypt_in_place(&nonce, &index_aad(header.version), &mut idx_buf)
            .map_err(|_| {
                anyhow!("Invalid password or corrupt encrypted RZX archive (gagal dekripsi indeks)")
            })?;
    }

    let json_bytes = rusty_zstd::decompress_with_limit(
        &idx_buf,
        rusty_zstd::DecompressOptions::default(),
        MAX_INDEX_BYTES,
    )
    .map_err(|e| anyhow!("Gagal dekompresi Footer Index RZX: {:?}", e))?;
    let footer: RzxFooterIndex =
        serde_json::from_slice(&json_bytes).context("Footer Index RZX JSON tidak valid")?;
    footer.validate()?;

    Ok(OpenedRzx {
        file,
        header,
        cipher,
        footer,
    })
}

/// Fast structure-only check for >=50 MB auto-verify.
pub fn verify_rzx_structure(path: &Path, password: Option<&str>) -> Result<()> {
    let _ = open_rzx(path, password)?;
    Ok(())
}

/// Fast `< 50 ms` listing of `.rzx` entries from Header + Tail Locator + Footer Index.
pub fn list_rzx(path: &Path, password: Option<&str>) -> Result<Vec<ArchiveEntry>> {
    let opened = open_rzx(path, password)?;
    let is_encrypted = (opened.header.flags & FLAG_ENCRYPTED) != 0;
    let mut out = Vec::with_capacity(opened.footer.entries.len());

    for entry in &opened.footer.entries {
        let norm = normalize_entry_path(&entry.path);
        if norm.is_empty() {
            continue;
        }
        let compressed_size = if entry.is_dir || entry.size == 0 {
            0
        } else {
            let mut est = 0u64;
            for &c_idx in &entry.chunk_indices {
                let c = &opened.footer.chunks[c_idx as usize];
                let b = &opened.footer.blocks[c.block_idx as usize];
                let part = (c.len as u64)
                    .saturating_mul(b.stored_len as u64)
                    / (b.raw_len.max(1) as u64);
                est = est.saturating_add(part);
            }
            est
        };
        out.push(ArchiveEntry {
            name: entry_name_from_path(&norm),
            path: norm,
            is_dir: entry.is_dir,
            size: entry.size,
            compressed_size,
            encrypted: is_encrypted,
            modified: entry.mtime,
        });
    }
    Ok(out)
}

fn load_solid_block(
    file: &mut ArchiveReader,
    version: u16,
    block_idx: u32,
    meta: &RzxBlockMeta,
    cipher: Option<&XChaCha20Poly1305>,
) -> Result<Vec<u8>> {
    file.seek(SeekFrom::Start(meta.offset))?;
    let mut frame_hdr = [0u8; 9];
    file.read_exact(&mut frame_hdr)?;
    let raw_len = u32::from_le_bytes(frame_hdr[0..4].try_into().unwrap());
    let stored_len = u32::from_le_bytes(frame_hdr[4..8].try_into().unwrap());
    let block_flags = frame_hdr[8];
    let frame_compressed = (block_flags & 1) != 0;

    if raw_len != meta.raw_len || stored_len != meta.stored_len || frame_compressed != meta.compressed {
        anyhow::bail!("Frame header solid block {} tidak cocok (arsip korup)", block_idx);
    }
    if stored_len as usize > MAX_SOLID_BLOCK_BYTES + 64
        || raw_len as usize > MAX_SOLID_BLOCK_BYTES
    {
        anyhow::bail!("Ukuran solid block {} melebihi batas", block_idx);
    }

    let mut payload = vec![0u8; stored_len as usize];
    file.read_exact(&mut payload)?;

    if let Some(c) = cipher {
        if payload.len() < 24 + 16 {
            anyhow::bail!("Payload solid block {} terenkripsi terlalu pendek", block_idx);
        }
        let nonce = *XNonce::from_slice(&payload[..24]);
        payload.copy_within(24.., 0);
        payload.truncate(payload.len() - 24);
        c.decrypt_in_place(&nonce, &block_aad(version, block_idx), &mut payload)
            .map_err(|_| {
                anyhow!("Dekripsi solid block {} gagal (password salah atau data korup)", block_idx)
            })?;
    }

    let raw = if meta.compressed {
        rusty_zstd::decompress_with_limit(
            &payload,
            rusty_zstd::DecompressOptions::default(),
            meta.raw_len as usize,
        )
        .map_err(|e| anyhow!("Gagal dekompresi solid block {}: {:?}", block_idx, e))?
    } else {
        payload
    };

    if raw.len() != meta.raw_len as usize {
        anyhow::bail!(
            "Panjang solid block {} setelah dekompresi tidak cocok ({} != {})",
            block_idx,
            raw.len(),
            meta.raw_len
        );
    }

    if blake3::hash(&raw).as_bytes() != &meta.blake3.0 {
        anyhow::bail!("Checksum BLAKE3 solid block {} gagal (data korup)", block_idx);
    }

    Ok(raw)
}

struct SolidBlockCache {
    capacity: usize,
    order: VecDeque<u32>,
    map: HashMap<u32, Vec<u8>>,
}

impl SolidBlockCache {
    fn new(capacity: usize) -> Self {
        Self {
            capacity: capacity.max(1),
            order: VecDeque::with_capacity(capacity.max(1)),
            map: HashMap::with_capacity(capacity.max(1)),
        }
    }

    fn get_or_load(
        &mut self,
        opened: &mut OpenedRzx,
        block_idx: u32,
    ) -> Result<&[u8]> {
        if !self.map.contains_key(&block_idx) {
            let meta = opened
                .footer
                .blocks
                .get(block_idx as usize)
                .ok_or_else(|| anyhow!("Solid block {} tidak ditemukan", block_idx))?;
            let data = load_solid_block(
                &mut opened.file,
                opened.header.version,
                block_idx,
                meta,
                opened.cipher.as_ref(),
            )?;
            if self.map.len() >= self.capacity {
                if let Some(evict_idx) = self.order.pop_front() {
                    self.map.remove(&evict_idx);
                }
            }
            self.order.push_back(block_idx);
            self.map.insert(block_idx, data);
        }
        Ok(&self.map[&block_idx])
    }
}

fn write_entry_from_cache(
    opened: &mut OpenedRzx,
    cache: &mut SolidBlockCache,
    entry: &RzxEntryMeta,
    out_path: &Path,
    cancel_flag: Option<&AtomicBool>,
) -> Result<()> {
    if let Some(parent) = out_path.parent() {
        fs::create_dir_all(parent)?;
    }
    let tmp = temp_path_for(out_path);
    let mut guard = TempGuard(Some(tmp.clone()));
    let buf_sz = adaptive_buf_size(entry.size);

    let write_res: Result<()> = (|| {
        let out_file = File::create(&tmp)?;
        advise_sequential(&out_file);
        let mut w = BufWriter::with_capacity(buf_sz, out_file);
        let mut hasher = blake3::Hasher::new();
        let mut written = 0u64;

        for &c_idx in &entry.chunk_indices {
            if cancel_flag.map_or(false, |f| f.load(Ordering::Relaxed)) {
                anyhow::bail!("{}", CANCELLED_ERR_MARKER);
            }
            let chunk = opened.footer.chunks[c_idx as usize];
            let block_bytes = cache.get_or_load(opened, chunk.block_idx)?;
            let start = chunk.offset_in_block as usize;
            let end = start + chunk.len as usize;
            let slice = &block_bytes[start..end];
            hasher.update(slice);
            w.write_all(slice)?;
            written += slice.len() as u64;
        }

        if written != entry.size {
            anyhow::bail!("Ukuran ekstrak '{}' tidak cocok", entry.path);
        }
        if hasher.finalize().as_bytes() != &entry.blake3.0 {
            anyhow::bail!("Checksum BLAKE3 file '{}' gagal setelah ekstraksi", entry.path);
        }

        w.flush()?;
        Ok(())
    })();

    write_res?;
    if out_path.exists() {
        let _ = fs::remove_file(out_path);
    }
    fs::rename(&tmp, out_path)?;
    guard.disarm();
    Ok(())
}

fn extract_rzx_all_inner(
    path: &Path,
    dest_dir: &Path,
    password: Option<&str>,
    overwrite: bool,
    mut progress: Option<ProgressFn<'_>>,
    cancel_flag: Option<&AtomicBool>,
) -> Result<usize> {
    fs::create_dir_all(dest_dir)?;
    let mut opened = open_rzx(path, password)?;
    let mut cache = SolidBlockCache::new(BLOCK_CACHE_CAPACITY);

    let total_files = opened
        .footer
        .entries
        .iter()
        .filter(|e| !e.is_dir)
        .count() as u64;
    let mut done_files = 0u64;
    let mut extracted = 0usize;
    let mut written_paths: Vec<PathBuf> = Vec::new();

    let entries = opened.footer.entries.clone();
    let res: Result<()> = (|| {
        for entry in &entries {
            let norm = normalize_entry_path(&entry.path);
            if norm.is_empty() {
                continue;
            }
            let out_path = safe_join(dest_dir, &norm)?;
            if entry.is_dir {
                fs::create_dir_all(&out_path)?;
                continue;
            }

            check_cancel_and_progress(
                &mut progress,
                cancel_flag,
                done_files,
                total_files.max(1),
                &norm,
            )?;

            if !overwrite && out_path.exists() {
                done_files += 1;
                check_cancel_and_progress(
                    &mut progress,
                    cancel_flag,
                    done_files,
                    total_files.max(1),
                    &norm,
                )?;
                continue;
            }

            // Verified resume: if an identical file (exact size + BLAKE3) is already on disk,
            // skip extracting it instead of restarting from scratch after an interruption.
            if overwrite && out_path.is_file() {
                let already_valid = fs::metadata(&out_path)
                    .map(|m| m.len() == entry.size)
                    .unwrap_or(false)
                    && crate::archive::hash_file_fast(&out_path)
                        .map(|(hex, _)| {
                            hex.as_bytes() == blake3::Hash::from(entry.blake3.0).to_hex().as_bytes()
                        })
                        .unwrap_or(false);
                if already_valid {
                    extracted += 1;
                    done_files += 1;
                    check_cancel_and_progress(
                        &mut progress,
                        cancel_flag,
                        done_files,
                        total_files.max(1),
                        &norm,
                    )?;
                    continue;
                }
            }

            write_entry_from_cache(&mut opened, &mut cache, entry, &out_path, cancel_flag)?;
            written_paths.push(out_path);
            extracted += 1;
            done_files += 1;
            check_cancel_and_progress(
                &mut progress,
                cancel_flag,
                done_files,
                total_files.max(1),
                &norm,
            )?;
        }
        Ok(())
    })();

    if let Err(e) = res {
        // Keep already-verified extracted files on cancel or I/O interruption so a subsequent
        // extract resumes seamlessly instead of restarting from 0. Each entry is written
        // atomically via `.tmp` and BLAKE3-verified before rename inside write_entry_from_cache.
        let _ = written_paths;
        return Err(e);
    }

    Ok(extracted)
}

/// Extract all entries from `.rzx` with 100% BLAKE3 verification, path-traversal protection,
/// and optional automatic in-place Striped Reed-Solomon self-healing (`auto_heal`).
pub fn extract_rzx_all(
    path: &Path,
    dest_dir: &Path,
    password: Option<&str>,
    auto_heal: bool,
    overwrite: bool,
    mut progress: Option<ProgressFn<'_>>,
    cancel_flag: Option<&AtomicBool>,
) -> Result<ExtractProOutcome> {
    let first_err = match extract_rzx_all_inner(
        path,
        dest_dir,
        password,
        overwrite,
        progress.as_deref_mut().map(|p| p as ProgressFn<'_>),
        cancel_flag,
    ) {
        Ok(count) => {
            return Ok(ExtractProOutcome {
                extracted_count: count,
                healed: false,
                heal_message: None,
            })
        }
        Err(e) => e,
    };

    if first_err.to_string().contains(CANCELLED_ERR_MARKER) || !auto_heal {
        return Err(first_err);
    }

    // Attempt embedded Reed-Solomon repair; if 0 shards were corrupted, failure was wrong password/etc.
    match repair_rzx(path) {
        Ok(stats) if stats.repaired_shards > 0 => {
            let count = extract_rzx_all_inner(
                path,
                dest_dir,
                password,
                overwrite,
                progress,
                cancel_flag,
            )?;
            Ok(ExtractProOutcome {
                extracted_count: count,
                healed: true,
                heal_message: Some(format!(
                    "Diperbaiki otomatis dengan Embedded Reed-Solomon RZXR ({} shard dipulihkan)",
                    stats.repaired_shards
                )),
            })
        }
        _ => Err(first_err),
    }
}

/// True random-access extraction of a single entry from `.rzx` (only reads/decompresses the
/// specific solid block(s) referenced by `entry.chunk_indices`).
pub fn extract_rzx_single(
    path: &Path,
    entry_path: &str,
    dest_dir: &Path,
    password: Option<&str>,
) -> Result<PathBuf> {
    fs::create_dir_all(dest_dir)?;
    let target_norm = normalize_entry_path(entry_path);
    let mut opened = open_rzx(path, password)?;
    let entry = opened
        .footer
        .entries
        .iter()
        .find(|e| !e.is_dir && normalize_entry_path(&e.path) == target_norm)
        .cloned()
        .ok_or_else(|| anyhow!("Entri tidak ditemukan di RZX: {}", entry_path))?;

    let out_path = safe_join(dest_dir, &target_norm)?;
    let mut cache = SolidBlockCache::new(BLOCK_CACHE_CAPACITY);
    write_entry_from_cache(&mut opened, &mut cache, &entry, &out_path, None)?;
    Ok(out_path)
}

/// Random-access extraction of multiple selected `.rzx` entries sharing one Argon2id key derivation
/// and solid block cache.
pub(crate) fn extract_rzx_selected(
    path: &Path,
    target_files: &[String],
    dirs_to_create: &[String],
    dest_dir: &Path,
    password: Option<&str>,
    overwrite: bool,
) -> Result<Vec<String>> {
    fs::create_dir_all(dest_dir)?;
    for dir_rel in dirs_to_create {
        let dir_path = safe_join(dest_dir, dir_rel)?;
        fs::create_dir_all(&dir_path)?;
    }
    if target_files.is_empty() {
        return Ok(Vec::new());
    }

    let mut opened = open_rzx(path, password)?;
    let mut entry_map: HashMap<String, RzxEntryMeta> = HashMap::new();
    for entry in &opened.footer.entries {
        if !entry.is_dir {
            let norm = normalize_entry_path(&entry.path);
            if !norm.is_empty() {
                entry_map.insert(norm, entry.clone());
            }
        }
    }

    let mut cache = SolidBlockCache::new(BLOCK_CACHE_CAPACITY);
    let mut extracted = Vec::with_capacity(target_files.len());

    for rel in target_files {
        let norm = normalize_entry_path(rel);
        let entry = entry_map
            .get(&norm)
            .ok_or_else(|| anyhow!("Entri tidak ditemukan di RZX: {}", rel))?;
        let out_path = safe_join(dest_dir, &norm)?;
        if !overwrite && out_path.exists() {
            continue;
        }
        write_entry_from_cache(&mut opened, &mut cache, entry, &out_path, None)?;
        extracted.push(out_path.to_string_lossy().into_owned());
    }

    Ok(extracted)
}

struct DeleteMatcher {
    norm: String,
    dir_only: bool,
    prefix: String,
}

fn build_delete_matchers(delete_entries: &[String]) -> Vec<DeleteMatcher> {
    let mut out = Vec::new();
    for d in delete_entries {
        let dir_only = d.ends_with('/') || d.ends_with('\\');
        let norm = normalize_entry_path(d).trim_end_matches('/').to_string();
        if !norm.is_empty() {
            let prefix = format!("{}/", norm);
            out.push(DeleteMatcher {
                norm,
                dir_only,
                prefix,
            });
        }
    }
    out
}

fn apply_rename(
    norm: &str,
    exact_renames: &HashMap<String, String>,
    prefix_renames: &[(String, String)],
) -> (String, bool) {
    if let Some(new_name) = exact_renames.get(norm) {
        return (new_name.clone(), true);
    }
    for (old_pref, new_dir) in prefix_renames {
        if let Some(rest) = norm.strip_prefix(old_pref.as_str()) {
            return (format!("{}/{}", new_dir, rest), true);
        }
    }
    (norm.to_string(), false)
}

pub(crate) fn modify_rzx_with_count(
    archive_path: &Path,
    add_paths: &[PathBuf],
    delete_entries: &[String],
    rename_entries: &[(String, String)],
    password: Option<&str>,
    recovery_percent: Option<u8>,
) -> Result<(usize, usize)> {
    if !archive_path.exists() {
        anyhow::bail!("Arsip RZX tidak ditemukan: {}", archive_path.display());
    }

    let delete_matchers = build_delete_matchers(delete_entries);

    let mut exact_renames: HashMap<String, String> = HashMap::new();
    let mut prefix_renames: Vec<(String, String)> = Vec::new();
    for (old_raw, new_raw) in rename_entries {
        let old_norm = normalize_entry_path(old_raw).trim_end_matches('/').to_string();
        let new_norm = normalize_entry_path(new_raw).trim_end_matches('/').to_string();
        if !old_norm.is_empty() && !new_norm.is_empty() && old_norm != new_norm {
            let _ = safe_join(Path::new("."), &new_norm)?;
            exact_renames.insert(old_norm.clone(), new_norm.clone());
            prefix_renames.push((format!("{}/", old_norm), new_norm));
        }
    }
    prefix_renames.sort_by(|a, b| b.0.len().cmp(&a.0.len()));

    let add_items = collect_inputs(add_paths)?;
    let add_file_names: HashSet<String> = add_items
        .iter()
        .filter(|(_, _, is_dir)| !*is_dir)
        .map(|(_, name, _)| normalize_entry_path(name).trim_end_matches('/').to_string())
        .collect();
    let add_dir_names: HashSet<String> = add_items
        .iter()
        .filter(|(_, _, is_dir)| *is_dir)
        .map(|(_, name, _)| normalize_entry_path(name).trim_end_matches('/').to_string())
        .collect();

    let (work_dir, _work_guard) = create_rzx_work_dir(archive_path, "rzx_mod")?;

    let (had_recovery, mode, surviving_items, mut modified_count) = {
        let mut opened = open_rzx(archive_path, password)?;
        let had_recovery = (opened.header.flags & FLAG_RECOVERY) != 0;
        let mode = if opened.header._codec == CODEC_STORE {
            CompressionMode::Store
        } else {
            CompressionMode::Balanced
        };
        let existing_entries = opened.footer.entries.clone();
        let mut cache = SolidBlockCache::new(BLOCK_CACHE_CAPACITY);

        let mut mod_count = 0usize;
        let mut surviving_dirs: Vec<(RzxEntryMeta, String, bool)> = Vec::new();
        let mut surviving_files: Vec<(RzxEntryMeta, String, bool)> = Vec::new();

        for entry in existing_entries {
            let e_norm = normalize_entry_path(&entry.path).trim_end_matches('/').to_string();
            if e_norm.is_empty() {
                continue;
            }
            let is_deleted = delete_matchers.iter().any(|m| {
                (!m.dir_only && e_norm == m.norm)
                    || (m.dir_only && entry.is_dir && e_norm == m.norm)
                    || e_norm.starts_with(&m.prefix)
            });
            if is_deleted {
                mod_count += 1;
                continue;
            }

            let (target_norm, was_renamed) = apply_rename(&e_norm, &exact_renames, &prefix_renames);
            if entry.is_dir {
                surviving_dirs.push((entry, target_norm, was_renamed));
            } else {
                surviving_files.push((entry, target_norm, was_renamed));
            }
        }

        // Prefer renamed entries over unrenamed collisions when deduplicating targets
        surviving_files.sort_by_key(|(_, _, renamed)| !*renamed);

        let mut items: Vec<(PathBuf, String, bool)> = Vec::new();
        let mut seen_dirs: HashSet<String> = HashSet::new();
        for (_entry, target_norm, was_renamed) in surviving_dirs {
            if add_dir_names.contains(&target_norm) || !seen_dirs.insert(target_norm.clone()) {
                continue;
            }
            if was_renamed {
                mod_count += 1;
            }
            let dir_path = safe_join(&work_dir, &target_norm)?;
            fs::create_dir_all(&dir_path)?;
            items.push((dir_path, target_norm, true));
        }

        let mut seen_files: HashSet<String> = HashSet::new();
        for (entry, target_norm, was_renamed) in surviving_files {
            if add_file_names.contains(&target_norm) || !seen_files.insert(target_norm.clone()) {
                continue;
            }
            if was_renamed {
                mod_count += 1;
            }
            let out_path = safe_join(&work_dir, &target_norm)?;
            write_entry_from_cache(&mut opened, &mut cache, &entry, &out_path, None)?;
            items.push((out_path, target_norm, false));
        }

        (had_recovery, mode, items, mod_count)
    };

    let mut final_items = surviving_items;
    let mut final_dirs: HashSet<String> = final_items
        .iter()
        .filter(|(_, _, is_dir)| *is_dir)
        .map(|(_, p, _)| p.clone())
        .collect();
    let mut final_files: HashSet<String> = final_items
        .iter()
        .filter(|(_, _, is_dir)| !*is_dir)
        .map(|(_, p, _)| p.clone())
        .collect();

    for (src_path, raw_name, is_dir) in add_items {
        let norm = normalize_entry_path(&raw_name).trim_end_matches('/').to_string();
        if norm.is_empty() {
            continue;
        }
        if is_dir {
            if final_dirs.insert(norm.clone()) {
                final_items.push((src_path, norm, true));
                modified_count += 1;
            }
        } else if final_files.insert(norm.clone()) {
            final_items.push((src_path, norm, false));
            modified_count += 1;
        }
    }

    let rec_pct = recovery_percent.unwrap_or(if had_recovery { 5 } else { 0 }) as i32;
    let (_paths, file_count, _output_size, _saved) = create_rzx_from_items(
        &final_items,
        archive_path,
        mode,
        password,
        rec_pct,
        None,
        None,
        None,
    )?;

    Ok((modified_count, file_count))
}

/// Edit an existing `.rzx` archive atomically (delete, rename, and/or add files/folders) while
/// preserving optional encryption and Reed-Solomon recovery parity.
pub fn modify_rzx(
    archive_path: &Path,
    add_files: &[String],
    delete_entries: &[String],
    rename_entries: &[(String, String)],
    password: Option<&str>,
    recovery_percent: Option<u8>,
) -> std::result::Result<String, String> {
    let add_paths: Vec<PathBuf> = add_files.iter().map(PathBuf::from).collect();
    let (_modified_count, file_count) = modify_rzx_with_count(
        archive_path,
        &add_paths,
        delete_entries,
        rename_entries,
        password,
        recovery_percent,
    )
    .map_err(|e| e.to_string())?;
    Ok(format!("Updated .rzx archive ({} files)", file_count))
}

/// Random-access text preview returning `(text, truncated)` for in-app viewer / `archive::read_entry_text`.
pub fn read_rzx_entry_text_limited(
    path: &Path,
    entry_path: &str,
    password: Option<&str>,
    max_bytes: usize,
) -> Result<(String, bool)> {
    let cap = max_bytes.clamp(1, 16 * 1024 * 1024);
    let target_norm = normalize_entry_path(entry_path);
    let mut opened = open_rzx(path, password)?;
    let entry = opened
        .footer
        .entries
        .iter()
        .find(|e| !e.is_dir && normalize_entry_path(&e.path) == target_norm)
        .cloned()
        .ok_or_else(|| anyhow!("Entri tidak ditemukan di RZX: {}", entry_path))?;

    let truncated = entry.size > cap as u64;
    let target_len = (entry.size.min(cap as u64)) as usize;
    let mut buf = Vec::with_capacity(target_len.min(64 * 1024));
    let mut cache = SolidBlockCache::new(BLOCK_CACHE_CAPACITY);

    for &c_idx in &entry.chunk_indices {
        if buf.len() >= target_len {
            break;
        }
        let chunk = opened.footer.chunks[c_idx as usize].clone();
        let block_bytes = cache.get_or_load(&mut opened, chunk.block_idx)?;
        let start = chunk.offset_in_block as usize;
        let end = start + chunk.len as usize;
        let slice = &block_bytes[start..end];
        let rem = target_len - buf.len();
        buf.extend_from_slice(&slice[..slice.len().min(rem)]);
    }

    Ok((decode_utf8_lossy_clean(buf, truncated), truncated))
}

/// Random-access UTF-8 text preview returning the decoded `String`.
pub fn read_rzx_entry_text(
    path: &Path,
    entry_path: &str,
    password: Option<&str>,
    max_bytes: usize,
) -> Result<String> {
    read_rzx_entry_text_limited(path, entry_path, password, max_bytes).map(|(s, _)| s)
}

/// Verify integrity of all solid blocks and every file's BLAKE3 hash inside `.rzx`.
/// Returns the number of verified files.
pub fn test_rzx(path: &Path, password: Option<&str>) -> Result<usize> {
    let mut opened = open_rzx(path, password)?;
    let mut cache = SolidBlockCache::new(BLOCK_CACHE_CAPACITY);

    let block_count = opened.footer.blocks.len();
    for b_idx in 0..block_count {
        let _ = cache.get_or_load(&mut opened, b_idx as u32)?;
    }

    let entries = opened.footer.entries.clone();
    let mut checked = 0usize;
    for entry in &entries {
        if entry.is_dir {
            continue;
        }
        let mut hasher = blake3::Hasher::new();
        let mut total = 0u64;
        for &c_idx in &entry.chunk_indices {
            let chunk = opened.footer.chunks[c_idx as usize];
            let block_bytes = cache.get_or_load(&mut opened, chunk.block_idx)?;
            let start = chunk.offset_in_block as usize;
            let end = start + chunk.len as usize;
            let slice = &block_bytes[start..end];
            hasher.update(slice);
            total += slice.len() as u64;
        }
        if total != entry.size || hasher.finalize().as_bytes() != &entry.blake3.0 {
            anyhow::bail!("Verifikasi BLAKE3 file '{}' gagal", entry.path);
        }
        checked += 1;
    }

    Ok(checked)
}

struct RzxrLocation {
    header: RzxrHeader,
    offset: u64,
    tail_intact: bool,
}

fn try_read_rzxr_at(file: &mut ArchiveReader, offset: u64, file_len: u64) -> Option<RzxrHeader> {
    if offset.checked_add(RZX_RECOVERY_HEADER_SIZE as u64)? > file_len {
        return None;
    }
    file.seek(SeekFrom::Start(offset)).ok()?;
    let mut buf = [0u8; RZX_RECOVERY_HEADER_SIZE];
    file.read_exact(&mut buf).ok()?;
    let hdr = parse_rzxr_header(&buf).ok()?;
    if hdr.protected_len > offset {
        return None;
    }
    Some(hdr)
}

fn locate_rzxr(file: &mut ArchiveReader, file_len: u64) -> Result<RzxrLocation> {
    // 1. Fast path via 48-byte RZXE tail locator
    if file_len >= RZX_TAIL_SIZE as u64 {
        file.seek(SeekFrom::End(-(RZX_TAIL_SIZE as i64)))?;
        let mut tail_buf = [0u8; RZX_TAIL_SIZE];
        file.read_exact(&mut tail_buf)?;
        if let Ok(tail) = parse_tail(&tail_buf, file_len) {
            if tail.recovery_len >= RZX_RECOVERY_HEADER_SIZE as u64 {
                if let Some(hdr) = try_read_rzxr_at(file, tail.recovery_offset, file_len) {
                    return Ok(RzxrLocation {
                        header: hdr,
                        offset: tail.recovery_offset,
                        tail_intact: true,
                    });
                }
            }
        }
    }

    // 2. Fallback: backwards chunked scan for `RZXR` magic + validated 12-byte header BLAKE3
    const SCAN_CHUNK: u64 = 256 * 1024;
    let finder = memmem::FinderRev::new(RZX_RECOVERY_MAGIC);
    let mut end = file_len;
    let mut buf = Vec::with_capacity(SCAN_CHUNK as usize + 16);

    while end > 0 {
        let start = end.saturating_sub(SCAN_CHUNK);
        let read_end = (end + 3).min(file_len);
        let len = (read_end - start) as usize;
        buf.resize(len, 0);
        file.seek(SeekFrom::Start(start))?;
        file.read_exact(&mut buf)?;

        let mut search_end = len;
        while let Some(rel) = finder.rfind(&buf[..search_end]) {
            let cand_off = start + rel as u64;
            if let Some(hdr) = try_read_rzxr_at(file, cand_off, file_len) {
                return Ok(RzxrLocation {
                    header: hdr,
                    offset: cand_off,
                    tail_intact: false,
                });
            }
            if rel == 0 {
                break;
            }
            search_end = rel + 3;
        }
        end = start;
    }

    anyhow::bail!("Embedded RZXR recovery trailer tidak ditemukan atau rusak")
}

struct StripeInspection {
    stripe_len: u64,
    data_shards: usize,
    parity_shards: usize,
    shard_bytes: usize,
    is_damaged: Vec<bool>,
    damaged_count: usize,
}

fn read_and_inspect_stripe<R: Read>(
    rec_reader: &mut R,
    data_file: &mut ArchiveReader,
    file_len: u64,
    stripe_offset: u64,
    stripe_idx: u64,
    stripe_buf: &mut Vec<u8>,
    data_hashes: &mut Vec<u8>,
    parity_hashes: &mut Vec<u8>,
    parity_data: &mut Vec<u8>,
) -> Result<StripeInspection> {
    let stripe_len = read_u64_le(rec_reader)?;
    let data_shards = read_u16_le(rec_reader)? as usize;
    let parity_shards = read_u16_le(rec_reader)? as usize;
    let shard_bytes = read_u32_le(rec_reader)? as usize;

    if data_shards == 0 || parity_shards == 0 || shard_bytes == 0 {
        anyhow::bail!("Metadata stripe RZXR {} tidak valid", stripe_idx);
    }

    data_hashes.resize(data_shards * 32, 0);
    parity_hashes.resize(parity_shards * 32, 0);
    parity_data.resize(parity_shards * shard_bytes, 0);
    rec_reader.read_exact(data_hashes)?;
    rec_reader.read_exact(parity_hashes)?;
    rec_reader.read_exact(parity_data)?;

    let total_padded = data_shards * shard_bytes;
    stripe_buf.resize(total_padded, 0);
    stripe_buf.fill(0);

    let present = if stripe_offset < file_len {
        let avail = ((file_len - stripe_offset) as usize).min(stripe_len as usize);
        data_file.seek(SeekFrom::Start(stripe_offset))?;
        data_file.read_exact(&mut stripe_buf[..avail])?;
        avail
    } else {
        0
    };

    let mut is_damaged = vec![false; data_shards];
    let mut damaged_count = 0usize;
    for (i, flag) in is_damaged.iter_mut().enumerate() {
        let start = i * shard_bytes;
        let expected = &data_hashes[i * 32..(i + 1) * 32];
        let logical_end = ((i + 1) * shard_bytes).min(stripe_len as usize);
        let truncated = present < logical_end;
        if truncated || blake3::hash(&stripe_buf[start..start + shard_bytes]).as_bytes() != expected
        {
            *flag = true;
            damaged_count += 1;
        }
    }

    Ok(StripeInspection {
        stripe_len,
        data_shards,
        parity_shards,
        shard_bytes,
        is_damaged,
        damaged_count,
    })
}

/// Repair corrupted bytes inside a `.rzx` file in-place (via atomic `.rprtmp` + `sync_all`)
/// using the embedded Striped Reed-Solomon `RZXR` recovery trailer.
pub fn repair_rzx(path: &Path) -> Result<RepairStats> {
    let split_parts = collect_split_parts(path)?;
    let (mut src, file_len) = ArchiveReader::open(path)
        .with_context(|| format!("Gagal membuka arsip RZX untuk perbaikan: {}", path.display()))?;
    let loc = locate_rzxr(&mut src, file_len)?;
    let hdr = &loc.header;

    // Pass 1: inspect RZXR stripes & count damaged shards
    let (rec_raw, _) = ArchiveReader::open(path)?;
    let mut rec_reader = BufReader::with_capacity(
        adaptive_buf_size(file_len.saturating_sub(loc.offset)),
        rec_raw,
    );
    rec_reader.seek(SeekFrom::Start(loc.offset + RZX_RECOVERY_HEADER_SIZE as u64))?;

    let mut data_file = src;
    let mut stripe_offset = 0u64;
    let mut total_damaged = 0usize;
    let mut stripe_buf = Vec::new();
    let mut data_hashes = Vec::new();
    let mut parity_hashes = Vec::new();
    let mut parity_data = Vec::new();

    for stripe_idx in 0..hdr.num_stripes {
        let insp = read_and_inspect_stripe(
            &mut rec_reader,
            &mut data_file,
            file_len,
            stripe_offset,
            stripe_idx,
            &mut stripe_buf,
            &mut data_hashes,
            &mut parity_hashes,
            &mut parity_data,
        )?;

        if insp.damaged_count > 0 {
            let mut valid_parity = 0usize;
            for j in 0..insp.parity_shards {
                let p_start = j * insp.shard_bytes;
                let expected = &parity_hashes[j * 32..(j + 1) * 32];
                if blake3::hash(&parity_data[p_start..p_start + insp.shard_bytes]).as_bytes()
                    == expected
                {
                    valid_parity += 1;
                }
            }
            if insp.damaged_count > valid_parity {
                anyhow::bail!(
                    "Kerusakan pada stripe {} ({} shard rusak) melebihi kapasitas RZXR ({} parity valid)",
                    stripe_idx,
                    insp.damaged_count,
                    valid_parity
                );
            }
            total_damaged += insp.damaged_count;
        }
        stripe_offset += insp.stripe_len;
    }

    let rzxr_end = rec_reader.stream_position()?;
    let recovery_len = rzxr_end - loc.offset;
    let exact_tail_ok = loc.tail_intact && file_len == rzxr_end + RZX_TAIL_SIZE as u64;

    if total_damaged == 0 && exact_tail_ok {
        return Ok(RepairStats {
            repaired_shards: 0,
            total_stripes: hdr.num_stripes,
        });
    }

    // Pass 2: atomic reconstruction into `.rprtmp`
    let tmp_path = temp_path_for(path);
    let mut guard = TempGuard(Some(tmp_path.clone()));

    let mut dst_file = OpenOptions::new()
        .create(true)
        .truncate(true)
        .write(true)
        .open(&tmp_path)?;
    advise_sequential(&dst_file);
    let mut dst = BufWriter::with_capacity(
        adaptive_buf_size(hdr.protected_len + recovery_len),
        dst_file,
    );

    rec_reader.seek(SeekFrom::Start(loc.offset + RZX_RECOVERY_HEADER_SIZE as u64))?;
    stripe_offset = 0;
    let mut repaired_shards = 0usize;

    for stripe_idx in 0..hdr.num_stripes {
        let insp = read_and_inspect_stripe(
            &mut rec_reader,
            &mut data_file,
            file_len,
            stripe_offset,
            stripe_idx,
            &mut stripe_buf,
            &mut data_hashes,
            &mut parity_hashes,
            &mut parity_data,
        )?;

        if insp.damaged_count > 0 {
            let mut decoder =
                ReedSolomonDecoder::new(insp.data_shards, insp.parity_shards, insp.shard_bytes)
                    .map_err(|e| anyhow!("Gagal inisialisasi decoder Reed-Solomon: {}", e))?;

            for (i, &damaged) in insp.is_damaged.iter().enumerate() {
                if !damaged {
                    let start = i * insp.shard_bytes;
                    decoder
                        .add_original_shard(i, &stripe_buf[start..start + insp.shard_bytes])
                        .map_err(|e| anyhow!("Decoder original shard error: {}", e))?;
                }
            }
            for j in 0..insp.parity_shards {
                let p_start = j * insp.shard_bytes;
                let expected = &parity_hashes[j * 32..(j + 1) * 32];
                if blake3::hash(&parity_data[p_start..p_start + insp.shard_bytes]).as_bytes()
                    == expected
                {
                    decoder
                        .add_recovery_shard(j, &parity_data[p_start..p_start + insp.shard_bytes])
                        .map_err(|e| anyhow!("Decoder recovery shard error: {}", e))?;
                }
            }

            let decoded = decoder
                .decode()
                .map_err(|e| anyhow!("Gagal merekonstruksi data RZXR: {}", e))?;

            for (idx, restored_shard) in decoded.restored_original_iter() {
                let expected = &data_hashes[idx * 32..(idx + 1) * 32];
                if blake3::hash(restored_shard).as_bytes() != expected {
                    anyhow::bail!(
                        "Verifikasi BLAKE3 gagal setelah rekonstruksi stripe {} shard {}",
                        stripe_idx,
                        idx
                    );
                }
                let start = idx * insp.shard_bytes;
                stripe_buf[start..start + insp.shard_bytes].copy_from_slice(restored_shard);
                repaired_shards += 1;
            }
        }

        dst.write_all(&stripe_buf[..insp.stripe_len as usize])?;
        stripe_offset += insp.stripe_len;
    }

    // Copy RZXR trailer intact
    data_file.seek(SeekFrom::Start(loc.offset))?;
    let mut rem_rec = recovery_len;
    let mut copy_buf = vec![0u8; 256 * 1024];
    while rem_rec > 0 {
        let chunk = (rem_rec as usize).min(copy_buf.len());
        data_file.read_exact(&mut copy_buf[..chunk])?;
        dst.write_all(&copy_buf[..chunk])?;
        rem_rec -= chunk as u64;
    }

    // Write fresh RZXE tail locator
    let new_tail = RzxTail {
        index_offset: hdr.index_offset,
        index_stored_len: hdr.index_stored_len,
        recovery_offset: hdr.protected_len,
        recovery_len,
        protected_len: hdr.protected_len,
    };
    dst.write_all(&serialize_tail(&new_tail))?;
    dst.flush()?;
    dst_file = dst
        .into_inner()
        .map_err(|e| anyhow!("Gagal flush perbaikan RZX: {}", e.error()))?;
    dst_file.sync_all()?;

    // Close all handles on source file(s) before Windows rename/commit
    drop(dst_file);
    drop(rec_reader);
    drop(data_file);

    if let Some(parts) = split_parts.filter(|p| !p.is_empty()) {
        let first_path = &parts[0].0;
        let part_size = parts[0].1.max(1);
        let first_str = first_path.to_string_lossy();
        let base_path = if let Some(stripped) = first_str.strip_suffix(".001") {
            PathBuf::from(stripped)
        } else {
            first_path.clone()
        };
        let repaired_len = fs::metadata(&tmp_path)?.len();
        let mut rep_src = open_sequential(&tmp_path)?;
        let mut out_writer =
            ArchiveOutputWriter::new(&base_path, Some(part_size), adaptive_buf_size(repaired_len))?;
        std::io::copy(&mut rep_src, &mut out_writer)?;
        drop(rep_src);
        let _ = out_writer.commit()?;
        let _ = fs::remove_file(&tmp_path);
        guard.disarm();
    } else {
        if path.exists() {
            let _ = fs::remove_file(path);
        }
        fs::rename(&tmp_path, path)?;
        guard.disarm();
    }

    // Count tail repair if only tail locator was corrupted
    let reported_repaired = if repaired_shards == 0 && !exact_tail_ok {
        1
    } else {
        repaired_shards
    };

    Ok(RepairStats {
        repaired_shards: reported_repaired,
        total_stripes: hdr.num_stripes,
    })
}
