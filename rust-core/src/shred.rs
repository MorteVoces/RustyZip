use std::fs::{self, OpenOptions};
use std::io::{self, Seek, SeekFrom, Write};
use std::path::{Path, PathBuf};

use walkdir::WalkDir;

const SHRED_CHUNK_SIZE: usize = 256 * 1024;

fn random_obfuscated_path(original: &Path) -> io::Result<PathBuf> {
    let parent = original.parent().unwrap_or_else(|| Path::new("."));
    let mut rnd = [0u8; 12];
    for _ in 0..8 {
        getrandom::fill(&mut rnd)
            .map_err(|e| io::Error::new(io::ErrorKind::Other, format!("getrandom error: {}", e)))?;
        let mut name = String::with_capacity(34);
        name.push_str(".rprshred_");
        for b in &rnd {
            use std::fmt::Write as _;
            let _ = write!(&mut name, "{:02x}", b);
        }
        let candidate = parent.join(name);
        if !candidate.exists() {
            return Ok(candidate);
        }
    }
    Err(io::Error::new(
        io::ErrorKind::AlreadyExists,
        "Gagal membuat nama acak unik untuk shredder",
    ))
}

fn open_writable_for_shred(path: &Path) -> io::Result<fs::File> {
    match OpenOptions::new().write(true).open(path) {
        Ok(f) => Ok(f),
        Err(e) if e.kind() == io::ErrorKind::PermissionDenied => {
            if let Ok(meta) = fs::metadata(path) {
                let mut perms = meta.permissions();
                if perms.readonly() {
                    perms.set_readonly(false);
                    let _ = fs::set_permissions(path, perms);
                    return OpenOptions::new().write(true).open(path);
                }
            }
            Err(e)
        }
        Err(e) => Err(e),
    }
}

fn shred_single_file(path: &Path, buf: &mut [u8]) -> io::Result<()> {
    {
        let mut file = open_writable_for_shred(path)?;
        let len = file.metadata()?.len();
        file.seek(SeekFrom::Start(0))?;

        let mut remaining = len;
        while remaining > 0 {
            let chunk = (remaining as usize).min(buf.len());
            getrandom::fill(&mut buf[..chunk]).map_err(|e| {
                io::Error::new(io::ErrorKind::Other, format!("getrandom error: {}", e))
            })?;
            file.write_all(&buf[..chunk])?;
            remaining -= chunk as u64;
        }

        file.flush()?;
        file.sync_all()?;
        file.set_len(0)?;
    }

    let obfuscated = random_obfuscated_path(path)?;
    match fs::rename(path, &obfuscated) {
        Ok(()) => fs::remove_file(&obfuscated),
        Err(_) => fs::remove_file(path),
    }
}

/// Securely shred files and recursively shred directories:
/// - Overwrites every file's entire length in 256 KB CSPRNG (`getrandom`) chunks
/// - Calls `sync_all()`, truncates to 0, renames to an obfuscated filename, and unlinks
/// - Removes emptied directories
/// - Returns `(shredded_count, failed_count)`
pub fn shred_paths(paths: &[PathBuf]) -> (usize, usize) {
    let mut shredded_count = 0usize;
    let mut failed_count = 0usize;
    let mut buf = vec![0u8; SHRED_CHUNK_SIZE];

    for root in paths {
        let Ok(meta) = fs::symlink_metadata(root) else {
            failed_count += 1;
            continue;
        };

        if meta.file_type().is_symlink() {
            match fs::remove_file(root) {
                Ok(()) => shredded_count += 1,
                Err(_) => failed_count += 1,
            }
            continue;
        }

        if meta.is_file() {
            match shred_single_file(root, &mut buf) {
                Ok(()) => shredded_count += 1,
                Err(_) => failed_count += 1,
            }
            continue;
        }

        if meta.is_dir() {
            let initial_failed = failed_count;
            for entry_res in WalkDir::new(root).follow_links(false).contents_first(true) {
                let entry = match entry_res {
                    Ok(e) => e,
                    Err(_) => {
                        failed_count += 1;
                        continue;
                    }
                };
                if entry.path_is_symlink() {
                    match fs::remove_file(entry.path()) {
                        Ok(()) => shredded_count += 1,
                        Err(_) => failed_count += 1,
                    }
                } else if entry.file_type().is_dir() {
                    if fs::remove_dir(entry.path()).is_err() && failed_count == initial_failed {
                        failed_count += 1;
                    }
                } else if entry.file_type().is_file() {
                    match shred_single_file(entry.path(), &mut buf) {
                        Ok(()) => shredded_count += 1,
                        Err(_) => failed_count += 1,
                    }
                }
            }
        } else {
            failed_count += 1;
        }
    }

    (shredded_count, failed_count)
}
