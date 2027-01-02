use std::collections::{HashMap, HashSet};
use std::fs::{self, File};
use std::io::{self, BufReader, BufWriter, Read, Seek, SeekFrom, Write};
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicBool, AtomicU64, Ordering};
use std::sync::{mpsc, Mutex};

use anyhow::{anyhow, Context, Result};
use flate2::read::{DeflateDecoder, GzDecoder};
use flate2::write::GzEncoder;
use flate2::Compression;
use rayon::prelude::*;
use walkdir::WalkDir;
use zip::write::SimpleFileOptions;
use zip::{AesMode, CompressionMethod, ZipArchive, ZipWriter};

use crate::format::{is_already_compressed, normalize_entry_path, safe_join, ArchiveFormat};
use crate::iso;
pub use crate::models::ProgressCallback;
use crate::models::{ArchiveEntry, ArchiveInfo, CompressProResponse, CompressionMode};
use crate::recovery;
use crate::rzx;
use crate::stream_io::{
    adaptive_buf_for_path, adaptive_buf_size, advise_sequential, archive_total_size,
    open_sequential, temp_path_for, thermal_safe_threads, try_mmap_unsplit, ArchiveOutputWriter,
    ArchiveReader, ZstdStreamDecoder, ZstdStreamEncoder, IO_BUF_NORMAL,
};

pub const CANCELLED_ERR_MARKER: &str = "RPR_CANCELLED";
pub const IO_BUF_SIZE: usize = IO_BUF_NORMAL;
const ZIP64_FILE_THRESHOLD: u64 = 2 * 1024 * 1024 * 1024; // 2 GiB
const ZIP64_TOTAL_THRESHOLD: u64 = 3_500_000_000; // ~3.5 GB
const SMART_VERIFY_THRESHOLD: u64 = 50 * 1024 * 1024; // 50 MB

/// Returns `true` to continue, `false` if cancelled by user.
pub type ProgressFn<'a> = &'a mut dyn FnMut(u64, u64, &str) -> bool;

#[derive(Debug, Clone)]
pub struct CompressProOutcome {
    pub output_path: PathBuf,
    pub file_count: usize,
    pub output_size: u64,
    pub split_count: usize,
    pub recovery_path: Option<PathBuf>,
    pub recovery_embedded: Option<bool>,
    pub dedup_saved_bytes: Option<u64>,
    pub verified: bool,
}

#[derive(Debug, Clone)]
pub struct ExtractProOutcome {
    pub extracted_count: usize,
    pub healed: bool,
    pub heal_message: Option<String>,
}

fn check_progress(
    progress: &mut Option<ProgressFn<'_>>,
    cur: u64,
    tot: u64,
    name: &str,
) -> Result<()> {
    if let Some(cb) = progress.as_mut() {
        if !cb(cur, tot, name) {
            anyhow::bail!("{}", CANCELLED_ERR_MARKER);
        }
    }
    Ok(())
}

/// High-throughput adaptive buffered copy with optional cancellation check between chunks.
fn copy_buffered_cancellable<R: Read + ?Sized, W: Write>(
    reader: &mut R,
    writer: &mut W,
    buf_size: usize,
    cancel_check: Option<&mut dyn FnMut() -> bool>,
) -> Result<u64> {
    let mut buf = vec![0u8; buf_size.max(64 * 1024)];
    let mut total = 0u64;
    let mut cancel_fn = cancel_check;
    loop {
        if let Some(ref mut check) = cancel_fn {
            if check() {
                anyhow::bail!("{}", CANCELLED_ERR_MARKER);
            }
        }
        let n = reader.read(&mut buf)?;
        if n == 0 {
            break;
        }
        writer.write_all(&buf[..n])?;
        total += n as u64;
    }
    Ok(total)
}

/// Atomically write a stream to `out_path` via `<out_path>.rprtmp` -> flush -> rename.
/// On any error (including CRC mismatch or cancel), removes `.rprtmp` so no corrupt file remains.
fn atomic_extract_stream<R: Read + ?Sized>(
    reader: &mut R,
    out_path: &Path,
    buf_size: usize,
    overwrite: bool,
    cancel_check: Option<&mut dyn FnMut() -> bool>,
) -> Result<bool> {
    if !overwrite && out_path.exists() {
        return Ok(false);
    }
    if let Some(parent) = out_path.parent() {
        fs::create_dir_all(parent)?;
    }
    let tmp = temp_path_for(out_path);
    let write_res: Result<u64> = (|| {
        let file = File::create(&tmp)?;
        advise_sequential(&file);
        let mut writer = BufWriter::with_capacity(buf_size, file);
        let written = copy_buffered_cancellable(reader, &mut writer, buf_size, cancel_check)?;
        writer.flush()?;
        Ok(written)
    })();

    match write_res {
        Ok(_) => {
            if out_path.exists() {
                let _ = fs::remove_file(out_path);
            }
            fs::rename(&tmp, out_path)?;
            Ok(true)
        }
        Err(e) => {
            let _ = fs::remove_file(&tmp);
            Err(e)
        }
    }
}

struct TempFileGuard(Option<PathBuf>);
impl Drop for TempFileGuard {
    fn drop(&mut self) {
        if let Some(p) = self.0.take() {
            let _ = fs::remove_file(p);
        }
    }
}

static ARCHIVE_WORK_SEQ: AtomicU64 = AtomicU64::new(1);

struct TempDirGuard(Option<PathBuf>);
impl Drop for TempDirGuard {
    fn drop(&mut self) {
        if let Some(p) = self.0.take() {
            let _ = fs::remove_dir_all(p);
        }
    }
}

fn create_temp_work_dir(near_path: &Path, tag: &str) -> std::result::Result<(PathBuf, TempDirGuard), String> {
    let parent = near_path
        .parent()
        .filter(|p| !p.as_os_str().is_empty())
        .unwrap_or_else(|| Path::new("."));
    fs::create_dir_all(parent)
        .map_err(|e| format!("Gagal membuat folder kerja sementara: {}", e))?;
    let seq = ARCHIVE_WORK_SEQ.fetch_add(1, Ordering::Relaxed);
    let dir = parent.join(format!(".rpr_{}_{}_{}", tag, std::process::id(), seq));
    if dir.exists() {
        let _ = fs::remove_dir_all(&dir);
    }
    fs::create_dir_all(&dir)
        .map_err(|e| format!("Gagal membuat folder kerja sementara: {}", e))?;
    Ok((dir.clone(), TempDirGuard(Some(dir))))
}

fn entry_name_from_path(p: &str) -> String {
    let trimmed = p.trim_end_matches('/');
    trimmed
        .rsplit('/')
        .next()
        .unwrap_or(trimmed)
        .to_string()
}

fn build_info(format: ArchiveFormat, entries: &[ArchiveEntry], archive_size: u64) -> ArchiveInfo {
    let mut file_count = 0usize;
    let mut dir_count = 0usize;
    let mut total_size = 0u64;
    let mut encrypted = false;

    for e in entries {
        if e.is_dir {
            dir_count += 1;
        } else {
            file_count += 1;
            total_size = total_size.saturating_add(e.size);
        }
        if e.encrypted {
            encrypted = true;
        }
    }

    ArchiveInfo {
        format: format.as_str().to_string(),
        file_count,
        dir_count,
        total_size,
        compressed_size: archive_size,
        encrypted,
    }
}

/// Decompresses an `.xz` stream to a temporary disk file (avoiding full-RAM Vec OOM on large `.tar.xz`).
fn decompress_xz_to_temp(
    archive_path: &Path,
    work_dir: &Path,
) -> Result<(PathBuf, TempFileGuard)> {
    fs::create_dir_all(work_dir)?;
    let tmp_tar = work_dir.join(format!(".rpr_xz_{}.tar.rprtmp", std::process::id()));
    let res: Result<()> = (|| {
        let (raw_reader, size) = ArchiveReader::open(archive_path)?;
        let buf_sz = adaptive_buf_size(size);
        let mut reader = BufReader::with_capacity(buf_sz, raw_reader);
        let f = File::create(&tmp_tar)?;
        advise_sequential(&f);
        let mut writer = BufWriter::with_capacity(buf_sz, f);
        lzma_rs::xz_decompress(&mut reader, &mut writer)
            .map_err(|e| anyhow!("Gagal dekompresi XZ: {}", e))?;
        writer.flush()?;
        Ok(())
    })();
    if let Err(e) = res {
        let _ = fs::remove_file(&tmp_tar);
        return Err(e);
    }
    Ok((tmp_tar.clone(), TempFileGuard(Some(tmp_tar))))
}

/// Stream `.tar.xz` via bounded memory pipe without writing temp files to disk (used by text reader).
struct ChannelWriter(mpsc::SyncSender<Vec<u8>>);
impl Write for ChannelWriter {
    fn write(&mut self, buf: &[u8]) -> io::Result<usize> {
        if !buf.is_empty() {
            self.0
                .send(buf.to_vec())
                .map_err(|_| io::Error::new(io::ErrorKind::BrokenPipe, "reader closed"))?;
        }
        Ok(buf.len())
    }
    fn flush(&mut self) -> io::Result<()> {
        Ok(())
    }
}

struct ChannelReader {
    rx: mpsc::Receiver<Vec<u8>>,
    cur: Vec<u8>,
    pos: usize,
}

impl Read for ChannelReader {
    fn read(&mut self, out: &mut [u8]) -> io::Result<usize> {
        while self.pos >= self.cur.len() {
            match self.rx.recv() {
                Ok(chunk) => {
                    self.cur = chunk;
                    self.pos = 0;
                }
                Err(_) => return Ok(0),
            }
        }
        let n = (self.cur.len() - self.pos).min(out.len());
        out[..n].copy_from_slice(&self.cur[self.pos..self.pos + n]);
        self.pos += n;
        Ok(n)
    }
}

fn single_file_stem(archive_path: &Path) -> String {
    let name = archive_path
        .file_name()
        .and_then(|s| s.to_str())
        .unwrap_or("output");
    let without_split = if name.to_lowercase().ends_with(".001") {
        &name[..name.len() - 4]
    } else {
        name
    };
    Path::new(without_split)
        .file_stem()
        .and_then(|s| s.to_str())
        .unwrap_or("output")
        .to_string()
}

pub fn list_archive(
    archive_path: &Path,
    password: Option<&str>,
) -> Result<(ArchiveInfo, Vec<ArchiveEntry>)> {
    let format = ArchiveFormat::detect(archive_path)
        .ok_or_else(|| anyhow!("Format arsip tidak didukung: {}", archive_path.display()))?;
    let archive_size = archive_total_size(archive_path);

    let entries = match format {
        ArchiveFormat::Zip => list_zip(archive_path)?,
        ArchiveFormat::SevenZ => list_7z(archive_path, password)?,
        ArchiveFormat::Rar => list_rar(archive_path, password)?,
        ArchiveFormat::Iso => iso::list_iso_path(archive_path)?,
        ArchiveFormat::Rzx => rzx::list_rzx(archive_path, password)?,
        ArchiveFormat::Tar => {
            let (reader, _) = ArchiveReader::open(archive_path)?;
            list_tar(reader)?
        }
        ArchiveFormat::TarGz => {
            let (reader, _) = ArchiveReader::open(archive_path)?;
            list_tar(GzDecoder::new(reader))?
        }
        ArchiveFormat::TarBz2 => {
            let (reader, _) = ArchiveReader::open(archive_path)?;
            list_tar(bzip2_rs::DecoderReader::new(reader))?
        }
        ArchiveFormat::TarXz => {
            let tmp_dir = archive_path.parent().unwrap_or_else(|| Path::new("."));
            let (tmp_tar, _guard) = decompress_xz_to_temp(archive_path, tmp_dir)?;
            let f = open_sequential(&tmp_tar)?;
            list_tar(BufReader::with_capacity(adaptive_buf_size(archive_size), f))?
        }
        ArchiveFormat::TarZst => {
            let (reader, _) = ArchiveReader::open(archive_path)?;
            list_tar(ZstdStreamDecoder::new(reader))?
        }
        ArchiveFormat::Gz | ArchiveFormat::Bz2 | ArchiveFormat::Xz | ArchiveFormat::Zst => {
            let stem = single_file_stem(archive_path);
            vec![ArchiveEntry {
                path: stem.clone(),
                name: stem,
                is_dir: false,
                size: archive_size,
                compressed_size: archive_size,
                encrypted: false,
                modified: 0,
            }]
        }
    };

    let info = build_info(format, &entries, archive_size);
    Ok((info, entries))
}

fn list_zip_reader<R: Read + Seek>(reader: R) -> Result<Vec<ArchiveEntry>> {
    let mut archive = ZipArchive::new(reader)?;
    let mut entries = Vec::with_capacity(archive.len());

    for i in 0..archive.len() {
        let raw = archive.by_index_raw(i)?;
        let norm = normalize_entry_path(raw.name());
        if norm.is_empty() {
            continue;
        }
        let is_dir = raw.is_dir() || raw.name().ends_with('/');
        entries.push(ArchiveEntry {
            name: entry_name_from_path(&norm),
            path: norm,
            is_dir,
            size: raw.size(),
            compressed_size: raw.compressed_size(),
            encrypted: raw.encrypted(),
            modified: 0,
        });
    }
    Ok(entries)
}

fn list_zip(path: &Path) -> Result<Vec<ArchiveEntry>> {
    if let Some(mmap) = try_mmap_unsplit(path) {
        return list_zip_reader(io::Cursor::new(&mmap[..]));
    }
    let (reader, _) = ArchiveReader::open(path)?;
    list_zip_reader(reader)
}

fn list_7z(path: &Path, password: Option<&str>) -> Result<Vec<ArchiveEntry>> {
    let pw = match password {
        Some(p) if !p.is_empty() => sevenz_rust2::Password::from(p),
        _ => sevenz_rust2::Password::empty(),
    };
    let (reader, _) = ArchiveReader::open(path)?;
    let sz_reader = sevenz_rust2::SevenZReader::new(reader, pw)
        .map_err(|e| anyhow!("Gagal membuka 7z: {}", e))?;
    let mut entries = Vec::new();
    for f in &sz_reader.archive().files {
        let norm = normalize_entry_path(f.name());
        if norm.is_empty() {
            continue;
        }
        entries.push(ArchiveEntry {
            name: entry_name_from_path(&norm),
            path: norm,
            is_dir: f.is_directory(),
            size: f.size(),
            compressed_size: f.compressed_size,
            encrypted: false,
            modified: 0,
        });
    }
    Ok(entries)
}

#[cfg(feature = "rar")]
fn list_rar(path: &Path, password: Option<&str>) -> Result<Vec<ArchiveEntry>> {
    let archive = match password {
        Some(p) if !p.is_empty() => unrar::Archive::with_password(path, p),
        _ => unrar::Archive::new(path),
    };
    let mut open = archive
        .open_for_listing()
        .map_err(|e| anyhow!("Gagal membuka RAR: {:?}", e))?;
    let mut entries = Vec::new();
    while let Some(header) = open
        .read_header()
        .map_err(|e| anyhow!("Gagal membaca header RAR: {:?}", e))?
    {
        let entry = header.entry();
        let raw_name = entry.filename.to_string_lossy().to_string();
        let norm = normalize_entry_path(&raw_name);
        if !norm.is_empty() {
            entries.push(ArchiveEntry {
                name: entry_name_from_path(&norm),
                path: norm,
                is_dir: entry.is_directory(),
                size: entry.unpacked_size,
                compressed_size: 0,
                encrypted: entry.is_encrypted(),
                modified: entry.file_time as i64,
            });
        }
        open = header
            .skip()
            .map_err(|e| anyhow!("Gagal membaca entri RAR: {:?}", e))?;
    }
    Ok(entries)
}

#[cfg(not(feature = "rar"))]
fn list_rar(_path: &Path, _password: Option<&str>) -> Result<Vec<ArchiveEntry>> {
    Err(anyhow!("Fitur RAR tidak aktif pada build ini"))
}

fn list_tar<R: Read>(reader: R) -> Result<Vec<ArchiveEntry>> {
    let mut archive = tar::Archive::new(reader);
    let mut entries = Vec::new();
    for entry_res in archive.entries()? {
        let entry = entry_res?;
        let raw = entry.path()?.to_string_lossy().to_string();
        let norm = normalize_entry_path(&raw);
        if norm.is_empty() {
            continue;
        }
        let is_dir = entry.header().entry_type().is_dir();
        let size = entry.header().size().unwrap_or(0);
        let mtime = entry.header().mtime().unwrap_or(0) as i64;
        entries.push(ArchiveEntry {
            name: entry_name_from_path(&norm),
            path: norm,
            is_dir,
            size,
            compressed_size: size,
            encrypted: false,
            modified: mtime,
        });
    }
    Ok(entries)
}

pub fn extract_all(
    archive_path: &Path,
    dest_dir: &Path,
    password: Option<&str>,
    progress: Option<ProgressFn<'_>>,
) -> Result<usize> {
    extract_all_inner(archive_path, dest_dir, password, true, progress)
}

/// Pro extraction with `overwrite` control and automatic recovery/salvage (`auto_heal`).
pub fn extract_all_pro(
    archive_path: &Path,
    dest_dir: &Path,
    password: Option<&str>,
    auto_heal: bool,
    overwrite: bool,
    mut progress: Option<ProgressFn<'_>>,
) -> Result<ExtractProOutcome> {
    if ArchiveFormat::detect(archive_path) == Some(ArchiveFormat::Rzx) {
        return rzx::extract_rzx_all(
            archive_path,
            dest_dir,
            password,
            auto_heal,
            overwrite,
            progress,
            None,
        );
    }

    let first_err = match extract_all_inner(
        archive_path,
        dest_dir,
        password,
        overwrite,
        progress.as_deref_mut().map(|p| p as ProgressFn<'_>),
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

    // Step 1: Attempt mathematical Reed-Solomon repair if sibling `.rprrec` exists
    if recovery::recovery_path_for(archive_path).exists() {
        if let Ok(stats) = recovery::repair_with_recovery(archive_path) {
            if stats.repaired_shards > 0 || stats.total_stripes > 0 {
                if let Ok(count) = extract_all_inner(
                    archive_path,
                    dest_dir,
                    password,
                    overwrite,
                    progress.as_deref_mut().map(|p| p as ProgressFn<'_>),
                ) {
                    return Ok(ExtractProOutcome {
                        extracted_count: count,
                        healed: true,
                        heal_message: Some(
                            "Diperbaiki otomatis dengan Recovery Record (Reed-Solomon)".to_string(),
                        ),
                    });
                }
            }
        }
    }

    // Step 2: Format-specific salvage when no Recovery Record repaired the archive
    let format = ArchiveFormat::detect(archive_path);
    match format {
        Some(ArchiveFormat::Zip) => {
            if let Ok(count) = salvage_zip(archive_path, dest_dir, overwrite, progress) {
                if count > 0 {
                    return Ok(ExtractProOutcome {
                        extracted_count: count,
                        healed: true,
                        heal_message: Some(format!(
                            "{} file diselamatkan via ZIP Local Header Salvage",
                            count
                        )),
                    });
                }
            }
        }
        Some(ArchiveFormat::Rar) => {
            if let Ok(count) = extract_rar_salvage(archive_path, dest_dir, password, overwrite) {
                if count > 0 {
                    return Ok(ExtractProOutcome {
                        extracted_count: count,
                        healed: true,
                        heal_message: Some(format!(
                            "{} file diselamatkan dari arsip RAR rusak (KeepBroken)",
                            count
                        )),
                    });
                }
            }
        }
        _ => {}
    }

    Err(first_err)
}

fn extract_all_inner(
    archive_path: &Path,
    dest_dir: &Path,
    password: Option<&str>,
    overwrite: bool,
    mut progress: Option<ProgressFn<'_>>,
) -> Result<usize> {
    fs::create_dir_all(dest_dir)?;
    let format = ArchiveFormat::detect(archive_path)
        .ok_or_else(|| anyhow!("Format arsip tidak didukung"))?;

    match format {
        ArchiveFormat::Zip => extract_zip_all(archive_path, dest_dir, password, overwrite, progress),
        ArchiveFormat::SevenZ => extract_7z_all(archive_path, dest_dir, password, overwrite, progress),
        ArchiveFormat::Rar => extract_rar_all(archive_path, dest_dir, password, overwrite, progress),
        ArchiveFormat::Iso => iso::extract_iso_all_path(
            archive_path,
            dest_dir,
            overwrite,
            |cur, tot, name| check_progress(&mut progress, cur, tot, name),
        ),
        ArchiveFormat::Rzx => {
            rzx::extract_rzx_all(
                archive_path,
                dest_dir,
                password,
                false,
                overwrite,
                progress,
                None,
            )
            .map(|o| o.extracted_count)
        }
        ArchiveFormat::Tar => {
            let (reader, size) = ArchiveReader::open(archive_path)?;
            extract_tar_all(reader, dest_dir, adaptive_buf_size(size), overwrite, progress)
        }
        ArchiveFormat::TarGz => {
            let (reader, size) = ArchiveReader::open(archive_path)?;
            extract_tar_all(
                GzDecoder::new(reader),
                dest_dir,
                adaptive_buf_size(size),
                overwrite,
                progress,
            )
        }
        ArchiveFormat::TarBz2 => {
            let (reader, size) = ArchiveReader::open(archive_path)?;
            extract_tar_all(
                bzip2_rs::DecoderReader::new(reader),
                dest_dir,
                adaptive_buf_size(size),
                overwrite,
                progress,
            )
        }
        ArchiveFormat::TarXz => {
            let (tmp_tar, _guard) = decompress_xz_to_temp(archive_path, dest_dir)?;
            let f = open_sequential(&tmp_tar)?;
            let size = f.metadata().map(|m| m.len()).unwrap_or(0);
            let buf_sz = adaptive_buf_size(size);
            extract_tar_all(
                BufReader::with_capacity(buf_sz, f),
                dest_dir,
                buf_sz,
                overwrite,
                progress,
            )
        }
        ArchiveFormat::TarZst => {
            let (reader, size) = ArchiveReader::open(archive_path)?;
            extract_tar_all(
                ZstdStreamDecoder::new(reader),
                dest_dir,
                adaptive_buf_size(size),
                overwrite,
                progress,
            )
        }
        ArchiveFormat::Gz => {
            let name = single_file_stem(archive_path);
            let out_path = safe_join(dest_dir, &name)?;
            let (reader, size) = ArchiveReader::open(archive_path)?;
            let mut dec = GzDecoder::new(reader);
            let wrote = atomic_extract_stream(
                &mut dec,
                &out_path,
                adaptive_buf_size(size),
                overwrite,
                None,
            )?;
            check_progress(&mut progress, 1, 1, &name)?;
            Ok(usize::from(wrote))
        }
        ArchiveFormat::Bz2 => {
            let name = single_file_stem(archive_path);
            let out_path = safe_join(dest_dir, &name)?;
            let (reader, size) = ArchiveReader::open(archive_path)?;
            let mut dec = bzip2_rs::DecoderReader::new(reader);
            let wrote = atomic_extract_stream(
                &mut dec,
                &out_path,
                adaptive_buf_size(size),
                overwrite,
                None,
            )?;
            check_progress(&mut progress, 1, 1, &name)?;
            Ok(usize::from(wrote))
        }
        ArchiveFormat::Zst => {
            let name = single_file_stem(archive_path);
            let out_path = safe_join(dest_dir, &name)?;
            let (reader, size) = ArchiveReader::open(archive_path)?;
            let mut dec = ZstdStreamDecoder::new(reader);
            let wrote = atomic_extract_stream(
                &mut dec,
                &out_path,
                adaptive_buf_size(size),
                overwrite,
                None,
            )?;
            check_progress(&mut progress, 1, 1, &name)?;
            Ok(usize::from(wrote))
        }
        ArchiveFormat::Xz => {
            let name = single_file_stem(archive_path);
            let out_path = safe_join(dest_dir, &name)?;
            if !overwrite && out_path.exists() {
                check_progress(&mut progress, 1, 1, &name)?;
                return Ok(0);
            }
            if let Some(parent) = out_path.parent() {
                fs::create_dir_all(parent)?;
            }
            let tmp = temp_path_for(&out_path);
            let res: Result<()> = (|| {
                let (raw_reader, size) = ArchiveReader::open(archive_path)?;
                let buf_sz = adaptive_buf_size(size);
                let mut reader = BufReader::with_capacity(buf_sz, raw_reader);
                let f = File::create(&tmp)?;
                advise_sequential(&f);
                let mut out = BufWriter::with_capacity(buf_sz, f);
                lzma_rs::xz_decompress(&mut reader, &mut out)
                    .map_err(|e| anyhow!("Gagal dekompresi XZ: {}", e))?;
                out.flush()?;
                Ok(())
            })();
            match res {
                Ok(()) => {
                    if out_path.exists() {
                        let _ = fs::remove_file(&out_path);
                    }
                    fs::rename(&tmp, &out_path)?;
                }
                Err(e) => {
                    let _ = fs::remove_file(&tmp);
                    return Err(e);
                }
            }
            check_progress(&mut progress, 1, 1, &name)?;
            Ok(1)
        }
    }
}

/// High-speed ZIP extraction:
/// - Parallel multi-core (up to 4 thermal-safe threads via rayon) for >= 4 entries
/// - Adaptive 256 KB - 2 MB buffered I/O + atomic `.rprtmp` writes
fn extract_zip_all(
    archive_path: &Path,
    dest_dir: &Path,
    password: Option<&str>,
    overwrite: bool,
    mut progress: Option<ProgressFn<'_>>,
) -> Result<usize> {
    let total_entries = {
        let (reader, _) = ArchiveReader::open(archive_path)?;
        let archive = ZipArchive::new(reader)?;
        archive.len()
    };

    if total_entries == 0 {
        return Ok(0);
    }

    if total_entries < 4 {
        let (reader, _) = ArchiveReader::open(archive_path)?;
        let mut archive = ZipArchive::new(reader)?;
        let total = total_entries as u64;
        let mut count = 0usize;

        for i in 0..total_entries {
            let mut entry = match password {
                Some(pw) if !pw.is_empty() => archive
                    .by_index_decrypt(i, pw.as_bytes())
                    .map_err(|e| anyhow!("Password salah atau gagal dekripsi: {}", e))?,
                _ => archive.by_index(i)?,
            };

            let norm = normalize_entry_path(entry.name());
            if norm.is_empty() {
                continue;
            }
            let out_path = safe_join(dest_dir, &norm)?;

            if entry.is_dir() || entry.name().ends_with('/') {
                fs::create_dir_all(&out_path)?;
            } else {
                let buf_sz = adaptive_buf_size(entry.size());
                let mut cancel_fn = || {
                    if let Some(cb) = progress.as_mut() {
                        !cb(i as u64, total, &norm)
                    } else {
                        false
                    }
                };
                if atomic_extract_stream(
                    &mut entry,
                    &out_path,
                    buf_sz,
                    overwrite,
                    Some(&mut cancel_fn),
                )? {
                    count += 1;
                }
            }
            check_progress(&mut progress, (i + 1) as u64, total, &norm)?;
        }
        return Ok(count);
    }

    let threads = thermal_safe_threads();
    let pool = rayon::ThreadPoolBuilder::new()
        .num_threads(threads)
        .build()
        .map_err(|e| anyhow!("Gagal membuat thread pool: {}", e))?;

    let cancelled = AtomicBool::new(false);
    let completed = AtomicU64::new(0);
    let extracted_files = AtomicU64::new(0);
    let last_name = Mutex::new(String::new());
    let total = total_entries as u64;
    let pw_owned = password.map(|s| s.to_string());

    let indices: Vec<usize> = (0..total_entries).collect();
    for batch in indices.chunks(16) {
        if cancelled.load(Ordering::Relaxed) {
            anyhow::bail!("{}", CANCELLED_ERR_MARKER);
        }
        let batch_res: Result<()> = pool.install(|| {
            batch.par_iter().try_for_each_init(
                || -> Result<ZipArchive<ArchiveReader>> {
                    let (r, _) = ArchiveReader::open(archive_path)?;
                    Ok(ZipArchive::new(r)?)
                },
                |archive_res, &idx| -> Result<()> {
                    if cancelled.load(Ordering::Relaxed) {
                        anyhow::bail!("{}", CANCELLED_ERR_MARKER);
                    }
                    let archive = match archive_res.as_mut() {
                        Ok(a) => a,
                        Err(e) => return Err(anyhow!("Gagal membuka ZIP worker: {}", e)),
                    };

                    let mut entry = match pw_owned.as_deref() {
                        Some(pw) if !pw.is_empty() => archive
                            .by_index_decrypt(idx, pw.as_bytes())
                            .map_err(|e| anyhow!("Password salah atau gagal dekripsi: {}", e))?,
                        _ => archive.by_index(idx)?,
                    };

                    let norm = normalize_entry_path(entry.name());
                    if norm.is_empty() {
                        completed.fetch_add(1, Ordering::Relaxed);
                        return Ok(());
                    }
                    let out_path = safe_join(dest_dir, &norm)?;

                    if entry.is_dir() || entry.name().ends_with('/') {
                        fs::create_dir_all(&out_path)?;
                    } else {
                        let buf_sz = adaptive_buf_size(entry.size());
                        let mut cancel_check = || cancelled.load(Ordering::Relaxed);
                        if atomic_extract_stream(
                            &mut entry,
                            &out_path,
                            buf_sz,
                            overwrite,
                            Some(&mut cancel_check),
                        )? {
                            extracted_files.fetch_add(1, Ordering::Relaxed);
                        }
                    }

                    completed.fetch_add(1, Ordering::Relaxed);
                    if let Ok(mut name_guard) = last_name.try_lock() {
                        *name_guard = norm;
                    }
                    Ok(())
                },
            )
        });
        batch_res?;

        let cur = completed.load(Ordering::Relaxed);
        let cur_name = last_name.lock().map(|g| g.clone()).unwrap_or_default();
        if let Some(cb) = progress.as_mut() {
            if !cb(cur, total, &cur_name) {
                cancelled.store(true, Ordering::Relaxed);
                anyhow::bail!("{}", CANCELLED_ERR_MARKER);
            }
        }
    }

    Ok(extracted_files.load(Ordering::Relaxed) as usize)
}

fn extract_7z_all(
    archive_path: &Path,
    dest_dir: &Path,
    password: Option<&str>,
    overwrite: bool,
    mut progress: Option<ProgressFn<'_>>,
) -> Result<usize> {
    let pw = match password {
        Some(p) if !p.is_empty() => sevenz_rust2::Password::from(p),
        _ => sevenz_rust2::Password::empty(),
    };
    let (raw_reader, _) = ArchiveReader::open(archive_path)?;
    let mut reader = sevenz_rust2::SevenZReader::new(raw_reader, pw)
        .map_err(|e| anyhow!("Gagal membuka 7z: {}", e))?;
    let total = reader.archive().files.len() as u64;
    let mut idx = 0u64;
    let mut count = 0usize;

    reader
        .for_each_entries(|entry, data| {
            idx += 1;
            let norm = normalize_entry_path(entry.name());
            if norm.is_empty() {
                return Ok(true);
            }
            let out_path = safe_join(dest_dir, &norm)
                .map_err(|e| sevenz_rust2::Error::Other(e.to_string().into()))?;
            if entry.is_directory() {
                fs::create_dir_all(&out_path)?;
            } else {
                let buf_sz = adaptive_buf_size(entry.size());
                let mut cancel_fn = || {
                    if let Some(cb) = progress.as_mut() {
                        !cb(idx, total, &norm)
                    } else {
                        false
                    }
                };
                let wrote = atomic_extract_stream(
                    data,
                    &out_path,
                    buf_sz,
                    overwrite,
                    Some(&mut cancel_fn),
                )
                .map_err(|e| sevenz_rust2::Error::Other(e.to_string().into()))?;
                if wrote {
                    count += 1;
                }
            }
            if let Some(cb) = progress.as_mut() {
                if !cb(idx, total, &norm) {
                    return Err(sevenz_rust2::Error::Other(CANCELLED_ERR_MARKER.into()));
                }
            }
            Ok(true)
        })
        .map_err(|e| {
            let msg = e.to_string();
            if msg.contains(CANCELLED_ERR_MARKER) {
                anyhow!("{}", CANCELLED_ERR_MARKER)
            } else {
                anyhow!("Gagal ekstrak 7z: {}", msg)
            }
        })?;

    Ok(count)
}

#[cfg(feature = "rar")]
fn extract_rar_all(
    archive_path: &Path,
    dest_dir: &Path,
    password: Option<&str>,
    overwrite: bool,
    mut progress: Option<ProgressFn<'_>>,
) -> Result<usize> {
    let archive = match password {
        Some(p) if !p.is_empty() => unrar::Archive::with_password(archive_path, p),
        _ => unrar::Archive::new(archive_path),
    };
    let mut open = archive
        .open_for_processing()
        .map_err(|e| anyhow!("Gagal memproses RAR: {:?}", e))?;
    let mut count = 0usize;
    let mut idx = 0u64;

    while let Some(header) = open
        .read_header()
        .map_err(|e| anyhow!("Gagal membaca header RAR: {:?}", e))?
    {
        idx += 1;
        let raw_name = header.entry().filename.to_string_lossy().to_string();
        let norm = normalize_entry_path(&raw_name);
        let is_dir = header.entry().is_directory();

        if norm.is_empty() {
            open = header
                .skip()
                .map_err(|e| anyhow!("Gagal skip entri RAR: {:?}", e))?;
            continue;
        }

        let out_path = safe_join(dest_dir, &norm)?;
        if is_dir {
            fs::create_dir_all(&out_path)?;
            open = header
                .skip()
                .map_err(|e| anyhow!("Gagal skip direktori RAR: {:?}", e))?;
        } else if !overwrite && out_path.exists() {
            open = header
                .skip()
                .map_err(|e| anyhow!("Gagal skip entri RAR: {:?}", e))?;
        } else {
            if let Some(parent) = out_path.parent() {
                fs::create_dir_all(parent)?;
            }
            let tmp = temp_path_for(&out_path);
            match header.extract_to(&tmp) {
                Ok(next_open) => {
                    if out_path.exists() {
                        let _ = fs::remove_file(&out_path);
                    }
                    fs::rename(&tmp, &out_path)?;
                    open = next_open;
                    count += 1;
                }
                Err(e) => {
                    let _ = fs::remove_file(&tmp);
                    return Err(anyhow!("Gagal ekstrak file RAR {}: {:?}", norm, e));
                }
            }
        }

        check_progress(&mut progress, idx, 0, &norm)?;
    }
    Ok(count)
}

#[cfg(not(feature = "rar"))]
fn extract_rar_all(
    _archive_path: &Path,
    _dest_dir: &Path,
    _password: Option<&str>,
    _overwrite: bool,
    _progress: Option<ProgressFn<'_>>,
) -> Result<usize> {
    Err(anyhow!("Fitur RAR tidak aktif pada build ini"))
}

/// Salvage intact/partial entries from a damaged RAR using `ROADOF_KEEPBROKEN`.
#[cfg(feature = "rar")]
fn extract_rar_salvage(
    archive_path: &Path,
    dest_dir: &Path,
    password: Option<&str>,
    overwrite: bool,
) -> Result<usize> {
    use std::ffi::CString;

    struct RarHandle(*const unrar_sys::Handle);
    impl Drop for RarHandle {
        fn drop(&mut self) {
            if !self.0.is_null() {
                unsafe {
                    unrar_sys::RARCloseArchive(self.0);
                }
            }
        }
    }

    #[cfg(not(any(target_os = "linux", target_os = "netbsd")))]
    let arc_w = widestring::WideCString::from_os_str(archive_path)
        .map_err(|e| anyhow!("Path RAR tidak valid: {}", e))?;
    #[cfg(any(target_os = "linux", target_os = "netbsd"))]
    let arc_c = CString::new(archive_path.as_os_str().as_encoded_bytes())
        .map_err(|e| anyhow!("Path RAR tidak valid: {}", e))?;

    #[cfg(not(any(target_os = "linux", target_os = "netbsd")))]
    let mut data = unrar_sys::OpenArchiveDataEx::new(arc_w.as_ptr().cast(), unrar_sys::RAR_OM_EXTRACT);
    #[cfg(any(target_os = "linux", target_os = "netbsd"))]
    let mut data = unrar_sys::OpenArchiveDataEx::new(arc_c.as_ptr(), unrar_sys::RAR_OM_EXTRACT);

    data.op_flags = unrar_sys::ROADOF_KEEPBROKEN;

    let raw_handle = unsafe { unrar_sys::RAROpenArchiveEx(&mut data as *mut _) };
    if raw_handle.is_null() {
        anyhow::bail!("Gagal membuka arsip RAR untuk salvage (code {})", data.open_result);
    }
    let handle = RarHandle(raw_handle);

    if let Some(pw) = password.filter(|p| !p.is_empty()) {
        if let Ok(cpw) = CString::new(pw) {
            unsafe {
                unrar_sys::RARSetPassword(handle.0, cpw.as_ptr());
            }
        }
    }

    let mut salvaged = 0usize;
    loop {
        let mut hdr = unrar_sys::HeaderDataEx::default();
        let read_rc = unsafe { unrar_sys::RARReadHeaderEx(handle.0, &mut hdr as *mut _) };
        if read_rc == unrar_sys::ERAR_END_ARCHIVE {
            break;
        }
        if read_rc != unrar_sys::ERAR_SUCCESS && read_rc != unrar_sys::ERAR_BAD_DATA {
            break;
        }

        let name_w = unsafe {
            widestring::WideCString::from_ptr_truncate(hdr.filename_w.as_ptr().cast(), 1024)
        };
        let norm = normalize_entry_path(&name_w.to_string_lossy());
        let is_dir = (hdr.flags & unrar_sys::RHDF_DIRECTORY) != 0;

        if norm.is_empty() {
            let _ = unsafe {
                unrar_sys::RARProcessFileW(
                    handle.0,
                    unrar_sys::RAR_SKIP,
                    std::ptr::null(),
                    std::ptr::null(),
                )
            };
            continue;
        }

        let Ok(out_path) = safe_join(dest_dir, &norm) else {
            let _ = unsafe {
                unrar_sys::RARProcessFileW(
                    handle.0,
                    unrar_sys::RAR_SKIP,
                    std::ptr::null(),
                    std::ptr::null(),
                )
            };
            continue;
        };

        if is_dir {
            let _ = fs::create_dir_all(&out_path);
            let _ = unsafe {
                unrar_sys::RARProcessFileW(
                    handle.0,
                    unrar_sys::RAR_SKIP,
                    std::ptr::null(),
                    std::ptr::null(),
                )
            };
            continue;
        }

        if !overwrite && out_path.exists() {
            let _ = unsafe {
                unrar_sys::RARProcessFileW(
                    handle.0,
                    unrar_sys::RAR_SKIP,
                    std::ptr::null(),
                    std::ptr::null(),
                )
            };
            continue;
        }

        if let Some(parent) = out_path.parent() {
            let _ = fs::create_dir_all(parent);
        }

        let proc_rc = if let Ok(dest_w) = widestring::WideCString::from_os_str(&out_path) {
            unsafe {
                unrar_sys::RARProcessFileW(
                    handle.0,
                    unrar_sys::RAR_EXTRACT,
                    std::ptr::null(),
                    dest_w.as_ptr().cast(),
                )
            }
        } else {
            unrar_sys::ERAR_UNKNOWN
        };

        if (proc_rc == unrar_sys::ERAR_SUCCESS || proc_rc == unrar_sys::ERAR_BAD_DATA)
            && out_path.exists()
        {
            salvaged += 1;
        }
    }

    Ok(salvaged)
}

#[cfg(not(feature = "rar"))]
fn extract_rar_salvage(
    _archive_path: &Path,
    _dest_dir: &Path,
    _password: Option<&str>,
    _overwrite: bool,
) -> Result<usize> {
    Err(anyhow!("Fitur RAR tidak aktif pada build ini"))
}

fn extract_tar_all<R: Read>(
    reader: R,
    dest_dir: &Path,
    buf_size: usize,
    overwrite: bool,
    mut progress: Option<ProgressFn<'_>>,
) -> Result<usize> {
    let mut archive = tar::Archive::new(reader);
    let mut count = 0usize;
    let mut idx = 0u64;
    for entry_res in archive.entries()? {
        let mut entry = entry_res?;
        idx += 1;
        let raw = entry.path()?.to_string_lossy().to_string();
        let norm = normalize_entry_path(&raw);
        if norm.is_empty() {
            continue;
        }
        let out_path = safe_join(dest_dir, &norm)?;
        if entry.header().entry_type().is_dir() {
            fs::create_dir_all(&out_path)?;
        } else {
            let entry_buf = adaptive_buf_size(entry.header().size().unwrap_or(0)).max(buf_size);
            let mut cancel_fn = || {
                if let Some(cb) = progress.as_mut() {
                    !cb(idx, 0, &norm)
                } else {
                    false
                }
            };
            if atomic_extract_stream(
                &mut entry,
                &out_path,
                entry_buf,
                overwrite,
                Some(&mut cancel_fn),
            )? {
                count += 1;
            }
        }
        check_progress(&mut progress, idx, 0, &norm)?;
    }
    Ok(count)
}

/// Find the next ZIP Local File Header (`PK\x03\x04`) starting at or after `start_pos` using
/// constant-memory chunked `memchr` scanning.
fn find_next_zip_local_header(
    reader: &mut ArchiveReader,
    total_len: u64,
    start_pos: u64,
) -> Result<Option<u64>> {
    const CHUNK: usize = 256 * 1024;
    if start_pos + 30 > total_len {
        return Ok(None);
    }
    let mut pos = start_pos;
    let mut buf = vec![0u8; CHUNK + 3];
    let mut carry = 0usize;

    reader.seek(SeekFrom::Start(pos))?;
    while pos < total_len {
        let n = reader.read(&mut buf[carry..carry + CHUNK])?;
        if n == 0 {
            break;
        }
        let avail = carry + n;
        let mut search_from = 0usize;
        while let Some(rel) = memchr::memchr(0x50, &buf[search_from..avail]) {
            let idx = search_from + rel;
            if idx + 4 <= avail {
                if &buf[idx..idx + 4] == b"PK\x03\x04" {
                    let abs = pos - carry as u64 + idx as u64;
                    return Ok(Some(abs));
                }
                search_from = idx + 1;
            } else {
                break;
            }
        }
        let keep = avail.min(3);
        buf.copy_within(avail - keep..avail, 0);
        carry = keep;
        pos += n as u64;
    }
    Ok(None)
}

fn parse_zip64_extra(extra: &[u8], need_uncomp: bool, need_comp: bool) -> (Option<u64>, Option<u64>) {
    let mut p = 0usize;
    while p + 4 <= extra.len() {
        let id = u16::from_le_bytes([extra[p], extra[p + 1]]);
        let sz = u16::from_le_bytes([extra[p + 2], extra[p + 3]]) as usize;
        p += 4;
        if p + sz > extra.len() {
            break;
        }
        if id == 0x0001 {
            let field = &extra[p..p + sz];
            let mut off = 0usize;
            let uncomp = if need_uncomp && off + 8 <= field.len() {
                let v = u64::from_le_bytes(field[off..off + 8].try_into().unwrap());
                off += 8;
                Some(v)
            } else {
                None
            };
            let comp = if need_comp && off + 8 <= field.len() {
                Some(u64::from_le_bytes(field[off..off + 8].try_into().unwrap()))
            } else {
                None
            };
            return (uncomp, comp);
        }
        p += sz;
    }
    (None, None)
}

fn salvage_copy_and_crc<R: Read>(
    reader: &mut R,
    out_path: &Path,
    expected_crc: u32,
    expected_size: Option<u64>,
    buf_size: usize,
) -> Result<()> {
    if let Some(parent) = out_path.parent() {
        fs::create_dir_all(parent)?;
    }
    let tmp = temp_path_for(out_path);
    let res: Result<()> = (|| {
        let f = File::create(&tmp)?;
        advise_sequential(&f);
        let mut writer = BufWriter::with_capacity(buf_size, f);
        let mut hasher = crc32fast::Hasher::new();
        let mut buf = vec![0u8; buf_size.max(64 * 1024)];
        let mut written = 0u64;
        loop {
            let n = reader.read(&mut buf)?;
            if n == 0 {
                break;
            }
            hasher.update(&buf[..n]);
            writer.write_all(&buf[..n])?;
            written += n as u64;
        }
        writer.flush()?;
        if let Some(exp_sz) = expected_size {
            if written != exp_sz {
                anyhow::bail!("Ukuran hasil salvage tidak cocok");
            }
        }
        if hasher.finalize() != expected_crc {
            anyhow::bail!("CRC32 salvage tidak cocok");
        }
        Ok(())
    })();

    match res {
        Ok(()) => {
            if out_path.exists() {
                let _ = fs::remove_file(out_path);
            }
            fs::rename(&tmp, out_path)?;
            Ok(())
        }
        Err(e) => {
            let _ = fs::remove_file(&tmp);
            Err(e)
        }
    }
}

/// Salvage intact files sequentially from a corrupt/truncated ZIP archive by scanning
/// `PK\x03\x04` Local File Headers and verifying CRC32 on every rescued entry.
fn salvage_zip(
    archive_path: &Path,
    dest_dir: &Path,
    overwrite: bool,
    mut progress: Option<ProgressFn<'_>>,
) -> Result<usize> {
    fs::create_dir_all(dest_dir)?;
    let (mut reader, total_len) = ArchiveReader::open(archive_path)?;
    let mut scan_pos = 0u64;
    let mut salvaged = 0usize;
    let mut idx = 0u64;

    while let Some(hdr_pos) = find_next_zip_local_header(&mut reader, total_len, scan_pos)? {
        if hdr_pos + 30 > total_len {
            break;
        }
        reader.seek(SeekFrom::Start(hdr_pos))?;
        let mut lh = [0u8; 30];
        reader.read_exact(&mut lh)?;

        let flags = u16::from_le_bytes([lh[6], lh[7]]);
        let method = u16::from_le_bytes([lh[8], lh[9]]);
        let crc32 = u32::from_le_bytes([lh[14], lh[15], lh[16], lh[17]]);
        let comp32 = u32::from_le_bytes([lh[18], lh[19], lh[20], lh[21]]);
        let uncomp32 = u32::from_le_bytes([lh[22], lh[23], lh[24], lh[25]]);
        let fn_len = u16::from_le_bytes([lh[26], lh[27]]) as usize;
        let extra_len = u16::from_le_bytes([lh[28], lh[29]]) as usize;

        if fn_len == 0 || fn_len > 4096 || extra_len > 16384 {
            scan_pos = hdr_pos + 4;
            continue;
        }

        let data_offset = hdr_pos + 30 + fn_len as u64 + extra_len as u64;
        if data_offset > total_len {
            break;
        }

        let mut fn_buf = vec![0u8; fn_len];
        let mut extra_buf = vec![0u8; extra_len];
        reader.read_exact(&mut fn_buf)?;
        reader.read_exact(&mut extra_buf)?;

        let raw_name = String::from_utf8_lossy(&fn_buf).into_owned();
        let norm = normalize_entry_path(&raw_name);
        if norm.is_empty() {
            scan_pos = data_offset;
            continue;
        }

        let Ok(out_path) = safe_join(dest_dir, &norm) else {
            scan_pos = hdr_pos + 4;
            continue;
        };

        let (z64_uncomp, z64_comp) =
            parse_zip64_extra(&extra_buf, uncomp32 == u32::MAX, comp32 == u32::MAX);
        let uncomp_size = z64_uncomp.unwrap_or(uncomp32 as u64);
        let comp_size = z64_comp.unwrap_or(comp32 as u64);
        let has_dd = (flags & 0x0008) != 0;
        let encrypted = (flags & 0x0001) != 0;

        if raw_name.ends_with('/') && uncomp_size == 0 && comp_size == 0 {
            let _ = fs::create_dir_all(&out_path);
            scan_pos = data_offset;
            continue;
        }

        if encrypted {
            scan_pos = if !has_dd && data_offset + comp_size <= total_len {
                data_offset + comp_size
            } else {
                hdr_pos + 4
            };
            continue;
        }

        if !has_dd {
            if data_offset.saturating_add(comp_size) > total_len {
                // Truncated trailing entry: stop or advance past local header
                scan_pos = hdr_pos + 4;
                continue;
            }
            if !overwrite && out_path.exists() {
                scan_pos = data_offset + comp_size;
                continue;
            }
            reader.seek(SeekFrom::Start(data_offset))?;
            let buf_sz = adaptive_buf_size(uncomp_size);
            let mut limited = (&mut reader).take(comp_size);
            let salvage_res = match method {
                0 => salvage_copy_and_crc(&mut limited, &out_path, crc32, Some(uncomp_size), buf_sz),
                8 => {
                    let mut dec = DeflateDecoder::new(limited);
                    salvage_copy_and_crc(&mut dec, &out_path, crc32, Some(uncomp_size), buf_sz)
                }
                12 => {
                    let mut dec = bzip2_rs::DecoderReader::new(limited);
                    salvage_copy_and_crc(&mut dec, &out_path, crc32, Some(uncomp_size), buf_sz)
                }
                _ => Err(anyhow!("Metode kompresi tidak didukung saat salvage")),
            };
            if salvage_res.is_ok() {
                salvaged += 1;
                idx += 1;
                let _ = check_progress(&mut progress, idx, 0, &norm);
                scan_pos = data_offset + comp_size;
            } else {
                scan_pos = hdr_pos + 4;
            }
        } else if method == 8 {
            // Deflate with Data Descriptor: DEFLATE block self-terminates at BFINAL
            reader.seek(SeekFrom::Start(data_offset))?;
            let tmp = temp_path_for(&out_path);
            let buf_sz = IO_BUF_NORMAL;
            let dd_res: Result<u64> = (|| {
                if let Some(parent) = out_path.parent() {
                    fs::create_dir_all(parent)?;
                }
                let (comp_consumed, computed_crc, written) = {
                    let mut dec = DeflateDecoder::new(BufReader::new(&mut reader));
                    let f = File::create(&tmp)?;
                    let mut w = BufWriter::with_capacity(buf_sz, f);
                    let mut hasher = crc32fast::Hasher::new();
                    let mut buf = vec![0u8; buf_sz];
                    let mut written = 0u64;
                    loop {
                        let n = dec.read(&mut buf)?;
                        if n == 0 {
                            break;
                        }
                        hasher.update(&buf[..n]);
                        w.write_all(&buf[..n])?;
                        written += n as u64;
                    }
                    w.flush()?;
                    (dec.total_in(), hasher.finalize(), written)
                };

                reader.seek(SeekFrom::Start(data_offset + comp_consumed))?;
                let mut sig = [0u8; 4];
                reader.read_exact(&mut sig)?;
                let dd_crc = if &sig == b"PK\x07\x08" {
                    let mut b = [0u8; 4];
                    reader.read_exact(&mut b)?;
                    u32::from_le_bytes(b)
                } else {
                    u32::from_le_bytes(sig)
                };
                let mut sizes = [0u8; 8];
                reader.read_exact(&mut sizes)?;
                let dd_comp = u32::from_le_bytes(sizes[0..4].try_into().unwrap()) as u64;
                let dd_uncomp = u32::from_le_bytes(sizes[4..8].try_into().unwrap()) as u64;
                if computed_crc != dd_crc || dd_comp != comp_consumed || dd_uncomp != written {
                    anyhow::bail!("Data descriptor CRC/size mismatch");
                }
                let dd_size = if &sig == b"PK\x07\x08" { 16 } else { 12 };
                Ok(data_offset + comp_consumed + dd_size)
            })();

            match dd_res {
                Ok(next_pos) => {
                    if overwrite || !out_path.exists() {
                        if out_path.exists() {
                            let _ = fs::remove_file(&out_path);
                        }
                        fs::rename(&tmp, &out_path)?;
                        salvaged += 1;
                    } else {
                        let _ = fs::remove_file(&tmp);
                    }
                    idx += 1;
                    let _ = check_progress(&mut progress, idx, 0, &norm);
                    scan_pos = next_pos;
                }
                Err(_) => {
                    let _ = fs::remove_file(&tmp);
                    scan_pos = hdr_pos + 4;
                }
            }
        } else {
            scan_pos = hdr_pos + 4;
        }
    }

    Ok(salvaged)
}

fn find_zip_entry_index<R: Read + Seek>(
    archive: &mut ZipArchive<R>,
    target_norm: &str,
    entry_path: &str,
) -> Result<usize> {
    for i in 0..archive.len() {
        let raw_name = {
            let r = archive.by_index_raw(i)?;
            normalize_entry_path(r.name())
        };
        if raw_name == target_norm {
            return Ok(i);
        }
    }
    Err(anyhow!("Entri tidak ditemukan: {}", entry_path))
}

fn extract_zip_single_reader<R: Read + Seek>(
    reader: R,
    target_norm: &str,
    entry_path: &str,
    dest_dir: &Path,
    password: Option<&str>,
) -> Result<PathBuf> {
    let mut archive = ZipArchive::new(reader)?;
    let idx = find_zip_entry_index(&mut archive, target_norm, entry_path)?;
    let mut entry = match password {
        Some(pw) if !pw.is_empty() => archive
            .by_index_decrypt(idx, pw.as_bytes())
            .map_err(|e| anyhow!("Password salah atau gagal dekripsi: {}", e))?,
        _ => archive.by_index(idx)?,
    };
    let out_path = safe_join(dest_dir, target_norm)?;
    let buf_sz = adaptive_buf_size(entry.size());
    atomic_extract_stream(&mut entry, &out_path, buf_sz, true, None)?;
    Ok(out_path)
}

fn read_zip_entry_text_reader<R: Read + Seek>(
    reader: R,
    target_norm: &str,
    entry_path: &str,
    password: Option<&str>,
    cap: usize,
) -> Result<(Vec<u8>, bool)> {
    let mut archive = ZipArchive::new(reader)?;
    let idx = find_zip_entry_index(&mut archive, target_norm, entry_path)?;
    let entry = match password {
        Some(pw) if !pw.is_empty() => archive
            .by_index_decrypt(idx, pw.as_bytes())
            .map_err(|e| anyhow!("Password salah atau gagal dekripsi: {}", e))?,
        _ => archive.by_index(idx)?,
    };
    read_bytes_limited(entry, cap)
}

/// Extract a single entry from an archive to `dest_dir` (for instant "Open With").
pub fn extract_single_entry(
    archive_path: &Path,
    entry_path: &str,
    dest_dir: &Path,
    password: Option<&str>,
) -> Result<PathBuf> {
    fs::create_dir_all(dest_dir)?;
    let target_norm = normalize_entry_path(entry_path);
    let format = ArchiveFormat::detect(archive_path)
        .ok_or_else(|| anyhow!("Format arsip tidak didukung"))?;

    match format {
        ArchiveFormat::Zip => {
            if let Some(mmap) = try_mmap_unsplit(archive_path) {
                return extract_zip_single_reader(
                    io::Cursor::new(&mmap[..]),
                    &target_norm,
                    entry_path,
                    dest_dir,
                    password,
                );
            }
            let (reader, _) = ArchiveReader::open(archive_path)?;
            extract_zip_single_reader(reader, &target_norm, entry_path, dest_dir, password)
        }
        ArchiveFormat::SevenZ => {
            let pw = match password {
                Some(p) if !p.is_empty() => sevenz_rust2::Password::from(p),
                _ => sevenz_rust2::Password::empty(),
            };
            let (raw_reader, _) = ArchiveReader::open(archive_path)?;
            let mut reader = sevenz_rust2::SevenZReader::new(raw_reader, pw)
                .map_err(|e| anyhow!("Gagal membuka 7z: {}", e))?;
            let mut found: Option<PathBuf> = None;
            reader
                .for_each_entries(|entry, data| {
                    let norm = normalize_entry_path(entry.name());
                    if norm == target_norm {
                        let out_path = safe_join(dest_dir, &norm)
                            .map_err(|e| sevenz_rust2::Error::Other(e.to_string().into()))?;
                        let buf_sz = adaptive_buf_size(entry.size());
                        atomic_extract_stream(data, &out_path, buf_sz, true, None)
                            .map_err(|e| sevenz_rust2::Error::Other(e.to_string().into()))?;
                        found = Some(out_path);
                        return Ok(false);
                    }
                    Ok(true)
                })
                .map_err(|e| anyhow!("Gagal ekstrak entri 7z: {}", e))?;
            found.ok_or_else(|| anyhow!("Entri tidak ditemukan di 7z: {}", entry_path))
        }
        #[cfg(feature = "rar")]
        ArchiveFormat::Rar => {
            let archive = match password {
                Some(p) if !p.is_empty() => unrar::Archive::with_password(archive_path, p),
                _ => unrar::Archive::new(archive_path),
            };
            let mut open = archive
                .open_for_processing()
                .map_err(|e| anyhow!("Gagal membuka RAR: {:?}", e))?;
            while let Some(header) = open
                .read_header()
                .map_err(|e| anyhow!("Gagal membaca header RAR: {:?}", e))?
            {
                let norm = normalize_entry_path(&header.entry().filename.to_string_lossy());
                if norm == target_norm {
                    let out_path = safe_join(dest_dir, &norm)?;
                    if let Some(parent) = out_path.parent() {
                        fs::create_dir_all(parent)?;
                    }
                    let tmp = temp_path_for(&out_path);
                    match header.extract_to(&tmp) {
                        Ok(_) => {
                            if out_path.exists() {
                                let _ = fs::remove_file(&out_path);
                            }
                            fs::rename(&tmp, &out_path)?;
                            return Ok(out_path);
                        }
                        Err(e) => {
                            let _ = fs::remove_file(&tmp);
                            return Err(anyhow!("Gagal ekstrak entri RAR: {:?}", e));
                        }
                    }
                }
                open = header
                    .skip()
                    .map_err(|e| anyhow!("Gagal skip entri RAR: {:?}", e))?;
            }
            Err(anyhow!("Entri tidak ditemukan di RAR: {}", entry_path))
        }
        #[cfg(not(feature = "rar"))]
        ArchiveFormat::Rar => Err(anyhow!("Fitur RAR tidak aktif pada build ini")),
        ArchiveFormat::Iso => iso::extract_iso_entry_path(archive_path, &target_norm, dest_dir),
        ArchiveFormat::Rzx => {
            rzx::extract_rzx_single(archive_path, &target_norm, dest_dir, password)
        }
        ArchiveFormat::Tar => {
            let (reader, _) = ArchiveReader::open(archive_path)?;
            extract_tar_single(reader, &target_norm, dest_dir)
        }
        ArchiveFormat::TarGz => {
            let (reader, _) = ArchiveReader::open(archive_path)?;
            extract_tar_single(GzDecoder::new(reader), &target_norm, dest_dir)
        }
        ArchiveFormat::TarBz2 => {
            let (reader, _) = ArchiveReader::open(archive_path)?;
            extract_tar_single(bzip2_rs::DecoderReader::new(reader), &target_norm, dest_dir)
        }
        ArchiveFormat::TarXz => {
            let (tmp_tar, _guard) = decompress_xz_to_temp(archive_path, dest_dir)?;
            let f = open_sequential(&tmp_tar)?;
            let sz = f.metadata().map(|m| m.len()).unwrap_or(0);
            extract_tar_single(
                BufReader::with_capacity(adaptive_buf_size(sz), f),
                &target_norm,
                dest_dir,
            )
        }
        ArchiveFormat::TarZst => {
            let (reader, _) = ArchiveReader::open(archive_path)?;
            extract_tar_single(ZstdStreamDecoder::new(reader), &target_norm, dest_dir)
        }
        ArchiveFormat::Gz | ArchiveFormat::Bz2 | ArchiveFormat::Xz | ArchiveFormat::Zst => {
            extract_all_inner(archive_path, dest_dir, password, true, None)?;
            safe_join(dest_dir, &single_file_stem(archive_path))
        }
    }
}

fn extract_tar_single<R: Read>(
    reader: R,
    target_norm: &str,
    dest_dir: &Path,
) -> Result<PathBuf> {
    let mut archive = tar::Archive::new(reader);
    for entry_res in archive.entries()? {
        let mut entry = entry_res?;
        let norm = normalize_entry_path(&entry.path()?.to_string_lossy());
        if norm == target_norm {
            let out_path = safe_join(dest_dir, &norm)?;
            let buf_sz = adaptive_buf_size(entry.header().size().unwrap_or(0));
            atomic_extract_stream(&mut entry, &out_path, buf_sz, true, None)?;
            return Ok(out_path);
        }
    }
    Err(anyhow!("Entri tidak ditemukan di TAR: {}", target_norm))
}

/// Extract multiple requested entries (exact file paths and/or folder prefixes) from an archive
/// into `dest_dir`, preserving relative paths. Returns the list of extracted file paths.
pub fn extract_selected_entries(
    archive_path: &Path,
    entry_paths: &[String],
    dest_dir: &Path,
    password: Option<&str>,
    overwrite: bool,
) -> std::result::Result<Vec<String>, String> {
    if !archive_path.exists() {
        return Err(format!("Arsip tidak ditemukan: {}", archive_path.display()));
    }
    fs::create_dir_all(dest_dir)
        .map_err(|e| format!("Gagal membuat folder tujuan: {}", e))?;

    if entry_paths.is_empty() {
        return Ok(Vec::new());
    }

    let (_info, entries) = list_archive(archive_path, password).map_err(|e| e.to_string())?;
    let mut dirs_to_create: Vec<String> = Vec::new();
    let mut files_to_extract: Vec<String> = Vec::new();
    let mut seen_dirs: HashSet<String> = HashSet::new();
    let mut seen_files: HashSet<String> = HashSet::new();

    for raw_req in entry_paths {
        let is_dir_req = raw_req.ends_with('/') || raw_req.ends_with('\\');
        let req_norm = normalize_entry_path(raw_req).trim_end_matches('/').to_string();
        if req_norm.is_empty() {
            continue;
        }
        let req_prefix = format!("{}/", req_norm);
        let mut matched_any = false;

        for entry in &entries {
            let e_norm = normalize_entry_path(&entry.path).trim_end_matches('/').to_string();
            if e_norm.is_empty() {
                continue;
            }
            let exact_match = e_norm == req_norm;
            let child_match = e_norm.starts_with(&req_prefix);

            if entry.is_dir {
                if exact_match || child_match {
                    matched_any = true;
                    if seen_dirs.insert(e_norm.clone()) {
                        dirs_to_create.push(e_norm);
                    }
                }
            } else if (!is_dir_req && exact_match) || child_match {
                matched_any = true;
                if seen_files.insert(e_norm.clone()) {
                    files_to_extract.push(e_norm);
                }
            }
        }

        if !matched_any {
            return Err(format!("Entri tidak ditemukan di arsip: {}", raw_req));
        }
    }

    if ArchiveFormat::detect(archive_path) == Some(ArchiveFormat::Rzx) && files_to_extract.len() > 1
    {
        return rzx::extract_rzx_selected(
            archive_path,
            &files_to_extract,
            &dirs_to_create,
            dest_dir,
            password,
            overwrite,
        )
        .map_err(|e| e.to_string());
    }

    for dir_rel in &dirs_to_create {
        let dir_path = safe_join(dest_dir, dir_rel).map_err(|e| e.to_string())?;
        fs::create_dir_all(&dir_path)
            .map_err(|e| format!("Gagal membuat folder tujuan: {}", e))?;
    }

    let mut extracted_paths = Vec::with_capacity(files_to_extract.len());
    for file_rel in &files_to_extract {
        let target_out = safe_join(dest_dir, file_rel).map_err(|e| e.to_string())?;
        if !overwrite && target_out.exists() {
            continue;
        }
        let out_path = extract_single_entry(archive_path, file_rel, dest_dir, password)
            .map_err(|e| e.to_string())?;
        extracted_paths.push(out_path.to_string_lossy().into_owned());
    }

    Ok(extracted_paths)
}

/// Fast built-in UTF-8 text/code reader: reads up to `max_bytes` directly in memory
/// without writing any temporary files to disk.
pub fn read_entry_text(
    archive_path: &Path,
    entry_path: &str,
    password: Option<&str>,
    max_bytes: usize,
) -> Result<(String, bool)> {
    let cap = max_bytes.clamp(1, 16 * 1024 * 1024);
    let target_norm = normalize_entry_path(entry_path);
    let format = ArchiveFormat::detect(archive_path)
        .ok_or_else(|| anyhow!("Format arsip tidak didukung"))?;

    let (bytes, truncated): (Vec<u8>, bool) = match format {
        ArchiveFormat::Zip => {
            if let Some(mmap) = try_mmap_unsplit(archive_path) {
                read_zip_entry_text_reader(
                    io::Cursor::new(&mmap[..]),
                    &target_norm,
                    entry_path,
                    password,
                    cap,
                )?
            } else {
                let (reader, _) = ArchiveReader::open(archive_path)?;
                read_zip_entry_text_reader(reader, &target_norm, entry_path, password, cap)?
            }
        }
        ArchiveFormat::SevenZ => {
            let pw = match password {
                Some(p) if !p.is_empty() => sevenz_rust2::Password::from(p),
                _ => sevenz_rust2::Password::empty(),
            };
            let (raw_reader, _) = ArchiveReader::open(archive_path)?;
            let mut reader = sevenz_rust2::SevenZReader::new(raw_reader, pw)
                .map_err(|e| anyhow!("Gagal membuka 7z: {}", e))?;
            let mut result: Option<(Vec<u8>, bool)> = None;
            reader
                .for_each_entries(|entry, data| {
                    let norm = normalize_entry_path(entry.name());
                    if norm == target_norm {
                        let read_res = read_bytes_limited(data, cap)
                            .map_err(|e| sevenz_rust2::Error::Other(e.to_string().into()))?;
                        result = Some(read_res);
                        return Ok(false);
                    }
                    Ok(true)
                })
                .map_err(|e| anyhow!("Gagal membaca entri 7z: {}", e))?;
            result.ok_or_else(|| anyhow!("Entri tidak ditemukan di 7z: {}", entry_path))?
        }
        #[cfg(feature = "rar")]
        ArchiveFormat::Rar => read_rar_entry_limited(archive_path, &target_norm, password, cap)?,
        #[cfg(not(feature = "rar"))]
        ArchiveFormat::Rar => anyhow::bail!("Fitur RAR tidak aktif pada build ini"),
        ArchiveFormat::Iso => iso::read_iso_entry_bytes_path(archive_path, &target_norm, cap)?,
        ArchiveFormat::Rzx => {
            return rzx::read_rzx_entry_text_limited(archive_path, &target_norm, password, cap);
        }
        ArchiveFormat::Tar => {
            let (reader, _) = ArchiveReader::open(archive_path)?;
            read_tar_entry_limited(reader, &target_norm, cap)?
        }
        ArchiveFormat::TarGz => {
            let (reader, _) = ArchiveReader::open(archive_path)?;
            read_tar_entry_limited(GzDecoder::new(reader), &target_norm, cap)?
        }
        ArchiveFormat::TarBz2 => {
            let (reader, _) = ArchiveReader::open(archive_path)?;
            read_tar_entry_limited(bzip2_rs::DecoderReader::new(reader), &target_norm, cap)?
        }
        ArchiveFormat::TarZst => {
            let (reader, _) = ArchiveReader::open(archive_path)?;
            read_tar_entry_limited(ZstdStreamDecoder::new(reader), &target_norm, cap)?
        }
        ArchiveFormat::TarXz => {
            let (tx, rx) = mpsc::sync_channel::<Vec<u8>>(4);
            let path_owned = archive_path.to_path_buf();
            let handle = std::thread::spawn(move || -> Result<()> {
                let (raw_reader, size) = ArchiveReader::open(&path_owned)?;
                let mut br = BufReader::with_capacity(adaptive_buf_size(size), raw_reader);
                let mut cw = ChannelWriter(tx);
                let _ = lzma_rs::xz_decompress(&mut br, &mut cw);
                Ok(())
            });
            let cr = ChannelReader {
                rx,
                cur: Vec::new(),
                pos: 0,
            };
            let res = read_tar_entry_limited(cr, &target_norm, cap);
            let _ = handle.join();
            res?
        }
        ArchiveFormat::Gz => {
            let (reader, _) = ArchiveReader::open(archive_path)?;
            read_bytes_limited(GzDecoder::new(reader), cap)?
        }
        ArchiveFormat::Bz2 => {
            let (reader, _) = ArchiveReader::open(archive_path)?;
            read_bytes_limited(bzip2_rs::DecoderReader::new(reader), cap)?
        }
        ArchiveFormat::Zst => {
            let (reader, _) = ArchiveReader::open(archive_path)?;
            read_bytes_limited(ZstdStreamDecoder::new(reader), cap)?
        }
        ArchiveFormat::Xz => {
            struct BoundedCollector {
                buf: Vec<u8>,
                limit: usize,
            }
            impl Write for BoundedCollector {
                fn write(&mut self, data: &[u8]) -> io::Result<usize> {
                    let rem = self.limit.saturating_sub(self.buf.len());
                    if rem == 0 {
                        return Err(io::Error::new(io::ErrorKind::Interrupted, "RPR_LIMIT_HIT"));
                    }
                    let take = data.len().min(rem);
                    self.buf.extend_from_slice(&data[..take]);
                    if self.buf.len() >= self.limit {
                        return Err(io::Error::new(io::ErrorKind::Interrupted, "RPR_LIMIT_HIT"));
                    }
                    Ok(data.len())
                }
                fn flush(&mut self) -> io::Result<()> {
                    Ok(())
                }
            }
            let (raw_reader, size) = ArchiveReader::open(archive_path)?;
            let mut br = BufReader::with_capacity(adaptive_buf_size(size), raw_reader);
            let mut collector = BoundedCollector {
                buf: Vec::new(),
                limit: cap.saturating_add(1),
            };
            if let Err(e) = lzma_rs::xz_decompress(&mut br, &mut collector) {
                if !e.to_string().contains("RPR_LIMIT_HIT") {
                    return Err(anyhow!("Gagal membaca XZ: {}", e));
                }
            }
            let truncated = collector.buf.len() > cap;
            if truncated {
                collector.buf.truncate(cap);
            }
            (collector.buf, truncated)
        }
    };

    Ok((decode_utf8_lossy_clean(bytes, truncated), truncated))
}

fn read_bytes_limited<R: Read>(reader: R, max_bytes: usize) -> Result<(Vec<u8>, bool)> {
    let mut buf = Vec::with_capacity(max_bytes.min(64 * 1024));
    reader
        .take((max_bytes as u64).saturating_add(1))
        .read_to_end(&mut buf)?;
    let truncated = buf.len() > max_bytes;
    if truncated {
        buf.truncate(max_bytes);
    }
    Ok((buf, truncated))
}

fn read_tar_entry_limited<R: Read>(
    reader: R,
    target_norm: &str,
    max_bytes: usize,
) -> Result<(Vec<u8>, bool)> {
    let mut archive = tar::Archive::new(reader);
    for entry_res in archive.entries()? {
        let entry = entry_res?;
        let norm = normalize_entry_path(&entry.path()?.to_string_lossy());
        if norm == target_norm {
            return read_bytes_limited(entry, max_bytes);
        }
    }
    Err(anyhow!("Entri tidak ditemukan di TAR: {}", target_norm))
}

#[cfg(feature = "rar")]
fn read_rar_entry_limited(
    archive_path: &Path,
    target_norm: &str,
    password: Option<&str>,
    max_bytes: usize,
) -> Result<(Vec<u8>, bool)> {
    use std::ffi::CString;

    struct RarHandle(*const unrar_sys::Handle);
    impl Drop for RarHandle {
        fn drop(&mut self) {
            if !self.0.is_null() {
                unsafe {
                    unrar_sys::RARCloseArchive(self.0);
                }
            }
        }
    }

    struct CaptureState {
        buf: Vec<u8>,
        limit: usize,
        truncated: bool,
    }

    extern "C" fn capture_cb(
        msg: unrar_sys::UINT,
        user_data: unrar_sys::LPARAM,
        p1: unrar_sys::LPARAM,
        p2: unrar_sys::LPARAM,
    ) -> std::os::raw::c_int {
        if user_data == 0 {
            return 0;
        }
        match msg {
            unrar_sys::UCM_CHANGEVOLUMEW => {
                if p2 == unrar_sys::RAR_VOL_ASK {
                    -1
                } else {
                    0
                }
            }
            unrar_sys::UCM_PROCESSDATA => {
                let state = unsafe { &mut *(user_data as *mut CaptureState) };
                let slice = unsafe { std::slice::from_raw_parts(p1 as *const u8, p2 as usize) };
                let rem = state.limit.saturating_sub(state.buf.len());
                let take = slice.len().min(rem);
                state.buf.extend_from_slice(&slice[..take]);
                if slice.len() > rem || state.buf.len() >= state.limit {
                    state.truncated = true;
                    -1
                } else {
                    0
                }
            }
            _ => 0,
        }
    }

    #[cfg(not(any(target_os = "linux", target_os = "netbsd")))]
    let arc_w = widestring::WideCString::from_os_str(archive_path)
        .map_err(|e| anyhow!("Path RAR tidak valid: {}", e))?;
    #[cfg(any(target_os = "linux", target_os = "netbsd"))]
    let arc_c = CString::new(archive_path.as_os_str().as_encoded_bytes())
        .map_err(|e| anyhow!("Path RAR tidak valid: {}", e))?;

    #[cfg(not(any(target_os = "linux", target_os = "netbsd")))]
    let mut data = unrar_sys::OpenArchiveDataEx::new(arc_w.as_ptr().cast(), unrar_sys::RAR_OM_EXTRACT);
    #[cfg(any(target_os = "linux", target_os = "netbsd"))]
    let mut data = unrar_sys::OpenArchiveDataEx::new(arc_c.as_ptr(), unrar_sys::RAR_OM_EXTRACT);

    let raw_handle = unsafe { unrar_sys::RAROpenArchiveEx(&mut data as *mut _) };
    if raw_handle.is_null() {
        anyhow::bail!("Gagal membuka RAR: {}", data.open_result);
    }
    let handle = RarHandle(raw_handle);

    if let Some(pw) = password.filter(|p| !p.is_empty()) {
        if let Ok(cpw) = CString::new(pw) {
            unsafe {
                unrar_sys::RARSetPassword(handle.0, cpw.as_ptr());
            }
        }
    }

    loop {
        let mut hdr = unrar_sys::HeaderDataEx::default();
        let rc = unsafe { unrar_sys::RARReadHeaderEx(handle.0, &mut hdr as *mut _) };
        if rc == unrar_sys::ERAR_END_ARCHIVE {
            break;
        }
        if rc != unrar_sys::ERAR_SUCCESS {
            anyhow::bail!("Gagal membaca header RAR: {}", rc);
        }

        let name_w = unsafe {
            widestring::WideCString::from_ptr_truncate(hdr.filename_w.as_ptr().cast(), 1024)
        };
        let norm = normalize_entry_path(&name_w.to_string_lossy());
        if norm == target_norm {
            let mut state = CaptureState {
                buf: Vec::with_capacity(max_bytes.min(64 * 1024)),
                limit: max_bytes.saturating_add(1),
                truncated: false,
            };
            unsafe {
                unrar_sys::RARSetCallback(
                    handle.0,
                    Some(capture_cb),
                    &mut state as *mut _ as unrar_sys::LPARAM,
                );
            }
            let proc_rc = unsafe {
                unrar_sys::RARProcessFileW(
                    handle.0,
                    unrar_sys::RAR_TEST,
                    std::ptr::null(),
                    std::ptr::null(),
                )
            };
            if proc_rc != unrar_sys::ERAR_SUCCESS && !state.truncated {
                anyhow::bail!("Gagal membaca entri RAR: {}", proc_rc);
            }
            let truncated = state.truncated || state.buf.len() > max_bytes;
            if state.buf.len() > max_bytes {
                state.buf.truncate(max_bytes);
            }
            return Ok((state.buf, truncated));
        }
        let skip_rc = unsafe {
            unrar_sys::RARProcessFileW(
                handle.0,
                unrar_sys::RAR_SKIP,
                std::ptr::null(),
                std::ptr::null(),
            )
        };
        if skip_rc != unrar_sys::ERAR_SUCCESS {
            anyhow::bail!("Gagal skip entri RAR: {}", skip_rc);
        }
    }

    Err(anyhow!("Entri tidak ditemukan di RAR: {}", target_norm))
}

pub(crate) fn decode_utf8_lossy_clean(mut bytes: Vec<u8>, truncated: bool) -> String {
    if truncated && !bytes.is_empty() {
        // Avoid splitting a multi-byte UTF-8 character right at the byte cap
        let tail_start = bytes.len().saturating_sub(4);
        if let Err(err) = std::str::from_utf8(&bytes[tail_start..]) {
            if err.error_len().is_none() {
                bytes.truncate(tail_start + err.valid_up_to());
            }
        }
    }
    String::from_utf8_lossy(&bytes).into_owned()
}

/// Fast duplicate file hasher using BLAKE3 with adaptive 256 KB - 1 MB buffer + sequential OS hint.
pub fn hash_file_fast(file_path: &Path) -> Result<(String, u64)> {
    let mut file = open_sequential(file_path)
        .with_context(|| format!("Gagal membuka file untuk hashing: {}", file_path.display()))?;
    let size = file.metadata()?.len();
    let buf_sz = adaptive_buf_size(size).min(1024 * 1024);
    let mut buf = vec![0u8; buf_sz];
    let mut hasher = blake3::Hasher::new();
    let mut total = 0u64;
    loop {
        let n = file.read(&mut buf)?;
        if n == 0 {
            break;
        }
        hasher.update(&buf[..n]);
        total += n as u64;
    }
    Ok((hasher.finalize().to_hex().to_string(), total))
}

/// Unified in-place atomic archive editing for both `.zip` and `.rzx` archives.
pub fn modify_archive(
    archive_path: &Path,
    add_paths: &[PathBuf],
    delete_entries: &[String],
    rename_map: &HashMap<String, String>,
    password: Option<&str>,
) -> Result<usize> {
    if !archive_path.exists() {
        anyhow::bail!("Arsip tidak ditemukan: {}", archive_path.display());
    }
    match ArchiveFormat::detect(archive_path) {
        Some(ArchiveFormat::Rzx) => {
            let rename_pairs: Vec<(String, String)> = rename_map
                .iter()
                .map(|(k, v)| (k.clone(), v.clone()))
                .collect();
            let (modified_count, _file_count) = rzx::modify_rzx_with_count(
                archive_path,
                add_paths,
                delete_entries,
                &rename_pairs,
                password,
                None,
            )?;
            Ok(modified_count)
        }
        Some(ArchiveFormat::Zip) => {
            modify_zip_inner(archive_path, add_paths, delete_entries, rename_map, password)
        }
        _ => anyhow::bail!("Edit arsip hanya didukung untuk format ZIP dan RZX"),
    }
}

/// In-place atomic archive editing (supports `.zip` and `.rzx`; kept as `modify_zip` for
/// backwards compatibility with Desktop & existing callers).
pub fn modify_zip(
    archive_path: &Path,
    add_paths: &[PathBuf],
    delete_entries: &[String],
    rename_map: &HashMap<String, String>,
    password: Option<&str>,
) -> Result<usize> {
    modify_archive(archive_path, add_paths, delete_entries, rename_map, password)
}

/// In-place atomic ZIP editing: copies untouched entries raw (zero recompression)
/// and applies adds, deletes, and renames atomically via `.rprtmp`.
fn modify_zip_inner(
    archive_path: &Path,
    add_paths: &[PathBuf],
    delete_entries: &[String],
    rename_map: &HashMap<String, String>,
    password: Option<&str>,
) -> Result<usize> {
    if !archive_path.exists() {
        anyhow::bail!("Arsip ZIP tidak ditemukan: {}", archive_path.display());
    }
    if ArchiveFormat::detect(archive_path) != Some(ArchiveFormat::Zip) {
        anyhow::bail!("Edit arsip hanya didukung untuk format ZIP");
    }

    let mut delete_matchers: Vec<(String, bool, String)> = Vec::new();
    for d in delete_entries {
        let dir_only = d.ends_with('/') || d.ends_with('\\');
        let norm = normalize_entry_path(d).trim_end_matches('/').to_string();
        if !norm.is_empty() {
            let prefix = format!("{}/", norm);
            delete_matchers.push((norm, dir_only, prefix));
        }
    }

    let mut renames: HashMap<String, String> = HashMap::new();
    let mut prefix_renames: Vec<(String, String)> = Vec::new();
    for (k, v) in rename_map {
        let kn = normalize_entry_path(k).trim_end_matches('/').to_string();
        let vn = normalize_entry_path(v).trim_end_matches('/').to_string();
        if !kn.is_empty() && !vn.is_empty() && kn != vn {
            prefix_renames.push((format!("{}/", kn), vn.clone()));
            renames.insert(kn, vn);
        }
    }
    prefix_renames.sort_by(|a, b| b.0.len().cmp(&a.0.len()));

    let add_items = collect_inputs(add_paths)?;
    let add_names: HashSet<String> = add_items
        .iter()
        .filter(|(_, _, is_dir)| !*is_dir)
        .map(|(_, name, _)| normalize_entry_path(name))
        .collect();

    let tmp_path = temp_path_for(archive_path);
    let buf_sz = adaptive_buf_for_path(archive_path);
    let mut modified_count = 0usize;

    let edit_res: Result<()> = (|| {
        {
            let src_file = open_sequential(archive_path)?;
            let mut src = ZipArchive::new(BufReader::with_capacity(buf_sz, src_file))?;

            let dst_file = File::create(&tmp_path)?;
            advise_sequential(&dst_file);
            let mut dst = ZipWriter::new(BufWriter::with_capacity(buf_sz, dst_file));

            for i in 0..src.len() {
                let (orig_name, norm_raw, is_dir, is_encrypted, size, compressed_size) = {
                    let raw = src.by_index_raw(i)?;
                    let orig = raw.name().to_string();
                    let norm = normalize_entry_path(&orig);
                    let is_dir = raw.is_dir() || orig.ends_with('/');
                    (
                        orig,
                        norm,
                        is_dir,
                        raw.encrypted(),
                        raw.size(),
                        raw.compressed_size(),
                    )
                };
                let norm_trimmed = norm_raw.trim_end_matches('/').to_string();

                let is_deleted = delete_matchers.iter().any(|(d_norm, dir_only, d_pref)| {
                    (!*dir_only && norm_trimmed == *d_norm)
                        || (*dir_only && is_dir && norm_trimmed == *d_norm)
                        || norm_raw.starts_with(d_pref)
                });
                if is_deleted {
                    modified_count += 1;
                    continue;
                }

                let mut target_name = orig_name.clone();
                let mut was_renamed = false;
                if let Some(new_name) = renames.get(&norm_trimmed) {
                    target_name = if is_dir {
                        format!("{}/", new_name)
                    } else {
                        new_name.clone()
                    };
                    was_renamed = true;
                } else {
                    for (old_pref, new_dir) in &prefix_renames {
                        if let Some(rest) = norm_raw.strip_prefix(old_pref.as_str()) {
                            target_name = format!("{}/{}", new_dir, rest);
                            was_renamed = true;
                            break;
                        }
                    }
                }

                let target_norm = normalize_entry_path(&target_name);
                if !is_dir && add_names.contains(&target_norm) {
                    // Replaced by an entry from add_paths
                    continue;
                }

                if was_renamed {
                    modified_count += 1;
                }

                if is_dir {
                    let dir_entry = if target_name.ends_with('/') {
                        target_name
                    } else {
                        format!("{}/", target_name)
                    };
                    dst.add_directory(
                        dir_entry,
                        SimpleFileOptions::default().compression_method(CompressionMethod::Stored),
                    )?;
                } else if !is_encrypted {
                    let raw_file = src.by_index_raw(i)?;
                    if was_renamed {
                        dst.raw_copy_file_rename(raw_file, target_name)?;
                    } else {
                        dst.raw_copy_file(raw_file)?;
                    }
                } else {
                    let pw = password
                        .filter(|p| !p.is_empty())
                        .ok_or_else(|| anyhow!("Password diperlukan untuk menyalin entri terenkripsi"))?;
                    let mut dec_entry = src
                        .by_index_decrypt(i, pw.as_bytes())
                        .map_err(|e| anyhow!("Password salah saat menyalin entri terenkripsi: {}", e))?;
                    let needs_zip64 = size >= ZIP64_FILE_THRESHOLD || compressed_size >= ZIP64_FILE_THRESHOLD;
                    let opts = SimpleFileOptions::default()
                        .compression_method(CompressionMethod::Deflated)
                        .compression_level(Some(6))
                        .large_file(needs_zip64)
                        .with_aes_encryption(AesMode::Aes256, pw);
                    dst.start_file(&target_name, opts)?;
                    copy_buffered_cancellable(&mut dec_entry, &mut dst, adaptive_buf_size(size), None)?;
                }
            }

            // Append new files/directories
            let mut cumulative_bytes = 0u64;
            for (src_path, archive_name, is_dir) in &add_items {
                if *is_dir {
                    let dir_name = if archive_name.ends_with('/') {
                        archive_name.clone()
                    } else {
                        format!("{}/", archive_name)
                    };
                    dst.add_directory(
                        dir_name,
                        SimpleFileOptions::default().compression_method(CompressionMethod::Stored),
                    )?;
                    modified_count += 1;
                    continue;
                }

                let file_size = fs::metadata(src_path).map(|m| m.len()).unwrap_or(0);
                cumulative_bytes = cumulative_bytes.saturating_add(file_size);
                let needs_zip64 =
                    file_size >= ZIP64_FILE_THRESHOLD || cumulative_bytes >= ZIP64_TOTAL_THRESHOLD;
                let method = if is_already_compressed(src_path) {
                    CompressionMethod::Stored
                } else {
                    CompressionMethod::Deflated
                };
                let level = if method == CompressionMethod::Stored {
                    None
                } else {
                    Some(6)
                };
                let mut opts = SimpleFileOptions::default()
                    .compression_method(method)
                    .compression_level(level)
                    .large_file(needs_zip64);
                if let Some(pw) = password.filter(|p| !p.is_empty()) {
                    opts = opts.with_aes_encryption(AesMode::Aes256, pw);
                }
                dst.start_file(archive_name, opts)?;
                let f = open_sequential(src_path)?;
                let f_buf = adaptive_buf_size(file_size);
                let mut r = BufReader::with_capacity(f_buf, f);
                copy_buffered_cancellable(&mut r, &mut dst, f_buf, None)?;
                modified_count += 1;
            }

            let mut w = dst.finish()?;
            w.flush()?;
            w.get_ref().sync_all()?;
        }

        if archive_path.exists() {
            let _ = fs::remove_file(archive_path);
        }
        fs::rename(&tmp_path, archive_path)?;
        Ok(())
    })();

    if let Err(e) = edit_res {
        let _ = fs::remove_file(&tmp_path);
        return Err(e);
    }

    Ok(modified_count)
}

/// Test archive integrity without writing files to disk (verifies CRC32/BLAKE2/XXH64 & password).
pub fn test_archive(archive_path: &Path, password: Option<&str>) -> Result<usize> {
    let format = ArchiveFormat::detect(archive_path)
        .ok_or_else(|| anyhow!("Format arsip tidak didukung"))?;

    match format {
        ArchiveFormat::Zip => {
            let (reader, _) = ArchiveReader::open(archive_path)?;
            let mut archive = ZipArchive::new(reader)?;
            let mut checked = 0usize;
            for i in 0..archive.len() {
                let mut entry = match password {
                    Some(pw) if !pw.is_empty() => archive
                        .by_index_decrypt(i, pw.as_bytes())
                        .map_err(|e| anyhow!("Password salah atau arsip rusak: {}", e))?,
                    _ => archive.by_index(i)?,
                };
                if !entry.is_dir() {
                    let buf_sz = adaptive_buf_size(entry.size());
                    copy_buffered_cancellable(&mut entry, &mut io::sink(), buf_sz, None)?;
                    checked += 1;
                }
            }
            Ok(checked)
        }
        ArchiveFormat::SevenZ => {
            let pw = match password {
                Some(p) if !p.is_empty() => sevenz_rust2::Password::from(p),
                _ => sevenz_rust2::Password::empty(),
            };
            let (raw_reader, _) = ArchiveReader::open(archive_path)?;
            let mut reader = sevenz_rust2::SevenZReader::new(raw_reader, pw)
                .map_err(|e| anyhow!("Gagal membuka 7z: {}", e))?;
            let mut checked = 0usize;
            reader
                .for_each_entries(|entry, data| {
                    if !entry.is_directory() {
                        let buf_sz = adaptive_buf_size(entry.size());
                        copy_buffered_cancellable(data, &mut io::sink(), buf_sz, None)
                            .map_err(|e| sevenz_rust2::Error::Other(e.to_string().into()))?;
                        checked += 1;
                    }
                    Ok(true)
                })
                .map_err(|e| anyhow!("Arsip 7z rusak: {}", e))?;
            Ok(checked)
        }
        #[cfg(feature = "rar")]
        ArchiveFormat::Rar => {
            let archive = match password {
                Some(p) if !p.is_empty() => unrar::Archive::with_password(archive_path, p),
                _ => unrar::Archive::new(archive_path),
            };
            let mut open = archive
                .open_for_processing()
                .map_err(|e| anyhow!("Gagal membuka RAR: {:?}", e))?;
            let mut checked = 0usize;
            while let Some(header) = open
                .read_header()
                .map_err(|e| anyhow!("Header RAR rusak: {:?}", e))?
            {
                if header.entry().is_directory() {
                    open = header
                        .skip()
                        .map_err(|e| anyhow!("RAR error: {:?}", e))?;
                } else {
                    open = header
                        .test()
                        .map_err(|e| anyhow!("File RAR rusak atau password salah: {:?}", e))?;
                    checked += 1;
                }
            }
            Ok(checked)
        }
        #[cfg(not(feature = "rar"))]
        ArchiveFormat::Rar => Err(anyhow!("Fitur RAR tidak aktif pada build ini")),
        ArchiveFormat::Iso => iso::test_iso_path(archive_path),
        ArchiveFormat::Rzx => rzx::test_rzx(archive_path, password),
        ArchiveFormat::Zst => {
            let (reader, size) = ArchiveReader::open(archive_path)?;
            let mut dec = ZstdStreamDecoder::new(reader);
            copy_buffered_cancellable(&mut dec, &mut io::sink(), adaptive_buf_size(size), None)?;
            Ok(1)
        }
        ArchiveFormat::Gz => {
            let (reader, size) = ArchiveReader::open(archive_path)?;
            let mut dec = GzDecoder::new(reader);
            copy_buffered_cancellable(&mut dec, &mut io::sink(), adaptive_buf_size(size), None)?;
            Ok(1)
        }
        ArchiveFormat::Bz2 => {
            let (reader, size) = ArchiveReader::open(archive_path)?;
            let mut dec = bzip2_rs::DecoderReader::new(reader);
            copy_buffered_cancellable(&mut dec, &mut io::sink(), adaptive_buf_size(size), None)?;
            Ok(1)
        }
        _ => {
            let (_, entries) = list_archive(archive_path, password)?;
            Ok(entries.iter().filter(|e| !e.is_dir).count())
        }
    }
}

/// Fast <5 ms structural/header verification for archives >= 50 MB.
fn verify_archive_structure(archive_path: &Path, password: Option<&str>) -> Result<()> {
    let format = ArchiveFormat::detect(archive_path)
        .ok_or_else(|| anyhow!("Format arsip tidak didukung"))?;

    match format {
        ArchiveFormat::Zip | ArchiveFormat::SevenZ | ArchiveFormat::Rar | ArchiveFormat::Iso => {
            let _ = list_archive(archive_path, password)?;
            Ok(())
        }
        ArchiveFormat::Rzx => rzx::verify_rzx_structure(archive_path, password),
        ArchiveFormat::Tar => {
            let (reader, _) = ArchiveReader::open(archive_path)?;
            let mut tar = tar::Archive::new(reader);
            let _ = tar.entries()?.next().transpose()?;
            Ok(())
        }
        ArchiveFormat::TarGz => {
            let (reader, _) = ArchiveReader::open(archive_path)?;
            let mut tar = tar::Archive::new(GzDecoder::new(reader));
            let _ = tar.entries()?.next().transpose()?;
            Ok(())
        }
        ArchiveFormat::TarZst => {
            let (reader, _) = ArchiveReader::open(archive_path)?;
            let mut tar = tar::Archive::new(ZstdStreamDecoder::new(reader));
            let _ = tar.entries()?.next().transpose()?;
            Ok(())
        }
        ArchiveFormat::Zst => {
            let (mut reader, _) = ArchiveReader::open(archive_path)?;
            let mut magic = [0u8; 4];
            reader.read_exact(&mut magic)?;
            if magic != [0x28, 0xB5, 0x2F, 0xFD] {
                anyhow::bail!("Header Zstd tidak valid");
            }
            Ok(())
        }
        _ => {
            let _ = list_archive(archive_path, password)?;
            Ok(())
        }
    }
}

/// Repair a damaged archive (`.rzx` via embedded `RZXR` trailer, other formats via `.rprrec`).
pub fn repair_archive(archive_path: &Path) -> Result<recovery::RepairStats> {
    if ArchiveFormat::detect(archive_path) == Some(ArchiveFormat::Rzx) {
        return rzx::repair_rzx(archive_path);
    }
    recovery::repair_with_recovery(archive_path)
}

/// Inputs picked from different folders can share a name. Give the later ones a ` (2)` suffix,
/// or they would overwrite each other when the archive is extracted.
fn unique_input_name(input: &Path, used: &mut HashMap<String, PathBuf>) -> String {
    let name = input
        .file_name()
        .and_then(|s| s.to_str())
        .unwrap_or("item")
        .to_string();
    let parent = input.parent().unwrap_or_else(|| Path::new("")).to_path_buf();

    // Names that differ only by case clash on Windows, but are fine when one folder holds both.
    match used.get(&name.to_lowercase()) {
        Some(other) if *other != parent => {}
        _ => {
            used.insert(name.to_lowercase(), parent);
            return name;
        }
    }

    let (stem, ext) = match name.rfind('.') {
        Some(dot) if dot > 0 && !input.is_dir() => name.split_at(dot),
        _ => (name.as_str(), ""),
    };
    let mut n = 2;
    loop {
        let candidate = format!("{} ({}){}", stem, n, ext);
        let key = candidate.to_lowercase();
        if !used.contains_key(&key) {
            // No real folder owns this name, so a later input with the same name is renamed too.
            used.insert(key, PathBuf::from("\0"));
            return candidate;
        }
        n += 1;
    }
}

/// Collect all files to compress with their archive-relative paths.
pub(crate) fn collect_inputs(inputs: &[PathBuf]) -> Result<Vec<(PathBuf, String, bool)>> {
    let mut items = Vec::new();
    let mut used_names: HashMap<String, PathBuf> = HashMap::new();
    for input in inputs {
        if !input.exists() {
            anyhow::bail!("File tidak ditemukan: {}", input.display());
        }
        let base_name = unique_input_name(input, &mut used_names);

        if input.is_file() {
            items.push((input.clone(), base_name, false));
        } else if input.is_dir() {
            for entry in WalkDir::new(input) {
                let entry = entry?;
                let rel = entry.path().strip_prefix(input)?;
                let archive_path = if rel.as_os_str().is_empty() {
                    base_name.clone()
                } else {
                    format!(
                        "{}/{}",
                        base_name,
                        rel.to_string_lossy().replace('\\', "/")
                    )
                };
                items.push((
                    entry.path().to_path_buf(),
                    archive_path,
                    entry.file_type().is_dir(),
                ));
            }
        }
    }
    Ok(items)
}

pub fn compress_files(
    input_paths: &[PathBuf],
    output_path: &Path,
    format: &str,
    mode: CompressionMode,
    password: Option<&str>,
    progress: Option<ProgressFn<'_>>,
) -> Result<(usize, u64)> {
    let outcome = compress_pro(
        input_paths,
        output_path,
        format,
        mode,
        password,
        0,
        0,
        false,
        progress,
    )?;
    Ok((outcome.file_count, outcome.output_size))
}

/// Full-featured atomic compression supporting single-pass split volumes (`SplittingWriter`),
/// Zstandard (`.zst`, `.tar.zst`), Striped Reed-Solomon recovery (`.rprrec`), and Smart Auto-Verify.
#[allow(clippy::too_many_arguments)]
pub fn compress_pro(
    input_paths: &[PathBuf],
    output_path: &Path,
    format: &str,
    mode: CompressionMode,
    password: Option<&str>,
    split_size_bytes: u64,
    recovery_percent: i32,
    auto_verify: bool,
    progress: Option<ProgressFn<'_>>,
) -> Result<CompressProOutcome> {
    if let Some(parent) = output_path.parent().filter(|p| !p.as_os_str().is_empty()) {
        fs::create_dir_all(parent)?;
    }

    let fmt_lower = format.trim().trim_start_matches('.').to_lowercase();
    if fmt_lower == "rzx" {
        let split_opt = (split_size_bytes > 0).then_some(split_size_bytes);
        let (final_paths, count, output_size, dedup_saved_bytes) = rzx::create_rzx_with_split(
            input_paths,
            output_path,
            mode,
            password,
            recovery_percent,
            split_opt,
            progress,
            None,
        )?;
        let primary_path = final_paths
            .first()
            .cloned()
            .unwrap_or_else(|| output_path.to_path_buf());
        let split_count = final_paths.len();
        let verified = if auto_verify {
            if output_size < SMART_VERIFY_THRESHOLD {
                let _ = test_archive(&primary_path, password)?;
            } else {
                verify_archive_structure(&primary_path, password)?;
            }
            true
        } else {
            false
        };
        return Ok(CompressProOutcome {
            output_path: primary_path,
            file_count: count,
            output_size,
            split_count,
            recovery_path: None,
            recovery_embedded: Some(recovery_percent != 0),
            dedup_saved_bytes: Some(dedup_saved_bytes),
            verified,
        });
    }

    let items = collect_inputs(input_paths)?;
    let total_files = items.iter().filter(|(_, _, is_dir)| !*is_dir).count() as u64;
    let total_input_bytes: u64 = items
        .iter()
        .filter(|(_, _, is_dir)| !*is_dir)
        .map(|(p, _, _)| fs::metadata(p).map(|m| m.len()).unwrap_or(0))
        .sum();
    let buf_sz = adaptive_buf_size(total_input_bytes);
    let split_opt = (split_size_bytes > 0).then_some(split_size_bytes);

    let mut out_writer = ArchiveOutputWriter::new(output_path, split_opt, buf_sz)?;

    let count = match fmt_lower.as_str() {
        "zip" => compress_zip(
            &items,
            &mut out_writer,
            mode,
            password,
            total_files,
            progress,
        )?,
        "7z" => compress_7z(
            &items,
            &mut out_writer,
            mode,
            password,
            total_files,
            progress,
        )?,
        "tar" => compress_tar(&items, &mut out_writer, total_files, progress)?,
        "tar.gz" | "tgz" => {
            compress_targz(&items, &mut out_writer, mode, total_files, progress)?
        }
        "tar.zst" | "tzst" => {
            compress_tarzst(&items, &mut out_writer, mode, total_files, progress)?
        }
        "zst" => compress_zst(&items, &mut out_writer, mode, buf_sz, progress)?,
        _ => anyhow::bail!("Format kompresi tidak didukung: {}", format),
    };

    let (final_paths, output_size) = out_writer.commit()?;
    let primary_path = final_paths
        .first()
        .cloned()
        .unwrap_or_else(|| output_path.to_path_buf());
    let split_count = final_paths.len();

    let recovery_path = if recovery_percent != 0 {
        recovery::generate_recovery_record(&primary_path, recovery_percent)?
    } else {
        None
    };

    let verified = if auto_verify {
        if output_size < SMART_VERIFY_THRESHOLD {
            let _ = test_archive(&primary_path, password)?;
        } else {
            verify_archive_structure(&primary_path, password)?;
        }
        true
    } else {
        false
    };

    Ok(CompressProOutcome {
        output_path: primary_path,
        file_count: count,
        output_size,
        split_count,
        recovery_path,
        recovery_embedded: None,
        dedup_saved_bytes: None,
        verified,
    })
}

fn compress_zip<W: Write + Seek>(
    items: &[(PathBuf, String, bool)],
    target: W,
    mode: CompressionMode,
    password: Option<&str>,
    total_files: u64,
    mut progress: Option<ProgressFn<'_>>,
) -> Result<usize> {
    let mut zip = ZipWriter::new(target);
    let mut done = 0u64;
    let mut cumulative_bytes = 0u64;

    for (src_path, archive_name, is_dir) in items {
        if *is_dir {
            let dir_name = if archive_name.ends_with('/') {
                archive_name.clone()
            } else {
                format!("{}/", archive_name)
            };
            let opts = SimpleFileOptions::default().compression_method(CompressionMethod::Stored);
            zip.add_directory(dir_name, opts)?;
            continue;
        }

        let file_size = fs::metadata(src_path).map(|m| m.len()).unwrap_or(0);
        cumulative_bytes = cumulative_bytes.saturating_add(file_size);
        let needs_zip64 =
            file_size >= ZIP64_FILE_THRESHOLD || cumulative_bytes >= ZIP64_TOTAL_THRESHOLD;

        let (method, level) = match mode {
            CompressionMode::Store => (CompressionMethod::Stored, None),
            CompressionMode::FastSmart => {
                if is_already_compressed(src_path) {
                    (CompressionMethod::Stored, None)
                } else {
                    (CompressionMethod::Deflated, Some(6))
                }
            }
            CompressionMode::Balanced => (CompressionMethod::Deflated, Some(6)),
            CompressionMode::Max => (CompressionMethod::Deflated, Some(9)),
        };

        let mut opts = SimpleFileOptions::default()
            .compression_method(method)
            .compression_level(level)
            .large_file(needs_zip64);

        if let Some(pw) = password {
            if !pw.is_empty() {
                opts = opts.with_aes_encryption(AesMode::Aes256, pw);
            }
        }

        zip.start_file(archive_name, opts)?;
        let f_buf = adaptive_buf_size(file_size);
        let mut src = BufReader::with_capacity(f_buf, open_sequential(src_path)?);
        let cur_done = done;
        let tot = total_files.max(1);
        let mut cancel_fn = || {
            if let Some(cb) = progress.as_mut() {
                !cb(cur_done, tot, archive_name)
            } else {
                false
            }
        };
        copy_buffered_cancellable(&mut src, &mut zip, f_buf, Some(&mut cancel_fn))?;

        done += 1;
        check_progress(&mut progress, done, tot, archive_name)?;
    }

    let mut w = zip.finish()?;
    w.flush()?;
    Ok(done as usize)
}

fn compress_7z<W: Write + Seek>(
    items: &[(PathBuf, String, bool)],
    target: W,
    mode: CompressionMode,
    password: Option<&str>,
    total_files: u64,
    mut progress: Option<ProgressFn<'_>>,
) -> Result<usize> {
    let mut writer = sevenz_rust2::SevenZWriter::new(target)
        .map_err(|e| anyhow!("Gagal membuat arsip 7z: {}", e))?;

    let lzma_level: u32 = match mode {
        CompressionMode::Store => 0,
        CompressionMode::FastSmart => 3,
        CompressionMode::Balanced => 5,
        CompressionMode::Max => 7,
    };

    let mut methods: Vec<sevenz_rust2::SevenZMethodConfiguration> = Vec::new();
    if let Some(pw) = password {
        if !pw.is_empty() {
            methods.push(
                sevenz_rust2::AesEncoderOptions::new(sevenz_rust2::Password::from(pw)).into(),
            );
        }
    }
    if lzma_level == 0 {
        methods.push(sevenz_rust2::SevenZMethod::COPY.into());
    } else {
        methods.push(sevenz_rust2::lzma::LZMA2Options::with_preset(lzma_level).into());
    }
    writer.set_content_methods(methods);

    let mut done = 0u64;
    for (src_path, archive_name, is_dir) in items {
        if *is_dir {
            let entry = sevenz_rust2::SevenZArchiveEntry::new_folder(archive_name);
            writer
                .push_archive_entry::<File>(entry, None)
                .map_err(|e| anyhow!("Gagal menambah folder ke 7z: {}", e))?;
        } else {
            let entry = sevenz_rust2::SevenZArchiveEntry::from_path(src_path, archive_name.clone());
            let file = open_sequential(src_path)?;
            writer
                .push_archive_entry(entry, Some(file))
                .map_err(|e| anyhow!("Gagal menambah file ke 7z: {}", e))?;
            done += 1;
            check_progress(&mut progress, done, total_files.max(1), archive_name)?;
        }
    }

    let mut w = writer
        .finish()
        .map_err(|e| anyhow!("Gagal menyelesaikan arsip 7z: {}", e))?;
    w.flush()?;
    Ok(done as usize)
}

fn append_tar_items<W: Write>(
    tar: &mut tar::Builder<W>,
    items: &[(PathBuf, String, bool)],
    total_files: u64,
    mut progress: Option<ProgressFn<'_>>,
) -> Result<usize> {
    let mut done = 0u64;
    for (src_path, archive_name, is_dir) in items {
        if *is_dir {
            tar.append_dir(archive_name, src_path)?;
        } else {
            tar.append_path_with_name(src_path, archive_name)?;
            done += 1;
            check_progress(&mut progress, done, total_files.max(1), archive_name)?;
        }
    }
    Ok(done as usize)
}

fn compress_tar<W: Write>(
    items: &[(PathBuf, String, bool)],
    target: W,
    total_files: u64,
    progress: Option<ProgressFn<'_>>,
) -> Result<usize> {
    let mut tar = tar::Builder::new(target);
    let count = append_tar_items(&mut tar, items, total_files, progress)?;
    let mut w = tar.into_inner()?;
    w.flush()?;
    Ok(count)
}

fn compress_targz<W: Write>(
    items: &[(PathBuf, String, bool)],
    target: W,
    mode: CompressionMode,
    total_files: u64,
    progress: Option<ProgressFn<'_>>,
) -> Result<usize> {
    let comp = match mode {
        CompressionMode::Store => Compression::none(),
        CompressionMode::FastSmart => Compression::fast(),
        CompressionMode::Balanced => Compression::default(),
        CompressionMode::Max => Compression::best(),
    };
    let enc = GzEncoder::new(target, comp);
    let mut tar = tar::Builder::new(enc);
    let count = append_tar_items(&mut tar, items, total_files, progress)?;
    let enc = tar.into_inner()?;
    let mut w = enc.finish()?;
    w.flush()?;
    Ok(count)
}

fn zstd_level_for_mode(mode: CompressionMode) -> i32 {
    match mode {
        CompressionMode::Store => 0,
        CompressionMode::FastSmart => 1,
        CompressionMode::Balanced => 3,
        CompressionMode::Max => 7,
    }
}

fn compress_tarzst<W: Write>(
    items: &[(PathBuf, String, bool)],
    target: W,
    mode: CompressionMode,
    total_files: u64,
    progress: Option<ProgressFn<'_>>,
) -> Result<usize> {
    let enc = ZstdStreamEncoder::new(target, zstd_level_for_mode(mode))?;
    let mut tar = tar::Builder::new(enc);
    let count = append_tar_items(&mut tar, items, total_files, progress)?;
    let enc = tar.into_inner()?;
    let mut w = enc.finish()?;
    w.flush()?;
    Ok(count)
}

fn compress_zst<W: Write>(
    items: &[(PathBuf, String, bool)],
    target: W,
    mode: CompressionMode,
    buf_sz: usize,
    mut progress: Option<ProgressFn<'_>>,
) -> Result<usize> {
    let files: Vec<&(PathBuf, String, bool)> =
        items.iter().filter(|(_, _, is_dir)| !*is_dir).collect();
    if files.len() != 1 || items.iter().any(|(_, _, is_dir)| *is_dir) {
        anyhow::bail!("Format .zst hanya mendukung 1 file; gunakan .tar.zst untuk banyak file/folder");
    }
    let (src_path, name, _) = files[0];
    let mut enc = ZstdStreamEncoder::new(target, zstd_level_for_mode(mode))?;
    let mut r = BufReader::with_capacity(buf_sz, open_sequential(src_path)?);
    let mut cancel_fn = || {
        if let Some(cb) = progress.as_mut() {
            !cb(0, 1, name)
        } else {
            false
        }
    };
    copy_buffered_cancellable(&mut r, &mut enc, buf_sz, Some(&mut cancel_fn))?;
    let mut w = enc.finish()?;
    w.flush()?;
    check_progress(&mut progress, 1, 1, name)?;
    Ok(1)
}

fn cancelled_compress_pro_response() -> CompressProResponse {
    CompressProResponse {
        ok: false,
        cancelled: true,
        output_path: None,
        file_count: None,
        output_size: None,
        split_count: None,
        recovery_path: None,
        recovery_embedded: None,
        dedup_saved_bytes: None,
        verified: false,
        error: Some("Dibatalkan oleh pengguna".to_string()),
    }
}

fn paths_refer_to_same_file(a: &Path, b: &Path) -> bool {
    if a == b {
        return true;
    }
    match (fs::canonicalize(a), fs::canonicalize(b)) {
        (Ok(ca), Ok(cb)) => ca == cb,
        _ => false,
    }
}

/// Convert any supported archive (`src_path`) into `dest_path` with `target_format`
/// (`"rzx"`, `"zip"`, `"7z"`, `"tar.zst"`, `"tar.gz"`, etc.), auto-verifying integrity
/// and cleaning up temporary workspaces atomically via RAII drop guard.
#[allow(clippy::too_many_arguments)]
pub fn convert_archive(
    src_path: &Path,
    dest_path: &Path,
    target_format: &str,
    mode: CompressionMode,
    src_password: Option<&str>,
    dst_password: Option<&str>,
    recovery_percent: u8,
    delete_source_after_verify: bool,
    progress: Option<&ProgressCallback<'_>>,
    cancel_flag: Option<&AtomicBool>,
) -> std::result::Result<CompressProResponse, String> {
    if cancel_flag.map_or(false, |f| f.load(Ordering::Relaxed)) {
        return Ok(cancelled_compress_pro_response());
    }
    if !src_path.exists() {
        return Err(format!("Arsip sumber tidak ditemukan: {}", src_path.display()));
    }

    let fmt_norm = target_format.trim().trim_start_matches('.').to_lowercase();
    match fmt_norm.as_str() {
        "rzx" | "zip" | "7z" | "tar" | "tar.gz" | "tgz" | "tar.zst" | "tzst" | "zst" => {}
        _ => return Err(format!("Format tujuan konversi tidak didukung: {}", target_format)),
    }

    let (work_dir, work_guard) = create_temp_work_dir(dest_path, "conv")?;

    let use_bridge = progress.is_some() || cancel_flag.is_some();
    let extract_res = if use_bridge {
        let mut extract_cb = |cur: u64, tot: u64, name: &str| -> bool {
            if cancel_flag.map_or(false, |f| f.load(Ordering::Relaxed)) {
                return false;
            }
            if let Some(cb) = progress {
                let pct = if tot > 0 {
                    (cur.saturating_mul(50) / tot).min(50)
                } else {
                    0
                };
                cb(pct, 100, name);
            }
            !cancel_flag.map_or(false, |f| f.load(Ordering::Relaxed))
        };
        extract_all_pro(
            src_path,
            &work_dir,
            src_password,
            true,
            true,
            Some(&mut extract_cb),
        )
    } else {
        extract_all_pro(src_path, &work_dir, src_password, true, true, None)
    };

    if let Err(e) = extract_res {
        let msg = e.to_string();
        if msg.contains(CANCELLED_ERR_MARKER)
            || cancel_flag.map_or(false, |f| f.load(Ordering::Relaxed))
        {
            return Ok(cancelled_compress_pro_response());
        }
        return Err(msg);
    }

    if cancel_flag.map_or(false, |f| f.load(Ordering::Relaxed)) {
        return Ok(cancelled_compress_pro_response());
    }

    let mut top_inputs: Vec<PathBuf> = fs::read_dir(&work_dir)
        .map_err(|e| format!("Gagal membaca hasil ekstraksi sementara: {}", e))?
        .filter_map(|res| res.ok().map(|e| e.path()))
        .collect();
    top_inputs.sort();

    let comp_res = if use_bridge {
        let mut comp_cb = |cur: u64, tot: u64, name: &str| -> bool {
            if cancel_flag.map_or(false, |f| f.load(Ordering::Relaxed)) {
                return false;
            }
            if let Some(cb) = progress {
                let pct = if tot > 0 {
                    (50 + cur.saturating_mul(50) / tot).min(100)
                } else {
                    50
                };
                cb(pct, 100, name);
            }
            !cancel_flag.map_or(false, |f| f.load(Ordering::Relaxed))
        };
        compress_pro(
            &top_inputs,
            dest_path,
            &fmt_norm,
            mode,
            dst_password,
            0,
            recovery_percent as i32,
            true,
            Some(&mut comp_cb),
        )
    } else {
        compress_pro(
            &top_inputs,
            dest_path,
            &fmt_norm,
            mode,
            dst_password,
            0,
            recovery_percent as i32,
            true,
            None,
        )
    };

    let outcome = match comp_res {
        Ok(o) => o,
        Err(e) => {
            let msg = e.to_string();
            if msg.contains(CANCELLED_ERR_MARKER)
                || cancel_flag.map_or(false, |f| f.load(Ordering::Relaxed))
            {
                return Ok(cancelled_compress_pro_response());
            }
            return Err(msg);
        }
    };

    if let Some(cb) = progress {
        if !cancel_flag.map_or(false, |f| f.load(Ordering::Relaxed)) {
            cb(100, 100, "verified");
        }
    }

    drop(work_guard);

    let resp = CompressProResponse {
        ok: true,
        cancelled: false,
        output_path: Some(outcome.output_path.to_string_lossy().into_owned()),
        file_count: Some(outcome.file_count),
        output_size: Some(outcome.output_size),
        split_count: Some(outcome.split_count),
        recovery_path: outcome
            .recovery_path
            .map(|p| p.to_string_lossy().into_owned()),
        recovery_embedded: outcome.recovery_embedded,
        dedup_saved_bytes: outcome.dedup_saved_bytes,
        verified: outcome.verified,
        error: None,
    };

    if delete_source_after_verify
        && resp.ok
        && !resp.cancelled
        && !paths_refer_to_same_file(src_path, dest_path)
    {
        fs::remove_file(src_path)
            .map_err(|e| format!("Konversi selesai namun gagal menghapus arsip sumber: {}", e))?;
    }

    Ok(resp)
}
