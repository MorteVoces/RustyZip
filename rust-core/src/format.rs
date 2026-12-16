use std::path::Path;

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum ArchiveFormat {
    Zip,
    SevenZ,
    Rar,
    Tar,
    TarGz,
    TarBz2,
    TarXz,
    Gz,
    Bz2,
    Xz,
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
            ArchiveFormat::Gz => "GZ",
            ArchiveFormat::Bz2 => "BZ2",
            ArchiveFormat::Xz => "XZ",
        }
    }

    pub fn detect(path: &Path) -> Option<Self> {
        let lower = path
            .file_name()
            .and_then(|s| s.to_str())
            .unwrap_or("")
            .to_lowercase();

        if lower.ends_with(".tar.gz") || lower.ends_with(".tgz") {
            Some(ArchiveFormat::TarGz)
        } else if lower.ends_with(".tar.bz2") || lower.ends_with(".tbz2") || lower.ends_with(".tbz")
        {
            Some(ArchiveFormat::TarBz2)
        } else if lower.ends_with(".tar.xz") || lower.ends_with(".txz") {
            Some(ArchiveFormat::TarXz)
        } else if lower.ends_with(".zip") || lower.ends_with(".cbz") || lower.ends_with(".jar") {
            Some(ArchiveFormat::Zip)
        } else if lower.ends_with(".7z") {
            Some(ArchiveFormat::SevenZ)
        } else if lower.ends_with(".rar") || lower.ends_with(".cbr") {
            Some(ArchiveFormat::Rar)
        } else if lower.ends_with(".tar") {
            Some(ArchiveFormat::Tar)
        } else if lower.ends_with(".gz") {
            Some(ArchiveFormat::Gz)
        } else if lower.ends_with(".bz2") {
            Some(ArchiveFormat::Bz2)
        } else if lower.ends_with(".xz") {
            Some(ArchiveFormat::Xz)
        } else {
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
            | "apk"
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

/// Safely resolve an archive entry path inside `dest_dir`, preventing path traversal.
pub fn safe_join(dest_dir: &Path, entry_path: &str) -> anyhow::Result<std::path::PathBuf> {
    let normalized = normalize_entry_path(entry_path);
    let mut out = dest_dir.to_path_buf();
    for component in Path::new(&normalized).components() {
        match component {
            std::path::Component::Normal(c) => out.push(c),
            std::path::Component::CurDir => {}
            _ => anyhow::bail!("Unsafe path in archive: {}", entry_path),
        }
    }
    Ok(out)
}
