use std::collections::HashSet;
use std::fs;
use std::path::{Path, PathBuf};
use std::time::{SystemTime, UNIX_EPOCH};

use rpr_core::format::ArchiveFormat;
use sysinfo::{DiskKind, Disks};
use walkdir::WalkDir;

use crate::models::{DiscoveredArchiveItem, DriveInfo, FsEntry};

fn is_archive_name(name: &str) -> bool {
    let lower = name.to_ascii_lowercase();
    let effective = if lower.ends_with(".001") {
        &lower[..lower.len() - 4]
    } else {
        lower.as_str()
    };
    [
        ".rzx", ".zip", ".7z", ".rar", ".tar", ".tar.gz", ".tgz", ".tar.bz2", ".tbz2", ".tbz",
        ".tar.xz", ".txz", ".tar.zst", ".tzst", ".gz", ".bz2", ".xz", ".zst", ".iso", ".cbz",
        ".cbr", ".jar", ".apk", ".xapk", ".apks",
    ]
    .iter()
    .any(|ext| effective.ends_with(ext))
}

fn modified_ms_from_meta(meta: &fs::Metadata) -> u64 {
    epoch_ms(meta.modified())
}

/// 0 when the file system does not record the time.
fn epoch_ms(time: std::io::Result<SystemTime>) -> u64 {
    time.ok()
        .and_then(|t| t.duration_since(UNIX_EPOCH).ok())
        .map(|d| d.as_millis() as u64)
        .unwrap_or(0)
}

pub(crate) fn fs_entry_from(item: &fs::DirEntry) -> Option<FsEntry> {
    let meta = item.metadata().ok()?;
    let entry_path = item.path();
    let name = item.file_name().to_string_lossy().into_owned();
    let is_dir = meta.is_dir();
    let extension = if is_dir {
        String::new()
    } else {
        entry_path
            .extension()
            .and_then(|s| s.to_str())
            .unwrap_or("")
            .to_ascii_lowercase()
    };
    Some(FsEntry {
        is_archive: !is_dir && is_archive_name(&name),
        name,
        path: entry_path.to_string_lossy().into_owned(),
        is_dir,
        size: if is_dir { 0 } else { meta.len() },
        modified_ms: modified_ms_from_meta(&meta),
        created_ms: epoch_ms(meta.created()),
        extension,
    })
}

#[tauri::command]
pub async fn list_drives() -> Result<Vec<DriveInfo>, String> {
    tauri::async_runtime::spawn_blocking(move || {
        let disks = Disks::new_with_refreshed_list();
        let mut seen = HashSet::new();
        let mut out = Vec::new();

        for disk in disks.iter() {
            let mount = disk.mount_point().to_string_lossy().into_owned();
            if mount.is_empty() || !seen.insert(mount.clone()) {
                continue;
            }
            let total = disk.total_space();
            let available = disk.available_space();
            let used = total.saturating_sub(available);
            let usage_percent = if total > 0 {
                ((used as f64 / total as f64) * 1000.0).round() / 10.0
            } else {
                0.0
            };
            let kind = match disk.kind() {
                DiskKind::SSD => "SSD",
                DiskKind::HDD => "HDD",
                DiskKind::Unknown(_) => "Drive",
            }
            .to_string();

            out.push(DriveInfo {
                name: disk.name().to_string_lossy().into_owned(),
                mount_point: mount,
                file_system: disk.file_system().to_string_lossy().into_owned(),
                total_bytes: total,
                available_bytes: available,
                used_bytes: used,
                usage_percent,
                is_removable: disk.is_removable(),
                kind,
            });
        }

        out.sort_by(|a, b| a.mount_point.cmp(&b.mount_point));
        out
    })
    .await
    .map_err(|e| format!("Failed to list drives: {}", e))
}

#[tauri::command]
pub async fn list_directory(path: String) -> Result<Vec<FsEntry>, String> {
    tauri::async_runtime::spawn_blocking(move || {
        let target = PathBuf::from(path.trim());
        if !target.exists() {
            return Err(format!("Path does not exist: {}", path));
        }
        if !target.is_dir() {
            return Err(format!("Path is not a directory: {}", path));
        }

        let read_dir = fs::read_dir(&target)
            .map_err(|e| format!("Failed to read directory {}: {}", path, e))?;

        let mut entries = Vec::new();
        for item in read_dir.flatten() {
            if let Some(entry) = fs_entry_from(&item) {
                entries.push(entry);
            }
        }

        entries.sort_by(|a, b| {
            b.is_dir
                .cmp(&a.is_dir)
                .then_with(|| a.name.to_lowercase().cmp(&b.name.to_lowercase()))
        });

        Ok(entries)
    })
    .await
    .map_err(|e| format!("Directory task failed: {}", e))?
}

#[tauri::command]
pub fn open_in_explorer_cmd(path: String) -> Result<(), String> {
    let trimmed = path.trim();
    if trimmed.is_empty() {
        return Err("Path is empty".to_string());
    }
    let clean = trimmed.strip_prefix(r"\\?\").unwrap_or(trimmed);

    #[cfg(windows)]
    {
        use std::os::windows::process::CommandExt;

        let normalized = clean.replace('/', "\\");
        let p_norm = Path::new(&normalized);
        let mut cmd = std::process::Command::new("explorer.exe");
        if p_norm.is_dir() {
            cmd.arg(&normalized);
        } else if p_norm.exists() {
            // explorer.exe rejects `"/select,C:\path with spaces"` (quotes before /select,)
            // and falls back to Documents. Quotes must wrap ONLY the path after `/select,`.
            let escaped = normalized.replace('"', "");
            cmd.raw_arg(format!("/select,\"{}\"", escaped));
        } else if let Some(parent) = p_norm.parent().filter(|par| par.exists()) {
            cmd.arg(parent);
        } else {
            return Err(format!("Path does not exist: {}", normalized));
        }
        cmd.spawn()
            .map_err(|e| format!("Failed to open Windows Explorer: {}", e))?;
        Ok(())
    }

    #[cfg(not(windows))]
    {
        let _ = clean;
        Err("open_in_explorer_cmd is supported on Windows".to_string())
    }
}

pub(crate) fn is_skipped_dir_name(name: &str) -> bool {
    let lower = name.to_ascii_lowercase();
    matches!(
        lower.as_str(),
        "$recycle.bin"
            | "system volume information"
            | "windows"
            | "node_modules"
            | ".git"
            | "target"
            | "$windows.~bt"
            | "recovery"
    )
}

#[tauri::command]
pub async fn scan_folder_archives_cmd(
    roots: Vec<String>,
) -> Result<Vec<DiscoveredArchiveItem>, String> {
    tauri::async_runtime::spawn_blocking(move || {
        let mut seen = HashSet::new();
        let mut items = Vec::new();

        for root in roots {
            let trimmed = root.trim();
            if trimmed.is_empty() {
                continue;
            }
            let root_path = PathBuf::from(trimmed);
            if !root_path.is_dir() {
                continue;
            }

            let walker = WalkDir::new(&root_path)
                .max_depth(4)
                .follow_links(false)
                .into_iter()
                .filter_entry(|e| {
                    if e.depth() > 0 && e.file_type().is_dir() {
                        let name = e.file_name().to_string_lossy();
                        return !is_skipped_dir_name(&name) && !name.starts_with('.');
                    }
                    true
                });

            for entry in walker.flatten() {
                if !entry.file_type().is_file() {
                    continue;
                }
                let p = entry.path();
                let name = entry.file_name().to_string_lossy().into_owned();
                if !is_archive_name(&name) {
                    continue;
                }
                let lower = name.to_ascii_lowercase();
                if let Some(dot) = lower.rfind('.') {
                    let ext = &lower[dot + 1..];
                    if ext.len() == 3 && ext.chars().all(|c| c.is_ascii_digit()) && ext != "001" {
                        continue;
                    }
                }
                let Some(fmt) = ArchiveFormat::detect(p) else {
                    continue;
                };
                let full_str = p.to_string_lossy().into_owned();
                if !seen.insert(full_str.to_ascii_lowercase()) {
                    continue;
                }
                let Ok(meta) = entry.metadata() else {
                    continue;
                };
                let parent_dir = p
                    .parent()
                    .map(|pp| pp.to_string_lossy().into_owned())
                    .unwrap_or_default();

                items.push(DiscoveredArchiveItem {
                    name,
                    path: full_str,
                    parent_dir,
                    size_bytes: meta.len(),
                    format: fmt.as_str().to_string(),
                    modified_ms: modified_ms_from_meta(&meta),
                });

                if items.len() >= 500 {
                    break;
                }
            }
        }

        items.sort_by(|a, b| b.modified_ms.cmp(&a.modified_ms));
        Ok(items)
    })
    .await
    .map_err(|e| format!("Archive scan task failed: {}", e))?
}

fn is_root_or_drive_path(path: &Path) -> bool {
    let raw = path.to_string_lossy();
    let trimmed = raw.trim();
    if trimmed.is_empty() {
        return true;
    }
    let clean = trimmed.strip_prefix(r"\\?\").unwrap_or(trimmed);
    let clean_trim = clean.trim_end_matches(|c| c == '\\' || c == '/');
    if clean_trim.is_empty() {
        return true;
    }
    if clean_trim.len() == 2 && clean_trim.as_bytes()[1] == b':' {
        return true;
    }
    let has_normal = Path::new(clean)
        .components()
        .any(|c| matches!(c, std::path::Component::Normal(_)));
    if !has_normal {
        return true;
    }
    if let Ok(canon) = fs::canonicalize(path) {
        let canon_str = canon.to_string_lossy();
        let canon_clean = canon_str.strip_prefix(r"\\?\").unwrap_or(&canon_str);
        if !Path::new(canon_clean)
            .components()
            .any(|c| matches!(c, std::path::Component::Normal(_)))
        {
            return true;
        }
    }
    false
}

/// Search results can hold a folder together with items inside it. Deleting the folder already
/// removes those items, so only the outermost paths are kept.
fn drop_nested_paths(paths: Vec<PathBuf>) -> Vec<PathBuf> {
    let all: HashSet<PathBuf> = paths.iter().cloned().collect();
    paths
        .into_iter()
        .filter(|p| !p.ancestors().skip(1).any(|a| all.contains(a)))
        .collect()
}

#[tauri::command]
pub async fn delete_local_paths_cmd(paths: Vec<String>) -> Result<usize, String> {
    if paths.is_empty() {
        return Ok(0);
    }

    tauri::async_runtime::spawn_blocking(move || {
        let mut targets = Vec::with_capacity(paths.len());
        for raw in paths {
            let trimmed = raw.trim();
            if trimmed.is_empty() {
                return Err("Cannot delete an empty path".to_string());
            }
            let p = PathBuf::from(trimmed);
            if is_root_or_drive_path(&p) {
                return Err(format!("Refusing to delete root or drive path: {}", trimmed));
            }
            targets.push(p);
        }
        let targets = drop_nested_paths(targets);

        let mut deleted = 0usize;
        let mut errors = Vec::new();
        for p in targets {
            let meta = match fs::symlink_metadata(&p) {
                Ok(m) => m,
                Err(e) => {
                    errors.push(format!("{}: {}", p.display(), e));
                    continue;
                }
            };

            let res = if meta.file_type().is_symlink() {
                if meta.is_dir() {
                    fs::remove_dir(&p).or_else(|_| fs::remove_file(&p))
                } else {
                    fs::remove_file(&p)
                }
            } else if meta.is_dir() {
                fs::remove_dir_all(&p)
            } else {
                fs::remove_file(&p)
            };

            match res {
                Ok(()) => deleted += 1,
                Err(e) => errors.push(format!("{}: {}", p.display(), e)),
            }
        }

        if errors.is_empty() {
            Ok(deleted)
        } else if deleted == 0 {
            Err(errors.join("; "))
        } else {
            Err(format!(
                "Deleted {} item(s), failed {}: {}",
                deleted,
                errors.len(),
                errors.join("; ")
            ))
        }
    })
    .await
    .map_err(|e| format!("Delete task failed: {}", e))?
}

#[tauri::command]
pub async fn rename_local_path_cmd(path: String, new_name: String) -> Result<String, String> {
    tauri::async_runtime::spawn_blocking(move || {
        let trimmed_path = path.trim();
        let trimmed_name = new_name.trim();

        if trimmed_path.is_empty() {
            return Err("Source path is empty".to_string());
        }
        let src = PathBuf::from(trimmed_path);
        if is_root_or_drive_path(&src) {
            return Err(format!("Refusing to rename root or drive path: {}", trimmed_path));
        }
        if trimmed_name.is_empty() {
            return Err("New name cannot be empty".to_string());
        }
        if trimmed_name == "." || trimmed_name == ".." {
            return Err("Invalid file or folder name".to_string());
        }
        if trimmed_name.contains('/')
            || trimmed_name.contains('\\')
            || trimmed_name.contains('\0')
            || trimmed_name.contains(':')
        {
            return Err("New name must not contain path separators".to_string());
        }
        if trimmed_name
            .chars()
            .any(|c| matches!(c, '<' | '>' | '"' | '|' | '?' | '*'))
        {
            return Err("New name contains invalid filename characters".to_string());
        }

        fs::symlink_metadata(&src)
            .map_err(|e| format!("Source path not found ({}): {}", trimmed_path, e))?;

        let parent = src
            .parent()
            .filter(|p| !p.as_os_str().is_empty())
            .ok_or_else(|| "Cannot determine parent directory".to_string())?;

        let dest = parent.join(trimmed_name);
        let current_name = src
            .file_name()
            .map(|n| n.to_string_lossy().into_owned())
            .unwrap_or_default();

        if current_name == trimmed_name {
            return Ok(src.to_string_lossy().into_owned());
        }

        let is_case_only = current_name.eq_ignore_ascii_case(trimmed_name);
        if !is_case_only && fs::symlink_metadata(&dest).is_ok() {
            return Err(format!("An item named '{}' already exists", trimmed_name));
        }

        fs::rename(&src, &dest).map_err(|e| format!("Failed to rename: {}", e))?;
        Ok(dest.to_string_lossy().into_owned())
    })
    .await
    .map_err(|e| format!("Rename task failed: {}", e))?
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn nested_paths_are_dropped_but_siblings_with_a_shared_prefix_stay() {
        let paths = ["/a/docs", "/a/docs/x/report.pdf", "/a/docs-old", "/b/report.pdf"]
            .map(PathBuf::from)
            .to_vec();
        let kept = drop_nested_paths(paths);
        assert_eq!(
            kept,
            ["/a/docs", "/a/docs-old", "/b/report.pdf"].map(PathBuf::from)
        );
    }
}
