use std::collections::HashMap;
use std::fs;
use std::path::{Component, Path, PathBuf};
use std::sync::atomic::Ordering;
use std::sync::{Arc, Mutex};
use std::time::{Duration, Instant, SystemTime, UNIX_EPOCH};

use base64::Engine as _;
use rpr_core::archive::{self, CANCELLED_ERR_MARKER};
use rpr_core::models::CompressionMode;
use rpr_core::recovery;
use rpr_core::shred;
use tauri::ipc::Channel;
use tauri::State;

use crate::models::{
    CompressProRequest, CompressProResult, ExtractProResult, ListArchiveResult, ProgressPayload,
    ReadEntryTextResult, RepairArchiveResult, TestArchiveResult,
};
use crate::state::AppState;

fn make_progress_cb<'a>(
    channel: &'a Channel<ProgressPayload>,
    cancel_flag: &'a Arc<std::sync::atomic::AtomicBool>,
    phase: &'a str,
    last_emit: &'a mut Instant,
) -> impl FnMut(u64, u64, &str) -> bool + 'a {
    move |cur: u64, tot: u64, name: &str| {
        if cancel_flag.load(Ordering::Relaxed) {
            return false;
        }
        let is_final = tot > 0 && cur >= tot;
        if is_final || last_emit.elapsed() >= Duration::from_millis(65) {
            *last_emit = Instant::now();
            let _ = channel.send(ProgressPayload {
                current: cur,
                total: tot,
                message: name.to_string(),
                phase: phase.to_string(),
            });
        }
        true
    }
}

fn is_root_path(path: &Path) -> bool {
    !path
        .components()
        .any(|c| matches!(c, Component::Normal(_)))
}

fn filter_safe_delete_paths(
    inputs: &[PathBuf],
    outcome_output: &Path,
    requested_output: &Path,
) -> Vec<PathBuf> {
    let out_canon = fs::canonicalize(outcome_output).ok();
    let req_out_canon = fs::canonicalize(requested_output).ok();

    let mut safe = Vec::new();
    for p in inputs {
        if fs::symlink_metadata(p).is_err() || is_root_path(p) {
            continue;
        }
        if let Ok(pc) = fs::canonicalize(p) {
            if is_root_path(&pc) {
                continue;
            }
            let overlaps_output = |out: &Path| out == pc || out.starts_with(&pc);
            if out_canon.as_deref().is_some_and(overlaps_output)
                || req_out_canon.as_deref().is_some_and(overlaps_output)
            {
                continue;
            }
        }
        safe.push(p.clone());
    }
    safe
}

#[tauri::command]
pub async fn compress_pro_cmd(
    request: CompressProRequest,
    state: State<'_, AppState>,
    on_progress: Channel<ProgressPayload>,
) -> Result<CompressProResult, String> {
    state.cancel_flag.store(false, Ordering::SeqCst);
    let cancel = Arc::clone(&state.cancel_flag);

    let res = tauri::async_runtime::spawn_blocking(move || {
        let inputs: Vec<PathBuf> = request.input_paths.into_iter().map(PathBuf::from).collect();
        let mode = CompressionMode::from(request.mode);
        let delete_after = request.delete_source_after_verify;
        let shred_sources = request.shred_source_files;
        // Never delete source files without integrity verification
        let effective_auto_verify = request.auto_verify || delete_after;
        let requested_output = PathBuf::from(&request.output_path);

        let comp_res = {
            let mut last_emit = Instant::now() - Duration::from_millis(200);
            let mut cb = make_progress_cb(&on_progress, &cancel, "compress", &mut last_emit);

            archive::compress_pro(
                &inputs,
                &requested_output,
                &request.format,
                mode,
                request.password.as_deref(),
                request.split_size_bytes,
                request.recovery_percent,
                effective_auto_verify,
                Some(&mut cb),
            )
        };

        comp_res.map(|outcome| {
            let mut deleted_source_count: Option<usize> = None;
            if delete_after && outcome.verified && !cancel.load(Ordering::Relaxed) {
                let safe_paths =
                    filter_safe_delete_paths(&inputs, &outcome.output_path, &requested_output);
                if !safe_paths.is_empty() {
                    if shred_sources {
                        let _ = on_progress.send(ProgressPayload {
                            current: 0,
                            total: safe_paths.len() as u64,
                            message: "Shredding source files...".to_string(),
                            phase: "shred".to_string(),
                        });
                        let (shredded, _failed) = shred::shred_paths(&safe_paths);
                        deleted_source_count = Some(shredded);
                    } else {
                        let mut deleted = 0usize;
                        for p in &safe_paths {
                            let removed = if let Ok(meta) = fs::symlink_metadata(p) {
                                if meta.is_dir() {
                                    fs::remove_dir_all(p).is_ok()
                                } else {
                                    fs::remove_file(p).is_ok()
                                }
                            } else {
                                false
                            };
                            if removed {
                                deleted += 1;
                            }
                        }
                        deleted_source_count = Some(deleted);
                    }
                }
            }
            (outcome, deleted_source_count)
        })
    })
    .await
    .map_err(|e| format!("Compression task failed: {}", e))?;

    match res {
        Ok((outcome, deleted_source_count)) => {
            let out_p = outcome.output_path.to_string_lossy().into_owned();
            state.add_recent_archive(&out_p);
            Ok(CompressProResult {
                ok: true,
                cancelled: false,
                output_path: Some(out_p),
                file_count: Some(outcome.file_count),
                output_size: Some(outcome.output_size),
                split_count: Some(outcome.split_count),
                recovery_path: outcome
                    .recovery_path
                    .map(|p| p.to_string_lossy().into_owned()),
                recovery_embedded: outcome.recovery_embedded,
                dedup_saved_bytes: outcome.dedup_saved_bytes,
                verified: outcome.verified,
                deleted_source_count,
                error: None,
            })
        }
        Err(e) => {
            let msg = e.to_string();
            let cancelled = msg.contains(CANCELLED_ERR_MARKER);
            Ok(CompressProResult {
                ok: false,
                cancelled,
                output_path: None,
                file_count: None,
                output_size: None,
                split_count: None,
                recovery_path: None,
                recovery_embedded: None,
                dedup_saved_bytes: None,
                verified: false,
                deleted_source_count: None,
                error: Some(if cancelled {
                    "Operation cancelled by user".to_string()
                } else {
                    msg
                }),
            })
        }
    }
}

#[tauri::command]
pub async fn list_archive_cmd(
    path: String,
    password: Option<String>,
    state: State<'_, AppState>,
) -> Result<ListArchiveResult, String> {
    let path_for_recent = path.clone();
    let res = tauri::async_runtime::spawn_blocking(move || {
        archive::list_archive(Path::new(&path), password.as_deref())
    })
    .await
    .map_err(|e| format!("List archive task failed: {}", e))?;

    match res {
        Ok((info, entries)) => {
            state.add_recent_archive(&path_for_recent);
            Ok(ListArchiveResult {
                ok: true,
                info: Some(info),
                entries,
                error: None,
            })
        }
        Err(e) => Ok(ListArchiveResult {
            ok: false,
            info: None,
            entries: Vec::new(),
            error: Some(e.to_string()),
        }),
    }
}

#[tauri::command]
pub async fn extract_all_cmd(
    path: String,
    dest_dir: String,
    password: Option<String>,
    auto_heal: bool,
    overwrite: bool,
    state: State<'_, AppState>,
    on_progress: Channel<ProgressPayload>,
) -> Result<ExtractProResult, String> {
    state.cancel_flag.store(false, Ordering::SeqCst);
    let cancel = Arc::clone(&state.cancel_flag);
    let path_for_recent = path.clone();
    let dest_for_resp = dest_dir.clone();

    let res = tauri::async_runtime::spawn_blocking(move || {
        let mut last_emit = Instant::now() - Duration::from_millis(200);
        let mut cb = make_progress_cb(&on_progress, &cancel, "extract", &mut last_emit);

        archive::extract_all_pro(
            Path::new(&path),
            Path::new(&dest_dir),
            password.as_deref(),
            auto_heal,
            overwrite,
            Some(&mut cb),
        )
    })
    .await
    .map_err(|e| format!("Extraction task failed: {}", e))?;

    match res {
        Ok(outcome) => {
            state.add_recent_archive(&path_for_recent);
            Ok(ExtractProResult {
                ok: true,
                cancelled: false,
                extracted_count: Some(outcome.extracted_count),
                extracted_path: Some(dest_for_resp),
                healed: outcome.healed,
                heal_message: outcome.heal_message,
                error: None,
            })
        }
        Err(e) => {
            let msg = e.to_string();
            let cancelled = msg.contains(CANCELLED_ERR_MARKER);
            Ok(ExtractProResult {
                ok: false,
                cancelled,
                extracted_count: None,
                extracted_path: None,
                healed: false,
                heal_message: None,
                error: Some(if cancelled {
                    "Operation cancelled by user".to_string()
                } else {
                    msg
                }),
            })
        }
    }
}

#[tauri::command]
pub async fn extract_single_cmd(
    path: String,
    entry_path: String,
    dest_dir: String,
    password: Option<String>,
) -> Result<String, String> {
    tauri::async_runtime::spawn_blocking(move || {
        archive::extract_single_entry(
            Path::new(&path),
            &entry_path,
            Path::new(&dest_dir),
            password.as_deref(),
        )
        .map(|p| p.to_string_lossy().into_owned())
        .map_err(|e| e.to_string())
    })
    .await
    .map_err(|e| format!("Extract entry task failed: {}", e))?
}

#[tauri::command]
pub async fn read_entry_text_cmd(
    path: String,
    entry_path: String,
    password: Option<String>,
    max_bytes: Option<usize>,
) -> Result<ReadEntryTextResult, String> {
    let limit = max_bytes.unwrap_or(512 * 1024);
    let res = tauri::async_runtime::spawn_blocking(move || {
        archive::read_entry_text(Path::new(&path), &entry_path, password.as_deref(), limit)
    })
    .await
    .map_err(|e| format!("Read text task failed: {}", e))?;

    match res {
        Ok((text, truncated)) => Ok(ReadEntryTextResult {
            ok: true,
            text: Some(text),
            truncated,
            error: None,
        }),
        Err(e) => Ok(ReadEntryTextResult {
            ok: false,
            text: None,
            truncated: false,
            error: Some(e.to_string()),
        }),
    }
}

#[tauri::command]
pub async fn read_entry_preview_image_cmd(
    path: String,
    entry_path: String,
    password: Option<String>,
) -> Result<String, String> {
    tauri::async_runtime::spawn_blocking(move || {
        let stamp = SystemTime::now()
            .duration_since(UNIX_EPOCH)
            .map(|d| d.as_nanos())
            .unwrap_or(0);
        let tmp_dir = std::env::temp_dir().join(format!("rzy_img_{}_{}", std::process::id(), stamp));
        let extracted = archive::extract_single_entry(
            Path::new(&path),
            &entry_path,
            &tmp_dir,
            password.as_deref(),
        )
        .map_err(|e| {
            let _ = fs::remove_dir_all(&tmp_dir);
            e.to_string()
        })?;

        let meta = fs::metadata(&extracted).map_err(|e| {
            let _ = fs::remove_dir_all(&tmp_dir);
            e.to_string()
        })?;
        if meta.len() > 15 * 1024 * 1024 {
            let _ = fs::remove_dir_all(&tmp_dir);
            return Err("Image preview exceeds 15 MB limit".to_string());
        }

        let bytes = fs::read(&extracted).map_err(|e| {
            let _ = fs::remove_dir_all(&tmp_dir);
            e.to_string()
        })?;
        let _ = fs::remove_dir_all(&tmp_dir);

        let ext = Path::new(&entry_path)
            .extension()
            .and_then(|e| e.to_str())
            .unwrap_or("")
            .to_ascii_lowercase();
        let mime = match ext.as_str() {
            "png" => "image/png",
            "jpg" | "jpeg" => "image/jpeg",
            "webp" => "image/webp",
            "gif" => "image/gif",
            "bmp" => "image/bmp",
            "svg" => "image/svg+xml",
            "ico" => "image/x-icon",
            _ => "application/octet-stream",
        };
        let encoded = base64::engine::general_purpose::STANDARD.encode(bytes);
        Ok(format!("data:{};base64,{}", mime, encoded))
    })
    .await
    .map_err(|e| format!("Image preview task failed: {}", e))?
}

#[tauri::command]
pub async fn extract_selected_cmd(
    archive_path: String,
    entry_paths: Vec<String>,
    dest_dir: String,
    password: Option<String>,
    overwrite: bool,
) -> Result<Vec<String>, String> {
    tauri::async_runtime::spawn_blocking(move || {
        archive::extract_selected_entries(
            Path::new(&archive_path),
            &entry_paths,
            Path::new(&dest_dir),
            password.as_deref(),
            overwrite,
        )
    })
    .await
    .map_err(|e| format!("Extract selected task failed: {}", e))?
}

async fn modify_archive_inner(
    path: String,
    add_paths: Vec<String>,
    delete_entries: Vec<String>,
    rename_map: HashMap<String, String>,
    password: Option<String>,
) -> Result<usize, String> {
    tauri::async_runtime::spawn_blocking(move || {
        let adds: Vec<PathBuf> = add_paths.into_iter().map(PathBuf::from).collect();
        archive::modify_archive(
            Path::new(&path),
            &adds,
            &delete_entries,
            &rename_map,
            password.as_deref(),
        )
        .map_err(|e| e.to_string())
    })
    .await
    .map_err(|e| format!("Modify archive task failed: {}", e))?
}

#[tauri::command]
pub async fn modify_archive_cmd(
    path: String,
    add_paths: Vec<String>,
    delete_entries: Vec<String>,
    rename_map: HashMap<String, String>,
    password: Option<String>,
) -> Result<usize, String> {
    modify_archive_inner(path, add_paths, delete_entries, rename_map, password).await
}

#[tauri::command]
pub async fn modify_zip_cmd(
    path: String,
    add_paths: Vec<String>,
    delete_entries: Vec<String>,
    rename_map: HashMap<String, String>,
    password: Option<String>,
) -> Result<usize, String> {
    modify_archive_inner(path, add_paths, delete_entries, rename_map, password).await
}

#[tauri::command]
pub async fn test_archive_cmd(
    path: String,
    password: Option<String>,
) -> Result<TestArchiveResult, String> {
    let res = tauri::async_runtime::spawn_blocking(move || {
        archive::test_archive(Path::new(&path), password.as_deref())
    })
    .await
    .map_err(|e| format!("Test archive task failed: {}", e))?;

    match res {
        Ok(checked) => Ok(TestArchiveResult {
            ok: true,
            valid: true,
            checked_files: checked,
            error: None,
        }),
        Err(e) => Ok(TestArchiveResult {
            ok: false,
            valid: false,
            checked_files: 0,
            error: Some(e.to_string()),
        }),
    }
}

#[tauri::command]
pub async fn repair_archive_cmd(path: String) -> Result<RepairArchiveResult, String> {
    let res = tauri::async_runtime::spawn_blocking(move || {
        archive::repair_archive(Path::new(&path))
    })
    .await
    .map_err(|e| format!("Repair archive task failed: {}", e))?;

    match res {
        Ok(stats) => Ok(RepairArchiveResult {
            ok: true,
            repaired_shards: stats.repaired_shards,
            total_stripes: stats.total_stripes,
            error: None,
        }),
        Err(e) => Ok(RepairArchiveResult {
            ok: false,
            repaired_shards: 0,
            total_stripes: 0,
            error: Some(e.to_string()),
        }),
    }
}

#[tauri::command]
pub async fn generate_recovery_cmd(
    path: String,
    recovery_percent: i32,
) -> Result<Option<String>, String> {
    tauri::async_runtime::spawn_blocking(move || {
        recovery::generate_recovery_record(Path::new(&path), recovery_percent)
            .map(|opt| opt.map(|p| p.to_string_lossy().into_owned()))
            .map_err(|e| e.to_string())
    })
    .await
    .map_err(|e| format!("Generate recovery task failed: {}", e))?
}

#[tauri::command]
pub async fn convert_to_rzx_cmd(
    source_path: String,
    output_path: String,
    mode: i32,
    password: Option<String>,
    recovery_percent: i32,
    state: State<'_, AppState>,
    on_progress: Channel<ProgressPayload>,
) -> Result<CompressProResult, String> {
    state.cancel_flag.store(false, Ordering::SeqCst);
    let cancel = Arc::clone(&state.cancel_flag);

    let res = tauri::async_runtime::spawn_blocking(move || -> Result<archive::CompressProOutcome, String> {
        let stamp = SystemTime::now()
            .duration_since(UNIX_EPOCH)
            .map(|d| d.as_nanos())
            .unwrap_or(0);
        let tmp_dir = std::env::temp_dir().join(format!("rzy_conv_{}_{}", std::process::id(), stamp));
        fs::create_dir_all(&tmp_dir).map_err(|e| e.to_string())?;

        let mut last_emit = Instant::now() - Duration::from_millis(200);
        let extract_res = {
            let mut cb = make_progress_cb(&on_progress, &cancel, "extract", &mut last_emit);
            archive::extract_all_pro(
                Path::new(&source_path),
                &tmp_dir,
                password.as_deref(),
                true,
                true,
                Some(&mut cb),
            )
        };
        if let Err(e) = extract_res {
            let _ = fs::remove_dir_all(&tmp_dir);
            return Err(e.to_string());
        }

        let mut top_inputs = Vec::new();
        for item in fs::read_dir(&tmp_dir).map_err(|e| e.to_string())? {
            if let Ok(entry) = item {
                top_inputs.push(entry.path());
            }
        }
        if top_inputs.is_empty() {
            let _ = fs::remove_dir_all(&tmp_dir);
            return Err("Source archive has no extractable items".to_string());
        }

        let mut last_emit2 = Instant::now() - Duration::from_millis(200);
        let comp_res = {
            let mut cb2 = make_progress_cb(&on_progress, &cancel, "compress", &mut last_emit2);
            archive::compress_pro(
                &top_inputs,
                Path::new(&output_path),
                "rzx",
                CompressionMode::from(mode),
                password.as_deref(),
                0,
                recovery_percent,
                true,
                Some(&mut cb2),
            )
        };
        let _ = fs::remove_dir_all(&tmp_dir);
        comp_res.map_err(|e| e.to_string())
    })
    .await
    .map_err(|e| format!("Convert to .rzx task failed: {}", e))?;

    match res {
        Ok(outcome) => {
            let out_p = outcome.output_path.to_string_lossy().into_owned();
            state.add_recent_archive(&out_p);
            Ok(CompressProResult {
                ok: true,
                cancelled: false,
                output_path: Some(out_p),
                file_count: Some(outcome.file_count),
                output_size: Some(outcome.output_size),
                split_count: Some(outcome.split_count),
                recovery_path: None,
                recovery_embedded: outcome.recovery_embedded,
                dedup_saved_bytes: outcome.dedup_saved_bytes,
                verified: outcome.verified,
                deleted_source_count: None,
                error: None,
            })
        }
        Err(e) => {
            let msg = e.to_string();
            let cancelled = msg.contains(CANCELLED_ERR_MARKER);
            Ok(CompressProResult {
                ok: false,
                cancelled,
                output_path: None,
                file_count: None,
                output_size: None,
                split_count: None,
                recovery_path: None,
                recovery_embedded: None,
                dedup_saved_bytes: None,
                verified: false,
                deleted_source_count: None,
                error: Some(if cancelled {
                    "Operation cancelled by user".to_string()
                } else {
                    msg
                }),
            })
        }
    }
}

#[tauri::command]
#[allow(clippy::too_many_arguments)]
pub async fn convert_archive_cmd(
    src_path: String,
    dest_path: String,
    target_format: String,
    mode: u8,
    src_password: Option<String>,
    dst_password: Option<String>,
    recovery_percent: u8,
    delete_source_after_verify: bool,
    state: State<'_, AppState>,
    on_progress: Channel<ProgressPayload>,
) -> Result<CompressProResult, String> {
    state.cancel_flag.store(false, Ordering::SeqCst);
    let cancel = Arc::clone(&state.cancel_flag);

    let res = tauri::async_runtime::spawn_blocking(move || {
        let last_emit = Mutex::new(Instant::now() - Duration::from_millis(200));
        let cb = |cur: u64, tot: u64, name: &str| {
            let is_final = tot > 0 && cur >= tot;
            let should_emit = if is_final {
                true
            } else if let Ok(mut guard) = last_emit.lock() {
                if guard.elapsed() >= Duration::from_millis(65) {
                    *guard = Instant::now();
                    true
                } else {
                    false
                }
            } else {
                false
            };

            if should_emit {
                let phase = if name == "verified" {
                    "verify"
                } else if cur < 50 {
                    "extract"
                } else {
                    "compress"
                };
                let _ = on_progress.send(ProgressPayload {
                    current: cur,
                    total: tot,
                    message: name.to_string(),
                    phase: phase.to_string(),
                });
            }
        };

        archive::convert_archive(
            Path::new(&src_path),
            Path::new(&dest_path),
            &target_format,
            CompressionMode::from(mode as i32),
            src_password.as_deref(),
            dst_password.as_deref(),
            recovery_percent,
            delete_source_after_verify,
            Some(&cb),
            Some(cancel.as_ref()),
        )
    })
    .await
    .map_err(|e| format!("Convert archive task failed: {}", e))?;

    match res {
        Ok(resp) => {
            if resp.ok && !resp.cancelled {
                if let Some(ref out_p) = resp.output_path {
                    state.add_recent_archive(out_p);
                }
            }
            Ok(CompressProResult {
                ok: resp.ok,
                cancelled: resp.cancelled,
                output_path: resp.output_path,
                file_count: resp.file_count,
                output_size: resp.output_size,
                split_count: resp.split_count,
                recovery_path: resp.recovery_path,
                recovery_embedded: resp.recovery_embedded,
                dedup_saved_bytes: resp.dedup_saved_bytes,
                verified: resp.verified,
                deleted_source_count: None,
                error: resp.error,
            })
        }
        Err(msg) => {
            let cancelled = msg.contains(CANCELLED_ERR_MARKER);
            Ok(CompressProResult {
                ok: false,
                cancelled,
                output_path: None,
                file_count: None,
                output_size: None,
                split_count: None,
                recovery_path: None,
                recovery_embedded: None,
                dedup_saved_bytes: None,
                verified: false,
                deleted_source_count: None,
                error: Some(if cancelled {
                    "Operation cancelled by user".to_string()
                } else {
                    msg
                }),
            })
        }
    }
}

#[tauri::command]
pub fn cancel_active_job_cmd(state: State<'_, AppState>) {
    state.cancel_flag.store(true, Ordering::SeqCst);
}
