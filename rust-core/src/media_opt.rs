use std::fs::{self, File};
use std::io::Write;
use std::path::Path;

use anyhow::{anyhow, Context, Result};

use crate::stream_io::{temp_path_for, thermal_safe_threads};

const PNG_SIG: &[u8; 8] = b"\x89PNG\r\n\x1a\n";

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
enum MediaKind {
    Jpeg,
    Png,
}

fn detect_media_kind(path: &Path, data: &[u8]) -> Result<MediaKind> {
    let ext = path
        .extension()
        .and_then(|e| e.to_str())
        .map(|s| s.to_ascii_lowercase())
        .unwrap_or_default();

    match ext.as_str() {
        "jpg" | "jpeg" => {
            if data.len() < 2 || data[0] != 0xFF || data[1] != 0xD8 {
                anyhow::bail!("File JPEG tidak valid (signature SOI hilang)");
            }
            Ok(MediaKind::Jpeg)
        }
        "png" => {
            if !data.starts_with(PNG_SIG) {
                anyhow::bail!("File PNG tidak valid (signature PNG hilang)");
            }
            Ok(MediaKind::Png)
        }
        _ => {
            if data.starts_with(PNG_SIG) {
                Ok(MediaKind::Png)
            } else if data.len() >= 2 && data[0] == 0xFF && data[1] == 0xD8 {
                Ok(MediaKind::Jpeg)
            } else {
                anyhow::bail!(
                    "Format media tidak didukung (hanya JPG/JPEG/PNG): {}",
                    path.display()
                )
            }
        }
    }
}

/// Pure-Rust lossless JPEG segment parser:
/// Strips `APP1` (0xE1: EXIF/GPS/XMP), `APP13` (0xED: IPTC), and `COM` (0xFE: comments)
/// while keeping `SOI`, `APP0`, `DQT`, `DHT`, `SOF*`, `SOS`, entropy-coded data, and `EOI`
/// 100% bit-for-bit untouched.
fn strip_jpeg_metadata(data: &[u8]) -> Result<(Vec<u8>, bool)> {
    if data.len() < 2 || data[0] != 0xFF || data[1] != 0xD8 {
        anyhow::bail!("File JPEG tidak valid");
    }

    let mut out = Vec::with_capacity(data.len());
    out.extend_from_slice(&data[..2]); // SOI (0xFF 0xD8)

    let mut pos = 2usize;
    let mut modified = false;

    while pos < data.len() {
        if data[pos] != 0xFF {
            anyhow::bail!("Struktur segmen JPEG tidak valid pada offset {}", pos);
        }

        let marker_prefix_start = pos;
        while pos < data.len() && data[pos] == 0xFF {
            pos += 1;
        }
        if pos >= data.len() {
            out.extend_from_slice(&data[marker_prefix_start..]);
            break;
        }

        let marker = data[pos];
        pos += 1;

        // EOI: end of JPEG image
        if marker == 0xD9 {
            out.extend_from_slice(&data[marker_prefix_start..pos]);
            if pos < data.len() {
                // Trailing bytes after EOI removed
                modified = true;
            }
            break;
        }

        // Standalone markers with no length field (TEM, RST0..RST7, nested SOI)
        if marker == 0x01 || (0xD0..=0xD8).contains(&marker) {
            out.extend_from_slice(&data[marker_prefix_start..pos]);
            continue;
        }

        if marker == 0x00 {
            anyhow::bail!("Marker JPEG tidak valid (0xFF 0x00 di luar scan)");
        }

        if pos + 2 > data.len() {
            anyhow::bail!("Segmen JPEG terpotong pada offset {}", pos);
        }
        let seg_len = u16::from_be_bytes([data[pos], data[pos + 1]]) as usize;
        if seg_len < 2 || pos + seg_len > data.len() {
            anyhow::bail!("Panjang segmen JPEG tidak valid pada offset {}", pos);
        }
        let seg_end = pos + seg_len;
        pos = seg_end;

        match marker {
            // APP1 (EXIF/GPS/XMP), APP13 (IPTC/Photoshop), COM (Comment)
            0xE1 | 0xED | 0xFE => {
                modified = true;
            }
            _ => {
                out.extend_from_slice(&data[marker_prefix_start..seg_end]);
            }
        }

        // Start of Scan (0xDA): copy raw entropy-coded scan stream bit-for-bit untouched
        if marker == 0xDA {
            let scan_start = pos;
            loop {
                let Some(rel) = memchr::memchr(0xFF, &data[pos..]) else {
                    pos = data.len();
                    break;
                };
                let ff_pos = pos + rel;
                let mut m_pos = ff_pos + 1;
                while m_pos < data.len() && data[m_pos] == 0xFF {
                    m_pos += 1;
                }
                if m_pos >= data.len() {
                    pos = data.len();
                    break;
                }
                let next = data[m_pos];
                // 0x00 = byte-stuffed 0xFF; 0xD0..=0xD7 = restart markers inside scan
                if next == 0x00 || (0xD0..=0xD7).contains(&next) {
                    pos = m_pos + 1;
                } else {
                    pos = ff_pos;
                    break;
                }
            }
            out.extend_from_slice(&data[scan_start..pos]);
        }
    }

    Ok((out, modified))
}

/// Pure-Rust PNG chunk filter: strips `eXIf`, `tEXt`, `zTXt`, `iTXt`, `tIME`
/// while preserving `IHDR`, `PLTE`, `IDAT`, `IEND`, `tRNS`, `sRGB`, `gAMA`, `cHRM`, `iCCP`, etc.
fn strip_png_metadata(data: &[u8]) -> Result<(Vec<u8>, bool)> {
    if !data.starts_with(PNG_SIG) {
        anyhow::bail!("File PNG tidak valid");
    }

    let mut out = Vec::with_capacity(data.len());
    out.extend_from_slice(PNG_SIG);

    let mut pos = PNG_SIG.len();
    let mut modified = false;
    let mut saw_ihdr = false;
    let mut saw_iend = false;

    while pos < data.len() {
        if pos + 12 > data.len() {
            anyhow::bail!("Chunk PNG terpotong pada offset {}", pos);
        }
        let chunk_len =
            u32::from_be_bytes([data[pos], data[pos + 1], data[pos + 2], data[pos + 3]]) as usize;
        let chunk_type = &data[pos + 4..pos + 8];
        let total_chunk = 12usize
            .checked_add(chunk_len)
            .ok_or_else(|| anyhow!("Ukuran chunk PNG overflow"))?;
        let chunk_end = pos
            .checked_add(total_chunk)
            .ok_or_else(|| anyhow!("Offset chunk PNG overflow"))?;
        if chunk_end > data.len() {
            anyhow::bail!("Data chunk PNG terpotong pada offset {}", pos);
        }

        if !saw_ihdr {
            if chunk_type != b"IHDR" {
                anyhow::bail!("Chunk pertama PNG bukan IHDR");
            }
            saw_ihdr = true;
        }

        let is_metadata = matches!(
            chunk_type,
            b"eXIf" | b"tEXt" | b"zTXt" | b"iTXt" | b"tIME"
        );
        if is_metadata {
            modified = true;
        } else {
            out.extend_from_slice(&data[pos..chunk_end]);
        }

        pos = chunk_end;
        if chunk_type == b"IEND" {
            saw_iend = true;
            if pos < data.len() {
                modified = true;
            }
            break;
        }
    }

    if !saw_ihdr || !saw_iend {
        anyhow::bail!("Struktur PNG tidak lengkap (IHDR/IEND hilang)");
    }

    Ok((out, modified))
}

fn optimize_png_oxipng(data: &[u8], strip_exif: bool) -> Result<Vec<u8>> {
    let mut opts = oxipng::Options::from_preset(2);
    opts.strip = if strip_exif {
        oxipng::StripChunks::Safe
    } else {
        oxipng::StripChunks::None
    };

    let res = if let Ok(pool) = rayon::ThreadPoolBuilder::new()
        .num_threads(thermal_safe_threads())
        .build()
    {
        pool.install(|| oxipng::optimize_from_memory(data, &opts))
    } else {
        oxipng::optimize_from_memory(data, &opts)
    };

    let mut optimized = res.map_err(|e| anyhow!("Gagal mengoptimasi PNG: {}", e))?;

    // If oxipng deemed size unchanged (`!opts.force`) while privacy stripping was requested,
    // guarantee ancillary metadata chunks are still stripped.
    if strip_exif && optimized == data {
        if let Ok((stripped, true)) = strip_png_metadata(&optimized) {
            optimized = stripped;
        }
    }
    Ok(optimized)
}

fn paths_refer_to_same(a: &Path, b: &Path) -> bool {
    if a == b {
        return true;
    }
    match (fs::canonicalize(a), fs::canonicalize(b)) {
        (Ok(ca), Ok(cb)) => ca == cb,
        _ => false,
    }
}

fn write_atomic(output: &Path, bytes: &[u8]) -> Result<()> {
    if let Some(parent) = output.parent() {
        if !parent.as_os_str().is_empty() {
            fs::create_dir_all(parent)?;
        }
    }
    let tmp = temp_path_for(output);
    let write_res: Result<()> = (|| {
        let mut f = File::create(&tmp)?;
        f.write_all(bytes)?;
        f.flush()?;
        f.sync_all()?;
        Ok(())
    })();

    match write_res {
        Ok(()) => {
            if output.exists() {
                let _ = fs::remove_file(output);
            }
            fs::rename(&tmp, output)?;
            Ok(())
        }
        Err(e) => {
            let _ = fs::remove_file(&tmp);
            Err(e)
        }
    }
}

/// Lossless privacy metadata stripper (JPEG EXIF/GPS/IPTC/COM, PNG metadata chunks)
/// and optional lossless PNG compression via `oxipng` (preset 2).
///
/// Writes atomically via `.rprtmp` -> `rename` and returns `(original_size, optimized_size, was_modified)`.
pub fn optimize_and_strip_media(
    input: &Path,
    output: &Path,
    strip_exif: bool,
    optimize_png: bool,
) -> Result<(u64, u64, bool)> {
    let input_bytes = fs::read(input)
        .with_context(|| format!("Gagal membaca file media: {}", input.display()))?;
    let original_size = input_bytes.len() as u64;
    let kind = detect_media_kind(input, &input_bytes)?;

    let (out_bytes, modified) = match kind {
        MediaKind::Jpeg => {
            if strip_exif {
                strip_jpeg_metadata(&input_bytes)?
            } else {
                (input_bytes.clone(), false)
            }
        }
        MediaKind::Png => {
            if optimize_png {
                let optimized = optimize_png_oxipng(&input_bytes, strip_exif)?;
                let changed = optimized != input_bytes;
                (optimized, changed)
            } else if strip_exif {
                strip_png_metadata(&input_bytes)?
            } else {
                (input_bytes.clone(), false)
            }
        }
    };

    let optimized_size = out_bytes.len() as u64;
    if modified || !paths_refer_to_same(input, output) {
        write_atomic(output, &out_bytes)?;
    }

    Ok((original_size, optimized_size, modified))
}
