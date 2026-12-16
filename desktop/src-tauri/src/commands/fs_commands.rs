use std::collections::HashSet;
use std::fs;
use std::path::{Path, PathBuf};
use std::time::UNIX_EPOCH;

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
    meta.modified()
        .ok()
        .and_then(|t| t.duration_since(UNIX_EPOCH).ok())
        .map(|d| d.as_millis() as u64)
        .unwrap_or(0)
}

#[tauri::command]
pub fn list_drives() -> Vec<DriveInfo> {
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
            let entry_path = item.path();
            let name = item.file_name().to_string_lossy().into_owned();
            let meta = match item.metadata() {
                Ok(m) => m,
                Err(_) => continue,
            };
            let is_dir = meta.is_dir();
            let size = if is_dir { 0 } else { meta.len() };
            let extension = if is_dir {
                String::new()
            } else {
                entry_path
                    .extension()
                    .and_then(|s| s.to_str())
                    .unwrap_or("")
                    .to_ascii_lowercase()
            };
            let is_archive = !is_dir && is_archive_name(&name);

            entries.push(FsEntry {
                name,
                path: entry_path.to_string_lossy().into_owned(),
                is_dir,
                size,
                modified_ms: modified_ms_from_meta(&meta),
                extension,
                is_archive,
            });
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
    let p = Path::new(clean);

    #[cfg(windows)]
    {
        let mut cmd = std::process::Command::new("explorer.exe");
        if p.is_dir() {
            cmd.arg(clean);
        } else if p.exists() {
            cmd.arg(format!("/select,{}", clean));
        } else if let Some(parent) = p.parent() {
            cmd.arg(parent);
        } else {
            return Err(format!("Path does not exist: {}", clean));
        }
        cmd.spawn()
            .map_err(|e| format!("Failed to open Windows Explorer: {}", e))?;
        Ok(())
    }

    #[cfg(not(windows))]
    {
        let _ = p;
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
