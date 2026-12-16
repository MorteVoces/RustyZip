use std::fs::{self, File};
use std::io::{self, BufReader, BufWriter, Read, Write};
use std::path::{Path, PathBuf};

use anyhow::{anyhow, Context, Result};
use flate2::read::GzDecoder;
use flate2::write::GzEncoder;
use flate2::Compression;
use walkdir::WalkDir;
use zip::write::SimpleFileOptions;
use zip::{AesMode, CompressionMethod, ZipArchive, ZipWriter};

use crate::format::{is_already_compressed, normalize_entry_path, safe_join, ArchiveFormat};
use crate::models::{ArchiveEntry, ArchiveInfo, CompressionMode};

pub const CANCELLED_ERR_MARKER: &str = "RPR_CANCELLED";

/// Returns `true` to continue, `false` if cancelled by user.
pub type ProgressFn<'a> = &'a mut dyn FnMut(u64, u64, &str) -> bool;

fn check_progress(progress: &mut Option<ProgressFn<'_>>, cur: u64, tot: u64, name: &str) -> Result<()> {
    if let Some(cb) = progress.as_mut() {
        if !cb(cur, tot, name) {
            anyhow::bail!("{}", CANCELLED_ERR_MARKER);
        }
    }
    Ok(())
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

pub fn list_archive(
    archive_path: &Path,
    password: Option<&str>,
) -> Result<(ArchiveInfo, Vec<ArchiveEntry>)> {
    let format = ArchiveFormat::detect(archive_path)
        .ok_or_else(|| anyhow!("Format arsip tidak didukung: {}", archive_path.display()))?;
    let archive_size = fs::metadata(archive_path).map(|m| m.len()).unwrap_or(0);

    let entries = match format {
        ArchiveFormat::Zip => list_zip(archive_path)?,
        ArchiveFormat::SevenZ => list_7z(archive_path, password)?,
        ArchiveFormat::Rar => list_rar(archive_path, password)?,
        ArchiveFormat::Tar => list_tar(File::open(archive_path)?)?,
        ArchiveFormat::TarGz => list_tar(GzDecoder::new(BufReader::new(File::open(archive_path)?)))?,
        ArchiveFormat::TarBz2 => {
            let dec = bzip2_rs::DecoderReader::new(BufReader::new(File::open(archive_path)?));
            list_tar(dec)?
        }
        ArchiveFormat::TarXz => {
            let mut buf = Vec::new();
            let mut reader = BufReader::new(File::open(archive_path)?);
            lzma_rs::xz_decompress(&mut reader, &mut buf)
                .map_err(|e| anyhow!("Gagal membaca TAR.XZ: {}", e))?;
            list_tar(io::Cursor::new(buf))?
        }
        ArchiveFormat::Gz | ArchiveFormat::Bz2 | ArchiveFormat::Xz => {
            let stem = archive_path
                .file_stem()
                .and_then(|s| s.to_str())
                .unwrap_or("file")
                .to_string();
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

fn list_zip(path: &Path) -> Result<Vec<ArchiveEntry>> {
    let file = File::open(path)?;
    let mut archive = ZipArchive::new(file)?;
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

fn list_7z(path: &Path, password: Option<&str>) -> Result<Vec<ArchiveEntry>> {
    let pw = match password {
        Some(p) if !p.is_empty() => sevenz_rust2::Password::from(p),
        _ => sevenz_rust2::Password::empty(),
    };
    let reader = sevenz_rust2::SevenZReader::open(path, pw)
        .map_err(|e| anyhow!("Gagal membuka 7z: {}", e))?;
    let mut entries = Vec::new();
    for f in &reader.archive().files {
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
    mut progress: Option<ProgressFn<'_>>,
) -> Result<usize> {
    fs::create_dir_all(dest_dir)?;
    let format = ArchiveFormat::detect(archive_path)
        .ok_or_else(|| anyhow!("Format arsip tidak didukung"))?;

    match format {
        ArchiveFormat::Zip => extract_zip_all(archive_path, dest_dir, password, progress),
        ArchiveFormat::SevenZ => extract_7z_all(archive_path, dest_dir, password, progress),
        ArchiveFormat::Rar => extract_rar_all(archive_path, dest_dir, password, progress),
        ArchiveFormat::Tar => extract_tar_all(File::open(archive_path)?, dest_dir, progress),
        ArchiveFormat::TarGz => {
            let dec = GzDecoder::new(BufReader::new(File::open(archive_path)?));
            extract_tar_all(dec, dest_dir, progress)
        }
        ArchiveFormat::TarBz2 => {
            let dec = bzip2_rs::DecoderReader::new(BufReader::new(File::open(archive_path)?));
            extract_tar_all(dec, dest_dir, progress)
        }
        ArchiveFormat::TarXz => {
            let mut buf = Vec::new();
            let mut reader = BufReader::new(File::open(archive_path)?);
            lzma_rs::xz_decompress(&mut reader, &mut buf)
                .map_err(|e| anyhow!("Gagal dekompresi XZ: {}", e))?;
            extract_tar_all(io::Cursor::new(buf), dest_dir, progress)
        }
        ArchiveFormat::Gz => {
            let name = archive_path
                .file_stem()
                .and_then(|s| s.to_str())
                .unwrap_or("output");
            let out_path = safe_join(dest_dir, name)?;
            let mut dec = GzDecoder::new(BufReader::new(File::open(archive_path)?));
            let mut out = BufWriter::new(File::create(&out_path)?);
            io::copy(&mut dec, &mut out)?;
            check_progress(&mut progress, 1, 1, name)?;
            Ok(1)
        }
        ArchiveFormat::Bz2 => {
            let name = archive_path
                .file_stem()
                .and_then(|s| s.to_str())
                .unwrap_or("output");
            let out_path = safe_join(dest_dir, name)?;
            let mut dec = bzip2_rs::DecoderReader::new(BufReader::new(File::open(archive_path)?));
            let mut out = BufWriter::new(File::create(&out_path)?);
            io::copy(&mut dec, &mut out)?;
            check_progress(&mut progress, 1, 1, name)?;
            Ok(1)
        }
        ArchiveFormat::Xz => {
            let name = archive_path
                .file_stem()
                .and_then(|s| s.to_str())
                .unwrap_or("output");
            let out_path = safe_join(dest_dir, name)?;
            let mut reader = BufReader::new(File::open(archive_path)?);
            let mut out = BufWriter::new(File::create(&out_path)?);
            lzma_rs::xz_decompress(&mut reader, &mut out)
                .map_err(|e| anyhow!("Gagal dekompresi XZ: {}", e))?;
            check_progress(&mut progress, 1, 1, name)?;
            Ok(1)
        }
    }
}

fn extract_zip_all(
    archive_path: &Path,
    dest_dir: &Path,
    password: Option<&str>,
    mut progress: Option<ProgressFn<'_>>,
) -> Result<usize> {
    let file = File::open(archive_path)?;
    let mut archive = ZipArchive::new(file)?;
    let total = archive.len() as u64;
    let mut count = 0usize;

    for i in 0..archive.len() {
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
            if let Some(parent) = out_path.parent() {
                fs::create_dir_all(parent)?;
            }
            let mut out_file = BufWriter::new(File::create(&out_path)?);
            io::copy(&mut entry, &mut out_file)?;
            count += 1;
        }
        check_progress(&mut progress, (i + 1) as u64, total, &norm)?;
    }
    Ok(count)
}

fn extract_7z_all(
    archive_path: &Path,
    dest_dir: &Path,
    password: Option<&str>,
    mut progress: Option<ProgressFn<'_>>,
) -> Result<usize> {
    let pw = match password {
        Some(p) if !p.is_empty() => sevenz_rust2::Password::from(p),
        _ => sevenz_rust2::Password::empty(),
    };
    let mut reader = sevenz_rust2::SevenZReader::open(archive_path, pw)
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
                if let Some(parent) = out_path.parent() {
                    fs::create_dir_all(parent)?;
                }
                let mut out_file = BufWriter::new(File::create(&out_path)?);
                io::copy(data, &mut out_file)?;
                count += 1;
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

fn extract_rar_all(
    archive_path: &Path,
    dest_dir: &Path,
    password: Option<&str>,
    mut progress: Option<ProgressFn<'_>>,
) -> Result<usize> {
    let total = list_rar(archive_path, password).map(|v| v.len() as u64).unwrap_or(0);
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
        } else {
            if let Some(parent) = out_path.parent() {
                fs::create_dir_all(parent)?;
            }
            open = header
                .extract_to(&out_path)
                .map_err(|e| anyhow!("Gagal ekstrak file RAR {}: {:?}", norm, e))?;
            count += 1;
        }

        check_progress(&mut progress, idx, total.max(idx), &norm)?;
    }
    Ok(count)
}

fn extract_tar_all<R: Read>(
    reader: R,
    dest_dir: &Path,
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
            if let Some(parent) = out_path.parent() {
                fs::create_dir_all(parent)?;
            }
            let mut out = BufWriter::new(File::create(&out_path)?);
            io::copy(&mut entry, &mut out)?;
            count += 1;
        }
        check_progress(&mut progress, idx, idx, &norm)?;
    }
    Ok(count)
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
            let file = File::open(archive_path)?;
            let mut archive = ZipArchive::new(file)?;
            for i in 0..archive.len() {
                let raw_name = {
                    let r = archive.by_index_raw(i)?;
                    normalize_entry_path(r.name())
                };
                if raw_name == target_norm {
                    let mut entry = match password {
                        Some(pw) if !pw.is_empty() => archive
                            .by_index_decrypt(i, pw.as_bytes())
                            .map_err(|e| anyhow!("Password salah atau gagal dekripsi: {}", e))?,
                        _ => archive.by_index(i)?,
                    };
                    let out_path = safe_join(dest_dir, &target_norm)?;
                    if let Some(parent) = out_path.parent() {
                        fs::create_dir_all(parent)?;
                    }
                    let mut out = BufWriter::new(File::create(&out_path)?);
                    io::copy(&mut entry, &mut out)?;
                    return Ok(out_path);
                }
            }
            Err(anyhow!("Entri tidak ditemukan: {}", entry_path))
        }
        ArchiveFormat::SevenZ => {
            let pw = match password {
                Some(p) if !p.is_empty() => sevenz_rust2::Password::from(p),
                _ => sevenz_rust2::Password::empty(),
            };
            let mut reader = sevenz_rust2::SevenZReader::open(archive_path, pw)
                .map_err(|e| anyhow!("Gagal membuka 7z: {}", e))?;
            let mut found: Option<PathBuf> = None;
            reader
                .for_each_entries(|entry, data| {
                    let norm = normalize_entry_path(entry.name());
                    if norm == target_norm {
                        let out_path = safe_join(dest_dir, &norm)
                            .map_err(|e| sevenz_rust2::Error::Other(e.to_string().into()))?;
                        if let Some(parent) = out_path.parent() {
                            fs::create_dir_all(parent)?;
                        }
                        let mut out = BufWriter::new(File::create(&out_path)?);
                        io::copy(data, &mut out)?;
                        found = Some(out_path);
                        return Ok(false); // stop early
                    }
                    Ok(true)
                })
                .map_err(|e| anyhow!("Gagal ekstrak entri 7z: {}", e))?;
            found.ok_or_else(|| anyhow!("Entri tidak ditemukan di 7z: {}", entry_path))
        }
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
                    let _ = header
                        .extract_to(&out_path)
                        .map_err(|e| anyhow!("Gagal ekstrak entri RAR: {:?}", e))?;
                    return Ok(out_path);
                }
                open = header
                    .skip()
                    .map_err(|e| anyhow!("Gagal skip entri RAR: {:?}", e))?;
            }
            Err(anyhow!("Entri tidak ditemukan di RAR: {}", entry_path))
        }
        ArchiveFormat::Tar => extract_tar_single(File::open(archive_path)?, &target_norm, dest_dir),
        ArchiveFormat::TarGz => {
            let dec = GzDecoder::new(BufReader::new(File::open(archive_path)?));
            extract_tar_single(dec, &target_norm, dest_dir)
        }
        ArchiveFormat::TarBz2 => {
            let dec = bzip2_rs::DecoderReader::new(BufReader::new(File::open(archive_path)?));
            extract_tar_single(dec, &target_norm, dest_dir)
        }
        ArchiveFormat::TarXz => {
            let mut buf = Vec::new();
            let mut reader = BufReader::new(File::open(archive_path)?);
            lzma_rs::xz_decompress(&mut reader, &mut buf)
                .map_err(|e| anyhow!("Gagal dekompresi XZ: {}", e))?;
            extract_tar_single(io::Cursor::new(buf), &target_norm, dest_dir)
        }
        ArchiveFormat::Gz | ArchiveFormat::Bz2 | ArchiveFormat::Xz => {
            extract_all(archive_path, dest_dir, password, None)?;
            let name = archive_path
                .file_stem()
                .and_then(|s| s.to_str())
                .unwrap_or("output");
            safe_join(dest_dir, name)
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
            if let Some(parent) = out_path.parent() {
                fs::create_dir_all(parent)?;
            }
            let mut out = BufWriter::new(File::create(&out_path)?);
            io::copy(&mut entry, &mut out)?;
            return Ok(out_path);
        }
    }
    Err(anyhow!("Entri tidak ditemukan di TAR: {}", target_norm))
}

/// Test archive integrity without writing files to disk.
pub fn test_archive(archive_path: &Path, password: Option<&str>) -> Result<usize> {
    let format = ArchiveFormat::detect(archive_path)
        .ok_or_else(|| anyhow!("Format arsip tidak didukung"))?;

    match format {
        ArchiveFormat::Zip => {
            let file = File::open(archive_path)?;
            let mut archive = ZipArchive::new(file)?;
            let mut checked = 0usize;
            for i in 0..archive.len() {
                let mut entry = match password {
                    Some(pw) if !pw.is_empty() => archive
                        .by_index_decrypt(i, pw.as_bytes())
                        .map_err(|e| anyhow!("Password salah atau arsip rusak: {}", e))?,
                    _ => archive.by_index(i)?,
                };
                if !entry.is_dir() {
                    io::copy(&mut entry, &mut io::sink())?;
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
            let mut reader = sevenz_rust2::SevenZReader::open(archive_path, pw)
                .map_err(|e| anyhow!("Gagal membuka 7z: {}", e))?;
            let mut checked = 0usize;
            reader
                .for_each_entries(|entry, data| {
                    if !entry.is_directory() {
                        io::copy(data, &mut io::sink())?;
                        checked += 1;
                    }
                    Ok(true)
                })
                .map_err(|e| anyhow!("Arsip 7z rusak: {}", e))?;
            Ok(checked)
        }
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
        _ => {
            let (_, entries) = list_archive(archive_path, password)?;
            Ok(entries.iter().filter(|e| !e.is_dir).count())
        }
    }
}

/// Collect all files to compress with their archive-relative paths.
fn collect_inputs(inputs: &[PathBuf]) -> Result<Vec<(PathBuf, String, bool)>> {
    let mut items = Vec::new();
    for input in inputs {
        if !input.exists() {
            anyhow::bail!("File tidak ditemukan: {}", input.display());
        }
        let base_name = input
            .file_name()
            .and_then(|s| s.to_str())
            .unwrap_or("item")
            .to_string();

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
                items.push((entry.path().to_path_buf(), archive_path, entry.file_type().is_dir()));
            }
        }
    }
    Ok(items)
}

/// Lossless compression into `.zip`, `.7z`, or `.tar.gz`.
pub fn compress_files(
    input_paths: &[PathBuf],
    output_path: &Path,
    format: &str,
    mode: CompressionMode,
    password: Option<&str>,
    progress: Option<ProgressFn<'_>>,
) -> Result<(usize, u64)> {
    if let Some(parent) = output_path.parent() {
        fs::create_dir_all(parent)?;
    }

    let items = collect_inputs(input_paths)?;
    let total_files = items.iter().filter(|(_, _, is_dir)| !*is_dir).count() as u64;

    let fmt_lower = format.to_lowercase();
    let res = match fmt_lower.as_str() {
        "zip" => compress_zip(&items, output_path, mode, password, total_files, progress),
        "7z" => compress_7z(&items, output_path, mode, password, total_files, progress),
        "tar.gz" | "tgz" => compress_targz(&items, output_path, mode, total_files, progress),
        _ => Err(anyhow!("Format kompresi tidak didukung: {}", format)),
    };

    match res {
        Ok(count) => {
            let output_size = fs::metadata(output_path).map(|m| m.len()).unwrap_or(0);
            Ok((count, output_size))
        }
        Err(e) => {
            if e.to_string().contains(CANCELLED_ERR_MARKER) {
                let _ = fs::remove_file(output_path);
            }
            Err(e)
        }
    }
}

fn compress_zip(
    items: &[(PathBuf, String, bool)],
    output_path: &Path,
    mode: CompressionMode,
    password: Option<&str>,
    total_files: u64,
    mut progress: Option<ProgressFn<'_>>,
) -> Result<usize> {
    let file = File::create(output_path).context("Gagal membuat file ZIP")?;
    let mut zip = ZipWriter::new(BufWriter::new(file));
    let mut done = 0u64;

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
            .compression_level(level);

        if let Some(pw) = password {
            if !pw.is_empty() {
                opts = opts.with_aes_encryption(AesMode::Aes256, pw);
            }
        }

        zip.start_file(archive_name, opts)?;
        let mut src = BufReader::new(File::open(src_path)?);
        io::copy(&mut src, &mut zip)?;

        done += 1;
        check_progress(&mut progress, done, total_files.max(1), archive_name)?;
    }

    zip.finish()?;
    Ok(done as usize)
}

fn compress_7z(
    items: &[(PathBuf, String, bool)],
    output_path: &Path,
    mode: CompressionMode,
    password: Option<&str>,
    total_files: u64,
    mut progress: Option<ProgressFn<'_>>,
) -> Result<usize> {
    let mut writer = sevenz_rust2::SevenZWriter::create(output_path)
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
                sevenz_rust2::AesEncoderOptions::new(
                    sevenz_rust2::Password::from(pw),
                )
                .into(),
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
            let file = File::open(src_path)?;
            writer
                .push_archive_entry(entry, Some(file))
                .map_err(|e| anyhow!("Gagal menambah file ke 7z: {}", e))?;
            done += 1;
            check_progress(&mut progress, done, total_files.max(1), archive_name)?;
        }
    }

    writer
        .finish()
        .map_err(|e| anyhow!("Gagal menyelesaikan arsip 7z: {}", e))?;
    Ok(done as usize)
}

fn compress_targz(
    items: &[(PathBuf, String, bool)],
    output_path: &Path,
    mode: CompressionMode,
    total_files: u64,
    mut progress: Option<ProgressFn<'_>>,
) -> Result<usize> {
    let comp = match mode {
        CompressionMode::Store => Compression::none(),
        CompressionMode::FastSmart => Compression::fast(),
        CompressionMode::Balanced => Compression::default(),
        CompressionMode::Max => Compression::best(),
    };
    let file = File::create(output_path)?;
    let enc = GzEncoder::new(BufWriter::new(file), comp);
    let mut tar = tar::Builder::new(enc);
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

    let enc = tar.into_inner()?;
    let mut w = enc.finish()?;
    w.flush()?;
    Ok(done as usize)
}
