use std::fs::{self, File, OpenOptions};
use std::io::{self, BufReader, BufWriter, Read, Seek, SeekFrom, Write};
use std::path::{Path, PathBuf};

use anyhow::{anyhow, Result};
use reed_solomon_simd::{ReedSolomonDecoder, ReedSolomonEncoder};

use crate::stream_io::{
    adaptive_buf_size, advise_sequential, collect_split_parts, open_sequential, split_part_path,
    strip_split_suffix, temp_path_for, ArchiveReader,
};

const REC_MAGIC: &[u8; 8] = b"RPRREC1\0";
const REC_VERSION: u32 = 1;
const STRIPE_MAX_BYTES: u64 = 8 * 1024 * 1024; // 8 MB max per stripe => peak RAM < 16 MB even at 100 GB
const MB: u64 = 1024 * 1024;

#[derive(Debug, Clone, Copy)]
pub struct RepairStats {
    pub repaired_shards: usize,
    pub total_stripes: u64,
}

/// Build sibling recovery record path (`<archive_path>.rprrec`).
pub fn recovery_path_for(archive_path: &Path) -> PathBuf {
    let mut os = archive_path.as_os_str().to_os_string();
    os.push(".rprrec");
    PathBuf::from(os)
}

/// Resolve `recovery_percent` parameter:
/// - `0` => disabled (`None`)
/// - `-1` => Auto-Adaptive (`5%` <50MB, `3%` 50-500MB, `2%` >500MB)
/// - `>0` => clamped to `1..=50`
pub fn resolve_recovery_percent(recovery_percent: i32, archive_size: u64) -> Option<u32> {
    if recovery_percent == 0 {
        return None;
    }
    if recovery_percent < 0 {
        let pct = if archive_size < 50 * MB {
            5
        } else if archive_size <= 500 * MB {
            3
        } else {
            2
        };
        return Some(pct);
    }
    Some((recovery_percent as u32).clamp(1, 50))
}

fn stripe_geometry(stripe_len: u64, recovery_pct: u32) -> (usize, usize, usize) {
    let data_shards: usize = if stripe_len < 64 * 1024 { 20 } else { 100 };
    let parity_shards: usize = ((data_shards * recovery_pct as usize) + 99) / 100;
    let parity_shards = parity_shards.max(1);
    let raw_shard = stripe_len.div_ceil(data_shards as u64).max(2);
    // Round up to 64-byte alignment (also guarantees even non-zero shard size required by Reed-Solomon)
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

/// Generate a constant-memory striped Reed-Solomon + BLAKE3 `.rprrec` recovery record
/// for either a single archive file or a `.001` split-volume set.
pub fn generate_recovery_record(
    archive_path: &Path,
    recovery_percent: i32,
) -> Result<Option<PathBuf>> {
    let (mut reader, archive_size) = ArchiveReader::open(archive_path)?;
    let Some(pct) = resolve_recovery_percent(recovery_percent, archive_size) else {
        return Ok(None);
    };
    if archive_size == 0 {
        return Ok(None);
    }

    let rec_path = recovery_path_for(archive_path);
    let tmp_path = temp_path_for(&rec_path);
    let num_stripes = archive_size.div_ceil(STRIPE_MAX_BYTES);

    let gen_res: Result<()> = (|| {
        let out_file = OpenOptions::new()
            .create(true)
            .truncate(true)
            .write(true)
            .open(&tmp_path)?;
        advise_sequential(&out_file);
        let mut w = BufWriter::with_capacity(adaptive_buf_size(archive_size), out_file);

        // Fixed 40-byte header
        w.write_all(REC_MAGIC)?;
        write_u32_le(&mut w, REC_VERSION)?;
        write_u32_le(&mut w, pct)?;
        write_u64_le(&mut w, archive_size)?;
        write_u64_le(&mut w, STRIPE_MAX_BYTES)?;
        write_u64_le(&mut w, num_stripes)?;

        let mut remaining = archive_size;
        let mut stripe_buf = Vec::new();

        for _ in 0..num_stripes {
            let stripe_len = remaining.min(STRIPE_MAX_BYTES);
            remaining -= stripe_len;

            let (data_shards, parity_shards, shard_bytes) = stripe_geometry(stripe_len, pct);
            let total_padded = data_shards * shard_bytes;
            stripe_buf.resize(total_padded, 0);
            // Zero tail padding beyond stripe_len
            stripe_buf[stripe_len as usize..].fill(0);

            reader.read_exact(&mut stripe_buf[..stripe_len as usize])?;

            let mut encoder = ReedSolomonEncoder::new(data_shards, parity_shards, shard_bytes)
                .map_err(|e| anyhow!("Gagal inisialisasi encoder Reed-Solomon: {}", e))?;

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
                .map_err(|e| anyhow!("Gagal encode Reed-Solomon: {}", e))?;

            let mut parity_hashes = Vec::with_capacity(parity_shards * 32);
            let mut parity_bytes = Vec::with_capacity(parity_shards * shard_bytes);
            for recovery_shard in encoded.recovery_iter() {
                parity_hashes.extend_from_slice(blake3::hash(recovery_shard).as_bytes());
                parity_bytes.extend_from_slice(recovery_shard);
            }

            // Write stripe record
            write_u64_le(&mut w, stripe_len)?;
            write_u16_le(&mut w, data_shards as u16)?;
            write_u16_le(&mut w, parity_shards as u16)?;
            write_u32_le(&mut w, shard_bytes as u32)?;
            w.write_all(&data_hashes)?;
            w.write_all(&parity_hashes)?;
            w.write_all(&parity_bytes)?;
        }

        w.flush()?;
        w.get_ref().sync_all()?;
        Ok(())
    })();

    match gen_res {
        Ok(()) => {
            if rec_path.exists() {
                let _ = fs::remove_file(&rec_path);
            }
            fs::rename(&tmp_path, &rec_path)?;
            Ok(Some(rec_path))
        }
        Err(e) => {
            let _ = fs::remove_file(&tmp_path);
            Err(e)
        }
    }
}

/// Helper for reading and patching logical byte offsets on either a single archive file
/// or a `.001`/`.002`... split-volume set.
enum TargetStorage {
    Single {
        file: File,
        current_len: u64,
    },
    Split {
        base_path: PathBuf,
        part_size: u64,
        parts: Vec<(PathBuf, u64)>,
        offsets: Vec<u64>,
        current_len: u64,
    },
}

impl TargetStorage {
    fn open(archive_path: &Path, expected_total_size: u64) -> Result<Self> {
        if let Some(parts) = collect_split_parts(archive_path)? {
            let part_size = parts.first().map(|(_, s)| *s).unwrap_or(expected_total_size).max(1);
            let mut offsets = Vec::with_capacity(parts.len());
            let mut cur = 0u64;
            for (_, len) in &parts {
                offsets.push(cur);
                cur = cur.saturating_add(*len);
            }
            Ok(Self::Split {
                base_path: strip_split_suffix(archive_path),
                part_size,
                parts,
                offsets,
                current_len: cur,
            })
        } else {
            let file = OpenOptions::new().read(true).write(true).open(archive_path)?;
            let current_len = file.metadata()?.len();
            Ok(Self::Single { file, current_len })
        }
    }

    fn current_len(&self) -> u64 {
        match self {
            TargetStorage::Single { current_len, .. } => *current_len,
            TargetStorage::Split { current_len, .. } => *current_len,
        }
    }

    fn read_at(&mut self, offset: u64, buf: &mut [u8]) -> io::Result<usize> {
        match self {
            TargetStorage::Single { file, current_len } => {
                if offset >= *current_len {
                    return Ok(0);
                }
                let avail = ((*current_len - offset) as usize).min(buf.len());
                file.seek(SeekFrom::Start(offset))?;
                let mut read = 0usize;
                while read < avail {
                    let n = file.read(&mut buf[read..avail])?;
                    if n == 0 {
                        break;
                    }
                    read += n;
                }
                Ok(read)
            }
            TargetStorage::Split {
                parts,
                offsets,
                current_len,
                ..
            } => {
                if offset >= *current_len {
                    return Ok(0);
                }
                let avail = ((*current_len - offset) as usize).min(buf.len());
                let mut pos = offset;
                let mut done = 0usize;
                while done < avail {
                    let idx = offsets.partition_point(|&s| s <= pos).saturating_sub(1);
                    let local_off = pos - offsets[idx];
                    let part_len = parts[idx].1;
                    if local_off >= part_len {
                        break;
                    }
                    let chunk = ((part_len - local_off) as usize).min(avail - done);
                    let mut f = File::open(&parts[idx].0)?;
                    f.seek(SeekFrom::Start(local_off))?;
                    f.read_exact(&mut buf[done..done + chunk])?;
                    done += chunk;
                    pos += chunk as u64;
                }
                Ok(done)
            }
        }
    }

    fn write_at(&mut self, offset: u64, data: &[u8]) -> io::Result<()> {
        match self {
            TargetStorage::Single { file, current_len } => {
                file.seek(SeekFrom::Start(offset))?;
                file.write_all(data)?;
                let end = offset + data.len() as u64;
                if end > *current_len {
                    *current_len = end;
                }
                Ok(())
            }
            TargetStorage::Split {
                base_path,
                part_size,
                parts,
                offsets,
                current_len,
            } => {
                let mut pos = offset;
                let mut rem = data;
                while !rem.is_empty() {
                    let (idx, local_off, room) = if pos < *current_len {
                        let idx = offsets.partition_point(|&s| s <= pos).saturating_sub(1);
                        let local_off = pos - offsets[idx];
                        let part_cap = if idx + 1 < parts.len() {
                            parts[idx].1
                        } else {
                            (*part_size).max(parts[idx].1)
                        };
                        let room = (part_cap.saturating_sub(local_off) as usize).max(1);
                        (idx, local_off, room)
                    } else {
                        let idx = (pos / *part_size) as usize;
                        let local_off = pos % *part_size;
                        let room = (*part_size - local_off) as usize;
                        (idx, local_off, room)
                    };
                    let chunk = rem.len().min(room);

                    while parts.len() <= idx {
                        let new_idx = parts.len();
                        let p = split_part_path(base_path, new_idx + 1);
                        let f = OpenOptions::new()
                            .create(true)
                            .read(true)
                            .write(true)
                            .open(&p)?;
                        let len = f.metadata()?.len();
                        let start = *offsets.last().unwrap_or(&0)
                            + parts.last().map(|x| x.1).unwrap_or(0);
                        offsets.push(start);
                        parts.push((p, len));
                    }

                    let mut f = OpenOptions::new().read(true).write(true).open(&parts[idx].0)?;
                    f.seek(SeekFrom::Start(local_off))?;
                    f.write_all(&rem[..chunk])?;
                    let new_part_end = local_off + chunk as u64;
                    if new_part_end > parts[idx].1 {
                        parts[idx].1 = new_part_end;
                    }
                    pos += chunk as u64;
                    rem = &rem[chunk..];
                }
                if pos > *current_len {
                    *current_len = pos;
                }
                Ok(())
            }
        }
    }

    fn sync_and_trim(&mut self, expected_len: u64) -> io::Result<()> {
        match self {
            TargetStorage::Single { file, current_len } => {
                if *current_len != expected_len {
                    file.set_len(expected_len)?;
                    *current_len = expected_len;
                }
                file.sync_all()
            }
            TargetStorage::Split { parts, .. } => {
                for (p, _) in parts {
                    if let Ok(f) = OpenOptions::new().write(true).open(p) {
                        let _ = f.sync_all();
                    }
                }
                Ok(())
            }
        }
    }
}

/// Verify and mathematically reconstruct corrupted/truncated shards using sibling `.rprrec`.
/// Returns `Ok(RepairStats)` when the archive is valid or successfully restored 100% bit-for-bit.
pub fn repair_with_recovery(archive_path: &Path) -> Result<RepairStats> {
    let rec_path = recovery_path_for(archive_path);
    if !rec_path.exists() {
        anyhow::bail!("Recovery Record tidak ditemukan: {}", rec_path.display());
    }

    let rec_file = open_sequential(&rec_path)?;
    let rec_len = rec_file.metadata().map(|m| m.len()).unwrap_or(0);
    let mut rec = BufReader::with_capacity(adaptive_buf_size(rec_len), rec_file);

    let mut magic = [0u8; 8];
    rec.read_exact(&mut magic)?;
    if &magic != REC_MAGIC {
        anyhow::bail!("File Recovery Record tidak valid atau korup");
    }
    let version = read_u32_le(&mut rec)?;
    if version != REC_VERSION {
        anyhow::bail!("Versi Recovery Record tidak didukung: {}", version);
    }
    let _pct = read_u32_le(&mut rec)?;
    let archive_size = read_u64_le(&mut rec)?;
    let _stripe_max_bytes = read_u64_le(&mut rec)?;
    let num_stripes = read_u64_le(&mut rec)?;

    let mut target = TargetStorage::open(archive_path, archive_size)?;
    let orig_disk_len = target.current_len();

    let mut stripe_offset = 0u64;
    let mut total_repaired_shards = 0usize;
    let mut stripe_buf = Vec::new();
    let mut data_hashes = Vec::new();
    let mut parity_hashes = Vec::new();
    let mut parity_data = Vec::new();

    for stripe_idx in 0..num_stripes {
        let stripe_len = read_u64_le(&mut rec)?;
        let data_shards = read_u16_le(&mut rec)? as usize;
        let parity_shards = read_u16_le(&mut rec)? as usize;
        let shard_bytes = read_u32_le(&mut rec)? as usize;

        if data_shards == 0 || parity_shards == 0 || shard_bytes == 0 {
            anyhow::bail!("Metadata stripe {} tidak valid", stripe_idx);
        }

        data_hashes.resize(data_shards * 32, 0);
        parity_hashes.resize(parity_shards * 32, 0);
        parity_data.resize(parity_shards * shard_bytes, 0);
        rec.read_exact(&mut data_hashes)?;
        rec.read_exact(&mut parity_hashes)?;
        rec.read_exact(&mut parity_data)?;

        let total_padded = data_shards * shard_bytes;
        stripe_buf.resize(total_padded, 0);
        stripe_buf.fill(0);
        let bytes_present = target.read_at(stripe_offset, &mut stripe_buf[..stripe_len as usize])?;

        // Identify intact vs damaged/truncated data shards via BLAKE3
        let mut damaged_indices = Vec::new();
        for i in 0..data_shards {
            let shard_start = i * shard_bytes;
            let expected_hash = &data_hashes[i * 32..(i + 1) * 32];
            let logical_shard_end = ((i + 1) * shard_bytes).min(stripe_len as usize);
            let is_truncated = bytes_present < logical_shard_end;
            let digest = blake3::hash(&stripe_buf[shard_start..shard_start + shard_bytes]);
            if is_truncated || digest.as_bytes() != expected_hash {
                damaged_indices.push(i);
            }
        }

        if damaged_indices.is_empty() {
            stripe_offset += stripe_len;
            continue;
        }

        // Verify parity shard hashes so even damaged parity shards are cleanly ignored
        let mut valid_parity_indices = Vec::new();
        for j in 0..parity_shards {
            let p_start = j * shard_bytes;
            let expected_hash = &parity_hashes[j * 32..(j + 1) * 32];
            let digest = blake3::hash(&parity_data[p_start..p_start + shard_bytes]);
            if digest.as_bytes() == expected_hash {
                valid_parity_indices.push(j);
            }
        }

        if damaged_indices.len() > valid_parity_indices.len() {
            anyhow::bail!(
                "Kerusakan pada stripe {} ({} shard rusak) melebihi kapasitas Recovery Record ({} shard parity valid)",
                stripe_idx,
                damaged_indices.len(),
                valid_parity_indices.len()
            );
        }

        let mut decoder = ReedSolomonDecoder::new(data_shards, parity_shards, shard_bytes)
            .map_err(|e| anyhow!("Gagal inisialisasi decoder Reed-Solomon: {}", e))?;

        let mut is_damaged = vec![false; data_shards];
        for &idx in &damaged_indices {
            is_damaged[idx] = true;
        }
        for i in 0..data_shards {
            if !is_damaged[i] {
                let start = i * shard_bytes;
                decoder
                    .add_original_shard(i, &stripe_buf[start..start + shard_bytes])
                    .map_err(|e| anyhow!("Decoder original shard error: {}", e))?;
            }
        }
        for &j in &valid_parity_indices {
            let start = j * shard_bytes;
            decoder
                .add_recovery_shard(j, &parity_data[start..start + shard_bytes])
                .map_err(|e| anyhow!("Decoder recovery shard error: {}", e))?;
        }

        let decoded = decoder
            .decode()
            .map_err(|e| anyhow!("Gagal merekonstruksi data Reed-Solomon: {}", e))?;

        for (idx, restored_shard) in decoded.restored_original_iter() {
            let expected_hash = &data_hashes[idx * 32..(idx + 1) * 32];
            let restored_hash = blake3::hash(restored_shard);
            if restored_hash.as_bytes() != expected_hash {
                anyhow::bail!(
                    "Verifikasi BLAKE3 gagal setelah rekonstruksi pada stripe {} shard {}",
                    stripe_idx,
                    idx
                );
            }

            let shard_rel_start = idx * shard_bytes;
            if shard_rel_start < stripe_len as usize {
                let write_len = (stripe_len as usize - shard_rel_start).min(shard_bytes);
                let disk_offset = stripe_offset + shard_rel_start as u64;
                target.write_at(disk_offset, &restored_shard[..write_len])?;
            }
            total_repaired_shards += 1;
        }

        stripe_offset += stripe_len;
    }

    if total_repaired_shards > 0 || orig_disk_len != archive_size {
        target.sync_and_trim(archive_size)?;
    }

    Ok(RepairStats {
        repaired_shards: total_repaired_shards,
        total_stripes: num_stripes,
    })
}
