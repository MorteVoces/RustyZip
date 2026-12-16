use std::path::{Path, PathBuf};

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum ArchiveFormat {
    Zip,
    SevenZ,
    Rar,
    Tar,
    TarGz,
    TarBz2,
    TarXz,
    TarZst,
    Gz,
    Bz2,
    Xz,
    Zst,
    Iso,
    Rzx,
}

impl ArchiveFormat {
    pub fn as_str(&self) -> &'static str {
        match self {
            ArchiveFormat::Zip => "ZIP",
            ArchiveFormat::SevenZ => "7Z",
            ArchiveFormat::Rar => "RAR",
            ArchiveFormat::Tar => "TAR",
            ArchiveFormat::TarGz => "TAR.GZ",
            ArchiveFormat::TarBz2 => "TAR.BZ2",
            ArchiveFormat::TarXz => "TAR.XZ",
            ArchiveFormat::TarZst => "TAR.ZST",
            ArchiveFormat::Gz => "GZ",
            ArchiveFormat::Bz2 => "BZ2",
            ArchiveFormat::Xz => "XZ",
            ArchiveFormat::Zst => "ZST",
            ArchiveFormat::Iso => "ISO",
            ArchiveFormat::Rzx => "RZX",
        }
    }

    pub fn detect(path: &Path) -> Option<Self> {
        let lower = path
            .file_name()
            .and_then(|s| s.to_str())
            .unwrap_or("")
            .to_lowercase();

        // Handle split volume first-part suffixes (e.g., .zip.001, .7z.001)
        let effective = if lower.ends_with(".001") {
            lower.trim_end_matches(".001")
        } else {
            lower.as_str()
        };

        if effective.ends_with(".tar.gz") || effective.ends_with(".tgz") {
            Some(ArchiveFormat::TarGz)
        } else if effective.ends_with(".tar.bz2")
            || effective.ends_with(".tbz2")
            || effective.ends_with(".tbz")
        {
            Some(ArchiveFormat::TarBz2)
        } else if effective.ends_with(".tar.xz") || effective.ends_with(".txz") {
            Some(ArchiveFormat::TarXz)
        } else if effective.ends_with(".tar.zst") || effective.ends_with(".tzst") {
            Some(ArchiveFormat::TarZst)
        } else if effective.ends_with(".zip")
            || effective.ends_with(".cbz")
            || effective.ends_with(".jar")
            || effective.ends_with(".apk")
            || effective.ends_with(".xapk")
            || effective.ends_with(".apks")
        {
            Some(ArchiveFormat::Zip)
        } else if effective.ends_with(".7z") {
            Some(ArchiveFormat::SevenZ)
        } else if effective.ends_with(".rar")
            || effective.ends_with(".cbr")
            || effective.ends_with(".r00")
        {
            Some(ArchiveFormat::Rar)
        } else if effective.ends_with(".iso") {
            Some(ArchiveFormat::Iso)
        } else if effective.ends_with(".rzx") {
            Some(ArchiveFormat::Rzx)
        } else if effective.ends_with(".tar") {
            Some(ArchiveFormat::Tar)
        } else if effective.ends_with(".gz") {
            Some(ArchiveFormat::Gz)
        } else if effective.ends_with(".bz2") {
            Some(ArchiveFormat::Bz2)
        } else if effective.ends_with(".xz") {
            Some(ArchiveFormat::Xz)
        } else if effective.ends_with(".zst") {
            Some(ArchiveFormat::Zst)
        } else {
            if let Ok(mut f) = std::fs::File::open(path) {
                use std::io::Read;
                let mut magic = [0u8; 4];
                if f.read_exact(&mut magic).is_ok() && &magic == b"RZX\0" {
                    return Some(ArchiveFormat::Rzx);
                }
            }
            None
        }
    }
}

/// Extensions that are already heavily compressed; storing them in Smart mode avoids
/// wasting CPU/battery while preserving 100% lossless bit-for-bit fidelity.
pub fn is_already_compressed(path: &Path) -> bool {
    let ext = path
        .extension()
        .and_then(|e| e.to_str())
        .map(|s| s.to_lowercase())
        .unwrap_or_default();

    matches!(
        ext.as_str(),
        "jpg"
            | "jpeg"
            | "heic"
            | "heif"
            | "webp"
            | "png"
            | "gif"
            | "avif"
            | "mp4"
            | "mkv"
            | "mov"
            | "avi"
            | "webm"
            | "m4v"
            | "3gp"
            | "mp3"
            | "aac"
            | "m4a"
            | "ogg"
            | "opus"
            | "flac"
            | "pdf"
            | "zip"
            | "rar"
            | "7z"
            | "gz"
            | "bz2"
            | "xz"
            | "zst"
            | "tzst"
            | "apk"
            | "xapk"
            | "apks"
            | "aab"
            | "docx"
            | "xlsx"
            | "pptx"
    )
}

/// Normalize archive entry path to forward slashes without leading slash.
pub fn normalize_entry_path(raw: &str) -> String {
    raw.replace('\\', "/")
        .trim_start_matches('/')
        .trim_start_matches("./")
        .to_string()
}

/// Sanitize a single path segment so Windows/Mac-created archive names with illegal
/// Android/FAT32 characters (`:`, `*`, `?`, `"`, `<`, `>`, `|`, control chars) extract cleanly.
pub fn sanitize_segment(segment: &str) -> String {
    let sanitized: String = segment
        .chars()
        .map(|c| match c {
            ':' | '*' | '?' | '"' | '<' | '>' | '|' | '\0'..='\x1f' => '_',
            _ => c,
        })
        .collect();
    let trimmed = sanitized.trim_end_matches(|c| c == ' ' || c == '.');
    if trimmed.is_empty() {
        "_".to_string()
    } else {
        trimmed.to_string()
    }
}

/// Safely resolve an archive entry path inside `dest_dir`, preventing Zip-Slip path traversal
/// and sanitizing cross-OS illegal filename characters.
pub fn safe_join(dest_dir: &Path, entry_path: &str) -> anyhow::Result<PathBuf> {
    let normalized = normalize_entry_path(entry_path);
    let mut out = dest_dir.to_path_buf();
    for component in Path::new(&normalized).components() {
        match component {
            std::path::Component::Normal(c) => {
                let seg = sanitize_segment(&c.to_string_lossy());
                out.push(seg);
            }
            std::path::Component::CurDir => {}
            _ => anyhow::bail!("Unsafe path in archive: {}", entry_path),
        }
    }
    Ok(out)
}
