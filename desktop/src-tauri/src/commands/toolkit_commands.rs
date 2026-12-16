use std::collections::{HashMap, HashSet};
use std::fs::{self, OpenOptions};
use std::io::{Seek, SeekFrom, Write};
use std::path::{Path, PathBuf};
use std::sync::atomic::Ordering;
use std::sync::Arc;
use std::time::{Duration, Instant, UNIX_EPOCH};

use rpr_core::archive;
use rpr_core::format::ArchiveFormat;
use rpr_core::search;
use rpr_core::shred;
use tauri::ipc::Channel;
use tauri::State;
use walkdir::WalkDir;

use crate::commands::fs_commands::is_skipped_dir_name;
use crate::models::{
    DuplicateFileItem, DuplicateGroup, DuplicateScanResult, ProgressPayload, SearchArchivesResult,
    ShredResult,
};
use crate::state::AppState;

fn collect_archive_paths(roots: &[String]) -> Vec<PathBuf> {
    let mut seen = HashSet::new();
    let mut out = Vec::new();

    for root in roots {
        let trimmed = root.trim();
        if trimmed.is_empty() {
            continue;
        }
        let p = PathBuf::from(trimmed);
        if p.is_file() {
            if ArchiveFormat::detect(&p).is_some()
                && seen.insert(p.to_string_lossy().to_ascii_lowercase())
            {
                out.push(p);
            }
            continue;
        }
        if !p.is_dir() {
            continue;
        }

        let walker = WalkDir::new(&p)
            .max_depth(6)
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
            let fp = entry.path();
            if ArchiveFormat::detect(fp).is_some()
                && seen.insert(fp.to_string_lossy().to_ascii_lowercase())
            {
                out.push(fp.to_path_buf());
            }
        }
    }

    out
}

#[tauri::command]
pub async fn search_archives_cmd(
    roots: Vec<String>,
    query: String,
    max_results: Option<usize>,
) -> Result<SearchArchivesResult, String> {
    let limit = max_results.unwrap_or(250).clamp(1, 1000);
    let res = tauri::async_runtime::spawn_blocking(move || {
        let archives = collect_archive_paths(&roots);
        search::search_in_archives(&archives, &query, limit)
    })
    .await
    .map_err(|e| format!("Archive search task failed: {}", e))?;

    Ok(SearchArchivesResult {
        ok: true,
        matches: res.0,
        scanned_archives: res.1,
        error: None,
    })
}

#[tauri::command]
pub async fn find_duplicates_cmd(
    roots: Vec<String>,
    min_size_bytes: Option<u64>,
    state: State<'_, AppState>,
    on_progress: Channel<ProgressPayload>,
) -> Result<DuplicateScanResult, String> {
    state.cancel_flag.store(false, Ordering::SeqCst);
    let cancel = Arc::clone(&state.cancel_flag);
    let min_size = min_size_bytes.unwrap_or(1024).max(1);

    tauri::async_runtime::spawn_blocking(move || {
        let mut by_size: HashMap<u64, Vec<(PathBuf, u64)>> = HashMap::new();
        let mut scanned_files = 0usize;
        let mut last_emit = Instant::now() - Duration::from_millis(200);

        for root in &roots {
            let trimmed = root.trim();
            if trimmed.is_empty() {
                continue;
            }
            let root_path = Path::new(trimmed);
            if !root_path.is_dir() {
                continue;
            }

            let walker = WalkDir::new(root_path)
                .follow_links(false)
                .into_iter()
                .filter_entry(|e| {
                    if e.depth() > 0 && e.file_type().is_dir() {
                        let name = e.file_name().to_string_lossy();
                        return !is_skipped_dir_name(&name);
                    }
                    true
                });

            for entry in walker.flatten() {
                if cancel.load(Ordering::Relaxed) {
                    return DuplicateScanResult {
                        ok: false,
                        cancelled: true,
                        groups: Vec::new(),
                        scanned_files,
                        total_wasted_bytes: 0,
                        error: Some("Scan cancelled by user".to_string()),
                    };
                }
                if !entry.file_type().is_file() {
                    continue;
                }
                let Ok(meta) = entry.metadata() else {
                    continue;
                };
                let len = meta.len();
                scanned_files += 1;
                if len < min_size {
                    continue;
                }
                let modified_ms = meta
                    .modified()
                    .ok()
                    .and_then(|t| t.duration_since(UNIX_EPOCH).ok())
                    .map(|d| d.as_millis() as u64)
                    .unwrap_or(0);
                by_size
                    .entry(len)
                    .or_default()
                    .push((entry.path().to_path_buf(), modified_ms));

                if last_emit.elapsed() >= Duration::from_millis(80) {
                    last_emit = Instant::now();
                    let _ = on_progress.send(ProgressPayload {
                        current: scanned_files as u64,
                        total: 0,
                        message: entry.file_name().to_string_lossy().into_owned(),
                        phase: "scan".to_string(),
                    });
                }
            }
        }

        let candidates: Vec<(u64, Vec<(PathBuf, u64)>)> = by_size
            .into_iter()
            .filter(|(_, list)| list.len() >= 2)
            .collect();
        let total_to_hash: u64 = candidates.iter().map(|(_, list)| list.len() as u64).sum();
        let mut hashed_count = 0u64;
        let mut by_hash: HashMap<(u64, String), Vec<DuplicateFileItem>> = HashMap::new();

        for (file_size, list) in candidates {
            for (path, modified_ms) in list {
                if cancel.load(Ordering::Relaxed) {
                    return DuplicateScanResult {
                        ok: false,
                        cancelled: true,
                        groups: Vec::new(),
                        scanned_files,
                        total_wasted_bytes: 0,
                        error: Some("Scan cancelled by user".to_string()),
                    };
                }
                if let Ok((hex, _)) = archive::hash_file_fast(&path) {
                    let name = path
                        .file_name()
                        .and_then(|s| s.to_str())
                        .unwrap_or("")
                        .to_string();
                    by_hash
                        .entry((file_size, hex))
                        .or_default()
                        .push(DuplicateFileItem {
                            path: path.to_string_lossy().into_owned(),
                            name,
                            modified_ms,
                        });
                }
                hashed_count += 1;
                if hashed_count >= total_to_hash
                    || last_emit.elapsed() >= Duration::from_millis(65)
                {
                    last_emit = Instant::now();
                    let _ = on_progress.send(ProgressPayload {
                        current: hashed_count,
                        total: total_to_hash.max(1),
                        message: path
                            .file_name()
                            .and_then(|s| s.to_str())
                            .unwrap_or("")
                            .to_string(),
                        phase: "hash".to_string(),
                    });
                }
            }
        }

        let mut groups = Vec::new();
        let mut total_wasted_bytes = 0u64;
        for ((file_size, blake3_hex), mut files) in by_hash {
            if files.len() < 2 {
                continue;
            }
            files.sort_by(|a, b| a.path.cmp(&b.path));
            let wasted_bytes = file_size.saturating_mul((files.len() - 1) as u64);
            total_wasted_bytes = total_wasted_bytes.saturating_add(wasted_bytes);
            groups.push(DuplicateGroup {
                blake3_hex,
                file_size,
                wasted_bytes,
                files,
            });
        }

        groups.sort_by(|a, b| b.wasted_bytes.cmp(&a.wasted_bytes));

        DuplicateScanResult {
            ok: true,
            cancelled: false,
            groups,
            scanned_files,
            total_wasted_bytes,
            error: None,
        }
    })
    .await
    .map_err(|e| format!("Duplicate scan task failed: {}", e))
}

fn pre_overwrite_file(path: &Path) {
    if let Ok(meta) = fs::symlink_metadata(path) {
        if meta.is_file() {
            if let Ok(mut f) = OpenOptions::new().write(true).open(path) {
                let len = meta.len();
                let _ = f.seek(SeekFrom::Start(0));
                let buf = [0xAAu8; 64 * 1024];
                let mut rem = len;
                while rem > 0 {
                    let chunk = (rem as usize).min(buf.len());
                    if f.write_all(&buf[..chunk]).is_err() {
                        break;
                    }
                    rem -= chunk as u64;
                }
                let _ = f.flush();
                let _ = f.sync_all();
            }
        }
    }
}

#[tauri::command]
pub async fn shred_paths_cmd(
    paths: Vec<String>,
    passes: Option<u32>,
) -> Result<ShredResult, String> {
    let extra_passes = passes.unwrap_or(1).clamp(1, 7).saturating_sub(1);
    tauri::async_runtime::spawn_blocking(move || {
        let pbs: Vec<PathBuf> = paths.into_iter().map(PathBuf::from).collect();
        for _ in 0..extra_passes {
            for p in &pbs {
                pre_overwrite_file(p);
            }
        }
        let (shredded_count, failed_count) = shred::shred_paths(&pbs);
        ShredResult {
            ok: failed_count == 0,
            shredded_count,
            failed_count,
            error: if failed_count > 0 {
                Some(format!("{} item(s) could not be shredded", failed_count))
            } else {
                None
            },
        }
    })
    .await
    .map_err(|e| format!("Shred task failed: {}", e))
}
