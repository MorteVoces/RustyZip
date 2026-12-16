use std::collections::HashSet;
use std::fs::{self, File};
use std::io::{self, BufWriter, Read, Seek, SeekFrom, Write};
use std::path::{Path, PathBuf};

use anyhow::{anyhow, Result};

use crate::format::{normalize_entry_path, safe_join};
use crate::models::ArchiveEntry;
use crate::stream_io::{
    adaptive_buf_size, advise_sequential, temp_path_for, try_mmap_unsplit, ArchiveReader,
};

const ISO_SECTOR_SIZE: usize = 2048;
const ISO_PVD_SECTOR: u64 = 16;
const MAX_ISO_DEPTH: usize = 64;

#[derive(Debug, Clone)]
pub struct IsoEntry {
    pub path: String,
    pub name: String,
    pub is_dir: bool,
    pub size: u64,
    pub modified: i64,
    pub extents: Vec<(u64, u64)>,
}

fn read_le_u16(b: &[u8]) -> u16 {
    u16::from_le_bytes([b[0], b[1]])
}

fn read_le_u32(b: &[u8]) -> u32 {
    u32::from_le_bytes([b[0], b[1], b[2], b[3]])
}

/// Convert 7-byte ISO-9660 recording date/time into approximate Unix timestamp (seconds).
fn parse_iso_datetime(b: &[u8]) -> i64 {
    if b.len() < 7 {
        return 0;
    }
    let year = 1900i64 + b[0] as i64;
    let month = (b[1] as i64).clamp(1, 12);
    let day = (b[2] as i64).clamp(1, 31);
    let hour = (b[3] as i64).clamp(0, 23);
    let min = (b[4] as i64).clamp(0, 59);
    let sec = (b[5] as i64).clamp(0, 59);
    let tz_offset_sec = (b[6] as i8) as i64 * 15 * 60;

    if year < 1970 {
        return 0;
    }
    // Days since 1970-01-01 using Gregorian civil-from-days formula
    let y = year - if month <= 2 { 1 } else { 0 };
    let era = y.div_euclid(400);
    let yoe = y.rem_euclid(400);
    let doy = (153 * (month + if month > 2 { -3 } else { 9 }) + 2) / 5 + day - 1;
    let doe = yoe * 365 + yoe / 4 - yoe / 100 + doy;
    let days = era * 146097 + doe - 719468;
    days * 86400 + hour * 3600 + min * 60 + sec - tz_offset_sec
}

fn strip_iso_version(name: &str) -> String {
    let without_ver = if let Some((base, ver)) = name.rsplit_once(';') {
        if !ver.is_empty() && ver.bytes().all(|c| c.is_ascii_digit()) {
            base
        } else {
            name
        }
    } else {
        name
    };
    let trimmed = without_ver.strip_suffix('.').unwrap_or(without_ver);
    trimmed.to_string()
}

fn decode_joliet_name(bytes: &[u8]) -> String {
    let mut u16s = Vec::with_capacity(bytes.len() / 2);
    for pair in bytes.chunks_exact(2) {
        u16s.push(u16::from_be_bytes([pair[0], pair[1]]));
    }
    let raw = String::from_utf16_lossy(&u16s);
    strip_iso_version(&raw)
}

/// Parse Rock Ridge NM (Alternate Name) System Use entries when present.
fn parse_rock_ridge_nm(su: &[u8]) -> Option<String> {
    let mut pos = 0usize;
    let mut out = String::new();
    while pos + 4 <= su.len() {
        let sig = &su[pos..pos + 2];
        let len = su[pos + 2] as usize;
        if len < 4 || pos + len > su.len() {
            break;
        }
        if sig == b"NM" && len >= 5 {
            let flags = su[pos + 4];
            if flags & 0x06 == 0 {
                out.push_str(&String::from_utf8_lossy(&su[pos + 5..pos + len]));
                if flags & 0x01 == 0 {
                    break;
                }
            }
        } else if sig == b"ST" {
            break;
        }
        pos += len;
    }
    if out.is_empty() {
        None
    } else {
        Some(out)
    }
}

struct VolumeInfo {
    block_size: u64,
    root_lba: u32,
    root_len: u32,
    is_joliet: bool,
}

fn read_volume_info<R: Read + Seek>(reader: &mut R) -> Result<VolumeInfo> {
    let mut sector = [0u8; ISO_SECTOR_SIZE];
    let mut pvd: Option<VolumeInfo> = None;
    let mut joliet: Option<VolumeInfo> = None;

    for idx in 0..64u64 {
        reader.seek(SeekFrom::Start((ISO_PVD_SECTOR + idx) * ISO_SECTOR_SIZE as u64))?;
        if reader.read_exact(&mut sector).is_err() {
            break;
        }
        if &sector[1..6] != b"CD001" {
            if idx == 0 {
                anyhow::bail!("File bukan image ISO-9660 yang valid (signature CD001 tidak ditemukan)");
            }
            break;
        }
        let vd_type = sector[0];
        if vd_type == 255 {
            break;
        }
        if vd_type != 1 && vd_type != 2 {
            continue;
        }

        let block_size = read_le_u16(&sector[128..130]) as u64;
        let effective_bs = if block_size >= 512 && block_size.is_power_of_two() {
            block_size
        } else {
            ISO_SECTOR_SIZE as u64
        };
        let root_rec = &sector[156..190];
        let root_lba = read_le_u32(&root_rec[2..6]);
        let root_len = read_le_u32(&root_rec[10..14]);

        if vd_type == 1 && pvd.is_none() {
            pvd = Some(VolumeInfo {
                block_size: effective_bs,
                root_lba,
                root_len,
                is_joliet: false,
            });
        } else if vd_type == 2 {
            let esc = &sector[88..91];
            let is_joliet_esc = esc == b"%/@" || esc == b"%/C" || esc == b"%/E";
            if is_joliet_esc && joliet.is_none() {
                joliet = Some(VolumeInfo {
                    block_size: effective_bs,
                    root_lba,
                    root_len,
                    is_joliet: true,
                });
            }
        }
    }

    joliet
        .or(pvd)
        .ok_or_else(|| anyhow!("Primary Volume Descriptor ISO-9660 tidak ditemukan"))
}

fn read_dir_entries<R: Read + Seek>(
    reader: &mut R,
    vol: &VolumeInfo,
    dir_lba: u32,
    dir_len: u32,
    prefix: &str,
    depth: usize,
    visited: &mut HashSet<(u32, u32)>,
    out: &mut Vec<IsoEntry>,
) -> Result<()> {
    if depth > MAX_ISO_DEPTH || dir_len == 0 || !visited.insert((dir_lba, dir_len)) {
        return Ok(());
    }

    let capped_len = (dir_len as usize).min(32 * 1024 * 1024);
    let mut buf = vec![0u8; capped_len];
    reader.seek(SeekFrom::Start(dir_lba as u64 * vol.block_size))?;
    reader.read_exact(&mut buf)?;

    let sector_sz = vol.block_size as usize;
    let mut pos = 0usize;
    let mut subdirs: Vec<(u32, u32, String)> = Vec::new();

    while pos < buf.len() {
        let rec_len = buf[pos] as usize;
        if rec_len == 0 {
            let next_sector = ((pos / sector_sz) + 1) * sector_sz;
            if next_sector >= buf.len() {
                break;
            }
            pos = next_sector;
            continue;
        }
        if rec_len < 34 || pos + rec_len > buf.len() {
            break;
        }
        let rec = &buf[pos..pos + rec_len];
        let extent_lba = read_le_u32(&rec[2..6]);
        let data_len = read_le_u32(&rec[10..14]);
        let modified = parse_iso_datetime(&rec[18..25]);
        let flags = rec[25];
        let name_len = rec[32] as usize;
        pos += rec_len;

        if 33 + name_len > rec.len() {
            continue;
        }
        let raw_id = &rec[33..33 + name_len];
        if raw_id == [0x00] || raw_id == [0x01] {
            continue;
        }
        // Skip associated files
        if flags & 0x04 != 0 {
            continue;
        }

        let is_dir = (flags & 0x02) != 0;
        let is_multi_extent_cont = (flags & 0x80) != 0;

        let su_offset = 33 + name_len + if name_len % 2 == 0 { 1 } else { 0 };
        let rr_name = if !vol.is_joliet && su_offset < rec.len() {
            parse_rock_ridge_nm(&rec[su_offset..])
        } else {
            None
        };

        let name = if let Some(rr) = rr_name {
            rr
        } else if vol.is_joliet {
            decode_joliet_name(raw_id)
        } else {
            strip_iso_version(&String::from_utf8_lossy(raw_id))
        };

        if name.is_empty() || name == "." || name == ".." {
            continue;
        }

        let full_path = if prefix.is_empty() {
            name.clone()
        } else {
            format!("{}/{}", prefix, name)
        };
        let norm_path = normalize_entry_path(&full_path);

        if is_dir {
            out.push(IsoEntry {
                path: norm_path.clone(),
                name,
                is_dir: true,
                size: 0,
                modified,
                extents: Vec::new(),
            });
            subdirs.push((extent_lba, data_len, norm_path));
        } else {
            let ext_offset = extent_lba as u64 * vol.block_size;
            let ext_len = data_len as u64;
            // Coalesce consecutive multi-extent directory records (> 4 GiB files)
            if let Some(prev) = out.last_mut().filter(|e| !e.is_dir && e.path == norm_path) {
                prev.size = prev.size.saturating_add(ext_len);
                prev.extents.push((ext_offset, ext_len));
            } else {
                out.push(IsoEntry {
                    path: norm_path,
                    name,
                    is_dir: false,
                    size: ext_len,
                    modified,
                    extents: vec![(ext_offset, ext_len)],
                });
            }
            let _ = is_multi_extent_cont;
        }
    }

    for (sub_lba, sub_len, sub_prefix) in subdirs {
        read_dir_entries(
            reader,
            vol,
            sub_lba,
            sub_len,
            &sub_prefix,
            depth + 1,
            visited,
            out,
        )?;
    }
    Ok(())
}

pub fn scan_iso<R: Read + Seek>(mut reader: R) -> Result<Vec<IsoEntry>> {
    let vol = read_volume_info(&mut reader)?;
    let mut visited = HashSet::new();
    let mut entries = Vec::new();
    read_dir_entries(
        &mut reader,
        &vol,
        vol.root_lba,
        vol.root_len,
        "",
        0,
        &mut visited,
        &mut entries,
    )?;
    Ok(entries)
}

pub fn list_iso<R: Read + Seek>(reader: R) -> Result<Vec<ArchiveEntry>> {
    let iso_entries = scan_iso(reader)?;
    Ok(iso_entries
        .into_iter()
        .map(|e| ArchiveEntry {
            path: e.path,
            name: e.name,
            is_dir: e.is_dir,
            size: e.size,
            compressed_size: e.size,
            encrypted: false,
            modified: e.modified,
        })
        .collect())
}

fn copy_extents<R: Read + Seek, W: Write>(
    reader: &mut R,
    extents: &[(u64, u64)],
    writer: &mut W,
    buf: &mut [u8],
) -> Result<()> {
    for &(offset, len) in extents {
        reader.seek(SeekFrom::Start(offset))?;
        let mut remaining = len;
        while remaining > 0 {
            let to_read = (remaining as usize).min(buf.len());
            let n = reader.read(&mut buf[..to_read])?;
            if n == 0 {
                anyhow::bail!("ISO extent terpotong sebelum selesai");
            }
            writer.write_all(&buf[..n])?;
            remaining -= n as u64;
        }
    }
    Ok(())
}

pub fn extract_iso_all<R: Read + Seek>(
    mut reader: R,
    dest_dir: &Path,
    overwrite: bool,
    mut progress: impl FnMut(u64, u64, &str) -> Result<()>,
) -> Result<usize> {
    let entries = scan_iso(&mut reader)?;
    let total = entries.len() as u64;
    let mut count = 0usize;

    for (idx, entry) in entries.iter().enumerate() {
        let out_path = safe_join(dest_dir, &entry.path)?;
        if entry.is_dir {
            fs::create_dir_all(&out_path)?;
        } else if overwrite || !out_path.exists() {
            if let Some(parent) = out_path.parent() {
                fs::create_dir_all(parent)?;
            }
            let tmp = temp_path_for(&out_path);
            let buf_sz = adaptive_buf_size(entry.size);
            let mut buf = vec![0u8; buf_sz];
            let write_res: Result<()> = (|| {
                let f = File::create(&tmp)?;
                advise_sequential(&f);
                let mut w = BufWriter::with_capacity(buf_sz, f);
                copy_extents(&mut reader, &entry.extents, &mut w, &mut buf)?;
                w.flush()?;
                Ok(())
            })();
            match write_res {
                Ok(()) => {
                    if out_path.exists() {
                        let _ = fs::remove_file(&out_path);
                    }
                    fs::rename(&tmp, &out_path)?;
                    count += 1;
                }
                Err(e) => {
                    let _ = fs::remove_file(&tmp);
                    return Err(e);
                }
            }
        }
        progress((idx + 1) as u64, total, &entry.path)?;
    }

    Ok(count)
}

pub fn extract_iso_entry<R: Read + Seek>(
    mut reader: R,
    target_norm: &str,
    dest_dir: &Path,
) -> Result<PathBuf> {
    let entries = scan_iso(&mut reader)?;
    let entry = entries
        .into_iter()
        .find(|e| !e.is_dir && e.path == target_norm)
        .ok_or_else(|| anyhow!("Entri tidak ditemukan di ISO: {}", target_norm))?;

    let out_path = safe_join(dest_dir, &entry.path)?;
    if let Some(parent) = out_path.parent() {
        fs::create_dir_all(parent)?;
    }
    let tmp = temp_path_for(&out_path);
    let buf_sz = adaptive_buf_size(entry.size);
    let mut buf = vec![0u8; buf_sz];
    let write_res: Result<()> = (|| {
        let f = File::create(&tmp)?;
        advise_sequential(&f);
        let mut w = BufWriter::with_capacity(buf_sz, f);
        copy_extents(&mut reader, &entry.extents, &mut w, &mut buf)?;
        w.flush()?;
        Ok(())
    })();
    match write_res {
        Ok(()) => {
            if out_path.exists() {
                let _ = fs::remove_file(&out_path);
            }
            fs::rename(&tmp, &out_path)?;
            Ok(out_path)
        }
        Err(e) => {
            let _ = fs::remove_file(&tmp);
            Err(e)
        }
    }
}

pub fn read_iso_entry_bytes<R: Read + Seek>(
    mut reader: R,
    target_norm: &str,
    max_bytes: usize,
) -> Result<(Vec<u8>, bool)> {
    let entries = scan_iso(&mut reader)?;
    let entry = entries
        .into_iter()
        .find(|e| !e.is_dir && e.path == target_norm)
        .ok_or_else(|| anyhow!("Entri tidak ditemukan di ISO: {}", target_norm))?;

    let cap = max_bytes.saturating_add(1) as u64;
    let truncated = entry.size > max_bytes as u64;
    let to_read_total = entry.size.min(cap);
    let mut out = Vec::with_capacity(to_read_total.min(max_bytes as u64) as usize);
    let mut remaining = to_read_total.min(max_bytes as u64);
    let mut buf = vec![0u8; 64 * 1024];

    for &(offset, len) in &entry.extents {
        if remaining == 0 {
            break;
        }
        reader.seek(SeekFrom::Start(offset))?;
        let mut ext_rem = len.min(remaining);
        while ext_rem > 0 {
            let chunk = (ext_rem as usize).min(buf.len());
            let n = reader.read(&mut buf[..chunk])?;
            if n == 0 {
                anyhow::bail!("ISO extent terpotong saat membaca entri");
            }
            out.extend_from_slice(&buf[..n]);
            ext_rem -= n as u64;
            remaining -= n as u64;
        }
    }

    Ok((out, truncated))
}

pub fn test_iso<R: Read + Seek>(mut reader: R) -> Result<usize> {
    let entries = scan_iso(&mut reader)?;
    let total_len = reader.seek(SeekFrom::End(0))?;
    let mut checked = 0usize;
    let mut buf = vec![0u8; 64 * 1024];
    for entry in &entries {
        if entry.is_dir {
            continue;
        }
        for &(offset, len) in &entry.extents {
            if offset.saturating_add(len) > total_len {
                anyhow::bail!("Extent ISO melampaui ukuran file: {}", entry.path);
            }
        }
        copy_extents(&mut reader, &entry.extents, &mut io::sink(), &mut buf)?;
        checked += 1;
    }
    Ok(checked)
}

pub fn list_iso_path(path: &Path) -> Result<Vec<ArchiveEntry>> {
    if let Some(mmap) = try_mmap_unsplit(path) {
        return list_iso(io::Cursor::new(&mmap[..]));
    }
    let (reader, _) = ArchiveReader::open(path)?;
    list_iso(reader)
}

pub fn extract_iso_all_path(
    path: &Path,
    dest_dir: &Path,
    overwrite: bool,
    mut progress: impl FnMut(u64, u64, &str) -> Result<()>,
) -> Result<usize> {
    if let Some(mmap) = try_mmap_unsplit(path) {
        return extract_iso_all(
            io::Cursor::new(&mmap[..]),
            dest_dir,
            overwrite,
            &mut progress,
        );
    }
    let (reader, _) = ArchiveReader::open(path)?;
    extract_iso_all(reader, dest_dir, overwrite, progress)
}

pub fn extract_iso_entry_path(
    path: &Path,
    target_norm: &str,
    dest_dir: &Path,
) -> Result<PathBuf> {
    if let Some(mmap) = try_mmap_unsplit(path) {
        return extract_iso_entry(io::Cursor::new(&mmap[..]), target_norm, dest_dir);
    }
    let (reader, _) = ArchiveReader::open(path)?;
    extract_iso_entry(reader, target_norm, dest_dir)
}

pub fn read_iso_entry_bytes_path(
    path: &Path,
    target_norm: &str,
    max_bytes: usize,
) -> Result<(Vec<u8>, bool)> {
    if let Some(mmap) = try_mmap_unsplit(path) {
        return read_iso_entry_bytes(io::Cursor::new(&mmap[..]), target_norm, max_bytes);
    }
    let (reader, _) = ArchiveReader::open(path)?;
    read_iso_entry_bytes(reader, target_norm, max_bytes)
}

pub fn test_iso_path(path: &Path) -> Result<usize> {
    if let Some(mmap) = try_mmap_unsplit(path) {
        return test_iso(io::Cursor::new(&mmap[..]));
    }
    let (reader, _) = ArchiveReader::open(path)?;
    test_iso(reader)
}
