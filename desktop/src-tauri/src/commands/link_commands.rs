use std::collections::HashMap;
use std::fs;
use std::path::PathBuf;
use std::sync::atomic::Ordering;
use std::sync::{Arc, Mutex};
use std::time::{Duration, Instant};

use rpr_core::archive::CANCELLED_ERR_MARKER;
use rpr_core::link::{
    self, DiscoveredDevice, LinkConfig, LinkEvent, RemoteArchiveItem, TransferRecord, TrustedPeer,
};
use rpr_core::models::ArchiveEntry;
use tauri::ipc::Channel;
use tauri::{AppHandle, Emitter, Manager, State};

use crate::models::{LinkStatusResponse, ProgressPayload};
use crate::state::AppState;

fn load_peer_secrets(config_dir: &PathBuf) -> HashMap<String, String> {
    let path = config_dir.join("peer_secrets.json");
    fs::read_to_string(path)
        .ok()
        .and_then(|s| serde_json::from_str(&s).ok())
        .unwrap_or_default()
}

fn save_peer_secret(config_dir: &PathBuf, addr: &str, secret_hex: &str) {
    if secret_hex.trim().is_empty() {
        return;
    }
    let mut map = load_peer_secrets(config_dir);
    map.insert(addr.trim().to_string(), secret_hex.trim().to_string());
    if let Ok(json) = serde_json::to_string_pretty(&map) {
        let _ = fs::write(config_dir.join("peer_secrets.json"), json);
    }
}

fn resolve_secret(state: &AppState, addr: &str, provided: &str) -> String {
    let trimmed = provided.trim();
    if !trimmed.is_empty() {
        return trimmed.to_string();
    }
    let map = load_peer_secrets(&state.config_dir);
    if let Some(found) = map.get(addr.trim()) {
        if !found.trim().is_empty() {
            return found.clone();
        }
    }
    state.link_config.lock().unwrap().secret_hex.clone()
}

#[tauri::command]
pub fn get_link_status_cmd(state: State<'_, AppState>) -> LinkStatusResponse {
    state.link_status_snapshot()
}

#[tauri::command]
pub async fn start_link_server_cmd(
    config: Option<LinkConfig>,
    app: AppHandle,
) -> Result<LinkStatusResponse, String> {
    tauri::async_runtime::spawn_blocking(move || {
        app.state::<AppState>().start_link_server_internal(config)
    })
    .await
    .map_err(|e| format!("Start link server task failed: {}", e))?
}

#[tauri::command]
pub async fn stop_link_server_cmd(app: AppHandle) -> Result<LinkStatusResponse, String> {
    tauri::async_runtime::spawn_blocking(move || {
        app.state::<AppState>().stop_link_server_internal()
    })
    .await
    .map_err(|e| format!("Stop link server task failed: {}", e))
}

#[tauri::command]
pub async fn update_link_config_cmd(
    mut config: LinkConfig,
    app: AppHandle,
) -> Result<LinkStatusResponse, String> {
    tauri::async_runtime::spawn_blocking(move || {
        let state = app.state::<AppState>();
        let prev = state.link_config.lock().unwrap().clone();
        if config.pin.trim().is_empty() {
            config.pin = prev.pin.clone();
        }
        if config.secret_hex.trim().is_empty() {
            config.secret_hex = prev.secret_hex.clone();
        }
        if config.device_name.trim().is_empty() {
            config.device_name = prev.device_name.clone();
        }
        if config.save_dir.trim().is_empty() {
            config.save_dir = prev.save_dir.clone();
        }

        *state.link_config.lock().unwrap() = config.clone();
        state.save_link_config(&config);

        let needs_restart = prev.allow_lan != config.allow_lan;
        let is_running = state.link_server.lock().unwrap().is_some();

        if is_running {
            if needs_restart {
                return state.start_link_server_internal(Some(config));
            }
            if let Some(srv) = state.link_server.lock().unwrap().as_ref() {
                srv.update_config(config);
            }
        }
        Ok(state.link_status_snapshot())
    })
    .await
    .map_err(|e| format!("Update link config task failed: {}", e))?
}

#[tauri::command]
pub async fn regenerate_link_credentials_cmd(
    app: AppHandle,
) -> Result<LinkStatusResponse, String> {
    tauri::async_runtime::spawn_blocking(move || {
        let state = app.state::<AppState>();
        let mut cfg = state.link_config.lock().unwrap().clone();
        cfg.pin.clear();
        cfg.secret_hex.clear();
        state.start_link_server_internal(Some(cfg))
    })
    .await
    .map_err(|e| format!("Regenerate credentials task failed: {}", e))?
}

#[tauri::command]
pub async fn discover_phones_cmd(timeout_ms: Option<u64>) -> Result<Vec<DiscoveredDevice>, String> {
    let ms = timeout_ms.unwrap_or(1100);
    tauri::async_runtime::spawn_blocking(move || link::discover_lan_devices(ms))
        .await
        .map_err(|e| format!("Discovery task failed: {}", e))
}

#[tauri::command]
pub async fn pair_phone_cmd(
    addr: String,
    pin: String,
    secret_hex: Option<String>,
    state: State<'_, AppState>,
) -> Result<TrustedPeer, String> {
    let cfg = state.link_config.lock().unwrap().clone();
    let my_dev_id = state.link_status_snapshot().pairing_info.device_id;
    let provided_secret = secret_hex.unwrap_or_default();

    let (peer, peer_secret) = tauri::async_runtime::spawn_blocking(move || {
        link::pair_with_peer_with_secret(
            &addr,
            &pin,
            &provided_secret,
            &my_dev_id,
            &cfg.device_name,
        )
        .map_err(|e| e.to_string())
    })
    .await
    .map_err(|e| format!("Pair task failed: {}", e))??;

    save_peer_secret(&state.config_dir, &peer.last_addr, &peer_secret);
    state.upsert_trusted_peer(peer.clone());
    let _ = state.app_handle.emit("link-event", &LinkEvent::PeerPaired(peer.clone()));
    Ok(peer)
}

#[tauri::command]
pub async fn ping_phone_cmd(
    addr: String,
    secret_hex: String,
    state: State<'_, AppState>,
) -> Result<serde_json::Value, String> {
    let resolved_secret = resolve_secret(&state, &addr, &secret_hex);
    tauri::async_runtime::spawn_blocking(move || {
        link::ping_peer(&addr, &resolved_secret).map_err(|e| e.to_string())
    })
    .await
    .map_err(|e| format!("Ping task failed: {}", e))?
}

#[tauri::command]
pub async fn send_files_to_phone_cmd(
    addr: String,
    secret_hex: String,
    paths: Vec<String>,
    auto_pack_rzx: bool,
    route: String,
    state: State<'_, AppState>,
    on_progress: Channel<ProgressPayload>,
) -> Result<Vec<TransferRecord>, String> {
    state.cancel_flag.store(false, Ordering::SeqCst);
    let cancel = Arc::clone(&state.cancel_flag);
    let resolved_secret = resolve_secret(&state, &addr, &secret_hex);
    let my_name = state.link_config.lock().unwrap().device_name.clone();

    let res = tauri::async_runtime::spawn_blocking(move || {
        let last_emit = Mutex::new(Instant::now() - Duration::from_millis(200));
        let cb = |cur: u64, tot: u64, name: &str| {
            let is_final = tot > 0 && cur >= tot;
            if let Ok(mut guard) = last_emit.lock() {
                if is_final || guard.elapsed() >= Duration::from_millis(65) {
                    *guard = Instant::now();
                    let _ = on_progress.send(ProgressPayload {
                        current: cur,
                        total: tot,
                        message: name.to_string(),
                        phase: "transfer".to_string(),
                    });
                }
            }
        };

        link::send_files_to_peer(
            &addr,
            &resolved_secret,
            &my_name,
            &paths,
            auto_pack_rzx,
            &route,
            Some(&cb),
            Some(cancel.as_ref()),
        )
        .map_err(|e| {
            let msg = e.to_string();
            if msg.contains(CANCELLED_ERR_MARKER) {
                "Transfer cancelled by user".to_string()
            } else {
                msg
            }
        })
    })
    .await
    .map_err(|e| format!("Send files task failed: {}", e))??;

    state.record_outgoing_transfers(res.clone());
    if let Some(last) = res.last() {
        let _ = state
            .app_handle
            .emit("link-event", &LinkEvent::TransferCompleted(last.clone()));
    }
    Ok(res)
}

#[tauri::command]
pub async fn list_remote_archives_cmd(
    addr: String,
    secret_hex: String,
    state: State<'_, AppState>,
) -> Result<Vec<RemoteArchiveItem>, String> {
    let resolved_secret = resolve_secret(&state, &addr, &secret_hex);
    tauri::async_runtime::spawn_blocking(move || {
        link::list_remote_archives(&addr, &resolved_secret).map_err(|e| e.to_string())
    })
    .await
    .map_err(|e| format!("Remote archive list task failed: {}", e))?
}

#[tauri::command]
pub async fn peek_remote_archive_cmd(
    addr: String,
    secret_hex: String,
    archive_path: String,
    password: Option<String>,
    state: State<'_, AppState>,
) -> Result<Vec<ArchiveEntry>, String> {
    let resolved_secret = resolve_secret(&state, &addr, &secret_hex);
    tauri::async_runtime::spawn_blocking(move || {
        link::peek_remote_archive(&addr, &resolved_secret, &archive_path, password.as_deref())
            .map_err(|e| e.to_string())
    })
    .await
    .map_err(|e| format!("Remote peek task failed: {}", e))?
}

#[tauri::command]
pub async fn pull_remote_entry_cmd(
    addr: String,
    secret_hex: String,
    archive_path: String,
    entry_path: String,
    dest_dir: String,
    password: Option<String>,
    state: State<'_, AppState>,
) -> Result<String, String> {
    let resolved_secret = resolve_secret(&state, &addr, &secret_hex);
    tauri::async_runtime::spawn_blocking(move || {
        link::pull_remote_entry(
            &addr,
            &resolved_secret,
            &archive_path,
            &entry_path,
            &dest_dir,
            password.as_deref(),
        )
        .map_err(|e| e.to_string())
    })
    .await
    .map_err(|e| format!("Remote pull task failed: {}", e))?
}

#[tauri::command]
pub fn forget_trusted_peer_cmd(device_id: String, state: State<'_, AppState>) -> LinkStatusResponse {
    state.remove_trusted_peer(&device_id);
    state.link_status_snapshot()
}
