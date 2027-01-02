use std::fs;
use std::path::PathBuf;
use std::process::Stdio;
use std::sync::atomic::{AtomicU64, Ordering};
use std::time::{Duration, Instant, SystemTime, UNIX_EPOCH};

use serde::{Deserialize, Serialize};
use tauri::{AppHandle, Emitter, Manager};

use crate::commands::addons_commands::{
    resolve_addon_exe, resolve_apollo_exe, resolve_legacy_sunshine_exe, silent_cmd,
};
use crate::state::AppState;

static TEMP_SEQ: AtomicU64 = AtomicU64::new(1);

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct RemoteHubStatus {
    pub link_server_running: bool,
    pub lan_ips: Vec<String>,
    pub tailscale_installed: bool,
    pub tailscale_connected: bool,
    pub tailscale_ip: Option<String>,
    pub sunshine_installed: bool,
    pub sunshine_running: bool,
    pub stream_host_name: String,
    pub rustdesk_installed: bool,
    pub rustdesk_running: bool,
    pub mirror_running: bool,
}

#[derive(Debug, Clone)]
struct StreamHostInfo {
    name: &'static str,
    service_name: &'static str,
    installed: bool,
    svc_installed: bool,
    svc_running: bool,
    proc_running: bool,
    exe_path: Option<PathBuf>,
}

#[derive(Debug, Clone, Deserialize)]
#[serde(rename_all = "camelCase", default)]
pub struct HubServiceSelection {
    pub link_server: bool,
    pub tailscale: bool,
    pub sunshine: bool,
    pub rustdesk: bool,
    pub mirror: bool,
}

impl Default for HubServiceSelection {
    fn default() -> Self {
        Self {
            link_server: true,
            tailscale: true,
            sunshine: true,
            rustdesk: true,
            mirror: true,
        }
    }
}

fn unique_temp_path(prefix: &str, ext: &str) -> PathBuf {
    let ts = SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_nanos())
        .unwrap_or(0);
    let seq = TEMP_SEQ.fetch_add(1, Ordering::Relaxed);
    let pid = std::process::id();
    std::env::temp_dir().join(format!("{prefix}-{pid}-{ts}-{seq}.{ext}"))
}

pub(crate) fn find_tailscale_exe() -> Option<PathBuf> {
    #[cfg(target_os = "windows")]
    {
        let mut candidates = vec![PathBuf::from(r"C:\Program Files\Tailscale\tailscale.exe")];
        if let Some(pf) = std::env::var_os("ProgramFiles") {
            candidates.push(PathBuf::from(pf).join("Tailscale").join("tailscale.exe"));
        }
        if let Some(pf86) = std::env::var_os("ProgramFiles(x86)") {
            candidates.push(PathBuf::from(pf86).join("Tailscale").join("tailscale.exe"));
        }
        for c in candidates {
            if c.is_file() {
                return Some(c);
            }
        }
        let out = silent_cmd("where").arg("tailscale.exe").output().ok()?;
        if out.status.success() {
            let line = String::from_utf8_lossy(&out.stdout)
                .lines()
                .map(str::trim)
                .find(|l| !l.is_empty() && PathBuf::from(l).is_file())
                .map(PathBuf::from);
            if line.is_some() {
                return line;
            }
        }
        None
    }
    #[cfg(not(target_os = "windows"))]
    {
        None
    }
}

fn query_tailscale_cli_ip(ts_exe: &PathBuf) -> Option<String> {
    let out = silent_cmd(&ts_exe.to_string_lossy())
        .args(["ip", "-4"])
        .output()
        .ok()?;
    if !out.status.success() {
        return None;
    }
    String::from_utf8_lossy(&out.stdout)
        .lines()
        .map(str::trim)
        .find(|l| {
            let parts: Vec<&str> = l.split('.').collect();
            if parts.len() != 4 {
                return false;
            }
            if let (Ok(a), Ok(b)) = (parts[0].parse::<u8>(), parts[1].parse::<u8>()) {
                a == 100 && (64..=127).contains(&b)
            } else {
                false
            }
        })
        .map(ToOwned::to_owned)
}

#[cfg(target_os = "windows")]
pub(crate) fn query_windows_service(service_name: &str) -> (bool, bool) {
    let out = match silent_cmd("sc").args(["query", service_name]).output() {
        Ok(o) => o,
        Err(_) => return (false, false),
    };
    if !out.status.success() {
        return (false, false);
    }
    let text = String::from_utf8_lossy(&out.stdout).to_ascii_uppercase();
    let running = text.contains("RUNNING") || text.contains("START_PENDING");
    (true, running)
}

#[cfg(not(target_os = "windows"))]
pub(crate) fn query_windows_service(_service_name: &str) -> (bool, bool) {
    (false, false)
}

#[cfg(target_os = "windows")]
fn is_process_running(image_name: &str) -> bool {
    let filter = format!("IMAGENAME eq {image_name}");
    let out = match silent_cmd("tasklist")
        .args(["/FI", &filter, "/NH"])
        .output()
    {
        Ok(o) if o.status.success() => o,
        _ => return false,
    };
    let lower = String::from_utf8_lossy(&out.stdout).to_ascii_lowercase();
    lower.contains(&image_name.to_ascii_lowercase())
}

#[cfg(not(target_os = "windows"))]
fn is_process_running(_image_name: &str) -> bool {
    false
}

fn detect_stream_host(app: &AppHandle) -> StreamHostInfo {
    let (apollo_svc_installed, apollo_svc_running) = query_windows_service("ApolloService");
    let apollo_exe = resolve_apollo_exe(app);
    let apollo_installed = apollo_svc_installed || apollo_exe.is_some();

    if apollo_installed {
        let proc_running = is_process_running("apollo.exe") || is_process_running("sunshine.exe");
        return StreamHostInfo {
            name: "Apollo",
            service_name: "ApolloService",
            installed: true,
            svc_installed: apollo_svc_installed,
            svc_running: apollo_svc_running,
            proc_running,
            exe_path: apollo_exe,
        };
    }

    let (sunshine_svc_installed, sunshine_svc_running) = query_windows_service("SunshineService");
    let sunshine_exe = resolve_legacy_sunshine_exe(app);
    let sunshine_installed = sunshine_svc_installed || sunshine_exe.is_some();

    if sunshine_installed {
        let proc_running = is_process_running("sunshine.exe");
        return StreamHostInfo {
            name: "Sunshine",
            service_name: "SunshineService",
            installed: true,
            svc_installed: sunshine_svc_installed,
            svc_running: sunshine_svc_running,
            proc_running,
            exe_path: sunshine_exe,
        };
    }

    StreamHostInfo {
        name: "Apollo",
        service_name: "ApolloService",
        installed: false,
        svc_installed: false,
        svc_running: false,
        proc_running: is_process_running("apollo.exe") || is_process_running("sunshine.exe"),
        exe_path: None,
    }
}

pub(crate) fn collect_hub_status(app: &AppHandle) -> RemoteHubStatus {
    let (link_server_running, mirror_running) = match app.try_state::<AppState>() {
        Some(state) => {
            let link_on = state.link_server.lock().unwrap().is_some();
            let mirror_on = state.is_mirror_running_internal();
            (link_on, mirror_on)
        }
        None => (false, false),
    };

    let lan_ips = rpr_core::link::get_local_lan_ips();
    let tailscale_exe = find_tailscale_exe();
    let tailscale_installed = tailscale_exe.is_some();
    let tailscale_ip = rpr_core::link::detect_tailscale_ip()
        .or_else(|| tailscale_exe.as_ref().and_then(query_tailscale_cli_ip));
    let tailscale_connected = tailscale_ip.is_some();

    let host = detect_stream_host(app);
    let sunshine_installed = host.installed;
    let sunshine_running = host.svc_running || host.proc_running;

    let (rustdesk_svc_installed, rustdesk_svc_running) = query_windows_service("RustDesk");
    let rustdesk_installed =
        rustdesk_svc_installed || resolve_addon_exe(app, "rustdesk").is_some();
    let rustdesk_running = rustdesk_svc_running || is_process_running("rustdesk.exe");

    RemoteHubStatus {
        link_server_running,
        lan_ips,
        tailscale_installed,
        tailscale_connected,
        tailscale_ip,
        sunshine_installed,
        sunshine_running,
        stream_host_name: host.name.to_string(),
        rustdesk_installed,
        rustdesk_running,
        mirror_running,
    }
}

fn run_tailscale_toggle(ts_exe: &PathBuf, enabled: bool) -> Result<(), String> {
    let subcmd = if enabled { "up" } else { "down" };
    let mut child = silent_cmd(&ts_exe.to_string_lossy())
        .arg(subcmd)
        .stdout(Stdio::null())
        .stderr(Stdio::piped())
        .spawn()
        .map_err(|e| format!("Failed to run Tailscale CLI: {e}"))?;

    let deadline = Instant::now() + Duration::from_secs(8);
    loop {
        match child.try_wait() {
            Ok(Some(st)) => {
                if st.success() {
                    return Ok(());
                }
                let mut err_buf = String::new();
                if let Some(mut se) = child.stderr.take() {
                    use std::io::Read;
                    let _ = se.read_to_string(&mut err_buf);
                }
                let msg = err_buf.trim();
                return Err(if msg.is_empty() {
                    format!("Tailscale {subcmd} exited with {:?}", st.code())
                } else {
                    format!("Tailscale {subcmd} failed: {msg}")
                });
            }
            Ok(None) => {
                if Instant::now() >= deadline {
                    let _ = child.kill();
                    let _ = child.wait();
                    return Err(
                        "Tailscale needs sign-in or timed out — open Tailscale to complete login."
                            .to_string(),
                    );
                }
                std::thread::sleep(Duration::from_millis(120));
            }
            Err(e) => return Err(format!("Tailscale wait error: {e}")),
        }
    }
}

#[cfg(target_os = "windows")]
fn run_elevated_service_batch(commands: &[String]) -> Result<(), String> {
    if commands.is_empty() {
        return Ok(());
    }
    let ps1_path = unique_temp_path("rustyzip-hub", "ps1");
    let mut script = String::from("$ErrorActionPreference = 'Continue'\r\n");
    for line in commands {
        script.push_str(line);
        script.push_str("\r\n");
    }
    fs::write(&ps1_path, script)
        .map_err(|e| format!("Failed to create service script: {e}"))?;

    let escaped_ps1 = ps1_path.to_string_lossy().replace('\'', "''");
    let launcher = format!(
        "$p = Start-Process -FilePath 'powershell.exe' -Verb RunAs -Wait -PassThru -WindowStyle Hidden -ArgumentList @('-NoProfile','-ExecutionPolicy','Bypass','-File','{escaped_ps1}'); if ($null -eq $p) {{ exit 1 }}; exit $p.ExitCode"
    );

    let out = silent_cmd("powershell.exe")
        .args(["-NoProfile", "-ExecutionPolicy", "Bypass", "-Command", &launcher])
        .output();

    // Always clean up temp script immediately
    let _ = fs::remove_file(&ps1_path);

    let out = out.map_err(|e| format!("Failed to launch administrator prompt: {e}"))?;
    if !out.status.success() {
        let stderr = String::from_utf8_lossy(&out.stderr).trim().to_string();
        return Err(if stderr.is_empty() {
            "Administrator prompt was cancelled or service change failed.".to_string()
        } else {
            format!("Service toggle failed: {stderr}")
        });
    }
    Ok(())
}

#[cfg(not(target_os = "windows"))]
fn run_elevated_service_batch(_commands: &[String]) -> Result<(), String> {
    Ok(())
}

pub fn set_remote_hub_enabled_internal(
    app: &AppHandle,
    enabled: bool,
    include: HubServiceSelection,
) -> Result<RemoteHubStatus, String> {
    let mut errors: Vec<String> = Vec::new();

    // 1. Zero-UAC actions: RustyZip LinkServer & scrcpy mirror stop
    if let Some(state) = app.try_state::<AppState>() {
        if include.link_server {
            if enabled {
                if let Err(e) = state.start_link_server_internal(None) {
                    errors.push(e);
                }
            } else {
                let _ = state.stop_link_server_internal();
            }
        }
        if !enabled && include.mirror {
            state.stop_mirror_internal();
        }
    }

    // 2. Zero-UAC Tailscale toggle
    if include.tailscale {
        if let Some(ts_exe) = find_tailscale_exe() {
            if let Err(e) = run_tailscale_toggle(&ts_exe, enabled) {
                errors.push(e);
            }
        }
    }

    // 3. Check installed Windows Services vs portable executables (Apollo preferred, Sunshine fallback)
    let stream_host = detect_stream_host(app);
    let (rustdesk_svc_installed, rustdesk_svc_running) = query_windows_service("RustDesk");

    let mut svc_commands: Vec<String> = Vec::new();

    if include.sunshine {
        if stream_host.svc_installed {
            if enabled && !stream_host.svc_running {
                svc_commands.push(format!(
                    "Start-Service -Name '{}' -ErrorAction Continue",
                    stream_host.service_name
                ));
            } else if !enabled && (stream_host.svc_running || stream_host.proc_running) {
                svc_commands.push(format!(
                    "Stop-Service -Name '{}' -Force -ErrorAction SilentlyContinue",
                    stream_host.service_name
                ));
                if stream_host.name == "Apollo" {
                    svc_commands.push(
                        "Stop-Process -Name 'apollo','sunshine' -Force -ErrorAction SilentlyContinue"
                            .to_string(),
                    );
                } else {
                    svc_commands.push(
                        "Stop-Process -Name 'sunshine' -Force -ErrorAction SilentlyContinue"
                            .to_string(),
                    );
                }
            }
        } else if let Some(ref exe) = stream_host.exe_path {
            if enabled && !stream_host.proc_running {
                let _ = std::process::Command::new(exe).spawn();
            } else if !enabled && stream_host.proc_running {
                #[cfg(target_os = "windows")]
                {
                    if stream_host.name == "Apollo" {
                        let _ = silent_cmd("taskkill").args(["/IM", "apollo.exe", "/F"]).output();
                    }
                    let _ = silent_cmd("taskkill").args(["/IM", "sunshine.exe", "/F"]).output();
                }
            }
        } else if !enabled && stream_host.proc_running {
            #[cfg(target_os = "windows")]
            {
                let _ = silent_cmd("taskkill").args(["/IM", "apollo.exe", "/F"]).output();
                let _ = silent_cmd("taskkill").args(["/IM", "sunshine.exe", "/F"]).output();
            }
        }
    }

    if include.rustdesk {
        let rustdesk_proc_running = is_process_running("rustdesk.exe");
        if rustdesk_svc_installed {
            if enabled && !rustdesk_svc_running {
                svc_commands.push("Start-Service -Name 'RustDesk' -ErrorAction Continue".to_string());
            } else if !enabled && (rustdesk_svc_running || rustdesk_proc_running) {
                svc_commands.push("Stop-Service -Name 'RustDesk' -Force -ErrorAction SilentlyContinue".to_string());
                svc_commands.push("Stop-Process -Name 'rustdesk' -Force -ErrorAction SilentlyContinue".to_string());
            }
        } else if let Some(exe) = resolve_addon_exe(app, "rustdesk") {
            if enabled && !rustdesk_proc_running {
                let _ = std::process::Command::new(&exe).spawn();
            } else if !enabled && rustdesk_proc_running {
                #[cfg(target_os = "windows")]
                let _ = silent_cmd("taskkill").args(["/IM", "rustdesk.exe", "/F"]).output();
            }
        } else if !enabled && rustdesk_proc_running {
            #[cfg(target_os = "windows")]
            let _ = silent_cmd("taskkill").args(["/IM", "rustdesk.exe", "/F"]).output();
        }
    }

    // 4. Single batched UAC prompt ONLY if >= 1 selected Windows Service needs a state change
    if !svc_commands.is_empty() {
        if let Err(e) = run_elevated_service_batch(&svc_commands) {
            errors.push(e);
        }
    }

    // Ensure user-session RustDesk tray process always closes cleanly on OFF
    if !enabled && include.rustdesk {
        #[cfg(target_os = "windows")]
        if is_process_running("rustdesk.exe") {
            let _ = silent_cmd("taskkill").args(["/IM", "rustdesk.exe", "/F"]).output();
        }
    }

    // Layer 1 Auto-Restore: restore desktop display mode when streaming host or Remote Hub turns OFF
    if !enabled && include.sunshine {
        if let Ok(disp) = rpr_core::display::restore_display_mode_if_needed() {
            let _ = app.emit("display-mode-changed", &disp);
        }
    }

    // Allow OS process table to reflect stopped processes/services before refreshing status
    if !enabled {
        std::thread::sleep(Duration::from_millis(350));
    }

    let _ = app.emit("link-event", ());
    let _ = app.emit("hub-status-changed", ());

    let refreshed = collect_hub_status(app);
    if errors.is_empty() {
        Ok(refreshed)
    } else {
        Err(errors.join(" • "))
    }
}

#[tauri::command]
pub async fn get_remote_hub_status_cmd(app: AppHandle) -> Result<RemoteHubStatus, String> {
    let app_clone = app.clone();
    tauri::async_runtime::spawn_blocking(move || collect_hub_status(&app_clone))
        .await
        .map_err(|e| format!("Failed to check Remote Hub status: {e}"))
}

#[tauri::command]
pub async fn set_remote_hub_enabled_cmd(
    enabled: bool,
    include: HubServiceSelection,
    app: AppHandle,
) -> Result<RemoteHubStatus, String> {
    let app_clone = app.clone();
    let restore_even_if_excluded = !enabled && !include.sunshine;
    tauri::async_runtime::spawn_blocking(move || {
        let res = set_remote_hub_enabled_internal(&app_clone, enabled, include);
        if restore_even_if_excluded {
            if let Ok(disp) = rpr_core::display::restore_display_mode_if_needed() {
                let _ = app_clone.emit("display-mode-changed", &disp);
            }
        }
        res
    })
    .await
    .map_err(|e| format!("Remote Hub toggle task failed: {e}"))?
}

#[tauri::command]
pub async fn toggle_single_hub_service_cmd(
    service: String,
    enabled: bool,
    app: AppHandle,
) -> Result<RemoteHubStatus, String> {
    let include = match service.trim().to_ascii_lowercase().as_str() {
        "link" | "linkserver" | "link_server" => HubServiceSelection {
            link_server: true,
            tailscale: false,
            sunshine: false,
            rustdesk: false,
            mirror: false,
        },
        "tailscale" => HubServiceSelection {
            link_server: false,
            tailscale: true,
            sunshine: false,
            rustdesk: false,
            mirror: false,
        },
        "sunshine" | "apollo" | "stream" => HubServiceSelection {
            link_server: false,
            tailscale: false,
            sunshine: true,
            rustdesk: false,
            mirror: false,
        },
        "rustdesk" => HubServiceSelection {
            link_server: false,
            tailscale: false,
            sunshine: false,
            rustdesk: true,
            mirror: false,
        },
        "mirror" => HubServiceSelection {
            link_server: false,
            tailscale: false,
            sunshine: false,
            rustdesk: false,
            mirror: true,
        },
        other => return Err(format!("Unknown Remote Hub service: {other}")),
    };
    let app_clone = app.clone();
    tauri::async_runtime::spawn_blocking(move || {
        set_remote_hub_enabled_internal(&app_clone, enabled, include)
    })
    .await
    .map_err(|e| format!("Remote Hub service toggle task failed: {e}"))?
}

fn split_curl_body_and_status(stdout: &[u8]) -> (String, u16) {
    let text = String::from_utf8_lossy(stdout).into_owned();
    if let Some((body, code_str)) = text.rsplit_once('\n') {
        let code = code_str.trim().parse::<u16>().unwrap_or(0);
        (body.trim().to_string(), code)
    } else {
        let trimmed = text.trim();
        let code = trimmed.parse::<u16>().unwrap_or(0);
        if code > 0 {
            (String::new(), code)
        } else {
            (trimmed.to_string(), 0)
        }
    }
}

fn format_sunshine_http_error(host_name: &str, code: u16, body: &str, action: &str) -> String {
    match code {
        0 => format!(
            "Could not reach {host_name} at https://localhost:47990. Start {host_name} first."
        ),
        401 => format!("{host_name} rejected your username or password (HTTP 401)."),
        403 => format!("{host_name} denied access (HTTP 403). Check credentials or CSRF policy."),
        _ if body.is_empty() => format!("{host_name} {action} failed (HTTP {code})."),
        _ => format!("{host_name} {action} failed (HTTP {code}): {body}"),
    }
}

fn sunshine_post_json(
    url: &str,
    user: &str,
    password: &str,
    payload: &serde_json::Value,
) -> Result<(String, u16), String> {
    let tmp_path = unique_temp_path("rustyzip-sunshine", "json");
    let json_bytes = serde_json::to_vec(payload)
        .map_err(|e| format!("Failed to serialize JSON payload: {e}"))?;
    fs::write(&tmp_path, json_bytes)
        .map_err(|e| format!("Failed to write temp request payload: {e}"))?;

    let creds = format!("{user}:{password}");
    let data_arg = format!("@{}", tmp_path.to_string_lossy());
    let out = silent_cmd("curl.exe")
        .args([
            "-k",
            "--ssl-no-revoke",
            "-s",
            "--connect-timeout",
            "5",
            "--max-time",
            "15",
            "-w",
            "\n%{http_code}",
            "-u",
            &creds,
            "-H",
            "Content-Type: application/json",
            "--data-binary",
            &data_arg,
            url,
        ])
        .output();

    // Always remove temp JSON immediately after curl finishes
    let _ = fs::remove_file(&tmp_path);

    let out = out.map_err(|e| format!("Failed to run curl.exe: {e}"))?;
    Ok(split_curl_body_and_status(&out.stdout))
}

#[tauri::command]
pub async fn sunshine_pair_pin_cmd(
    pin: String,
    device_name: String,
    username: String,
    password: String,
    app: AppHandle,
) -> Result<String, String> {
    let clean_pin = pin.trim().to_string();
    if clean_pin.len() != 4 || !clean_pin.chars().all(|c| c.is_ascii_digit()) {
        return Err("Enter the exact 4-digit PIN shown in Moonlight.".to_string());
    }
    let clean_name = {
        let t = device_name.trim();
        if t.is_empty() {
            "Moonlight".to_string()
        } else {
            t.to_string()
        }
    };
    let clean_user = {
        let t = username.trim();
        if t.is_empty() {
            "admin".to_string()
        } else {
            t.to_string()
        }
    };
    let app_clone = app.clone();

    tauri::async_runtime::spawn_blocking(move || {
        let host_name = detect_stream_host(&app_clone).name;
        let payload = serde_json::json!({
            "pin": clean_pin,
            "name": clean_name,
        });
        let (body, code) = sunshine_post_json(
            "https://localhost:47990/api/pin",
            &clean_user,
            &password,
            &payload,
        )?;
        if code != 200 {
            return Err(format_sunshine_http_error(host_name, code, &body, "PIN pairing"));
        }
        if let Ok(parsed) = serde_json::from_str::<serde_json::Value>(&body) {
            if parsed.get("status").and_then(|v| v.as_bool()) == Some(false) {
                let reason = parsed
                    .get("error")
                    .and_then(|v| v.as_str())
                    .unwrap_or("PIN pairing rejected — verify the PIN on Moonlight and try again.");
                return Err(reason.to_string());
            }
        }
        Ok(format!("Paired \"{clean_name}\" with {host_name}!"))
    })
    .await
    .map_err(|e| format!("Stream host PIN pairing task failed: {e}"))?
}

fn detect_gpu_vendor_label() -> String {
    #[cfg(target_os = "windows")]
    {
        if let Ok(out) = silent_cmd("powershell.exe")
            .args([
                "-NoProfile",
                "-Command",
                "Get-CimInstance Win32_VideoController | Select-Object -ExpandProperty Name",
            ])
            .output()
        {
            if out.status.success() {
                let text = String::from_utf8_lossy(&out.stdout).trim().to_string();
                if !text.is_empty() {
                    return text;
                }
            }
        }
        if let Ok(out) = silent_cmd("wmic")
            .args(["path", "win32_VideoController", "get", "name"])
            .output()
        {
            if out.status.success() {
                let text = String::from_utf8_lossy(&out.stdout).trim().to_string();
                if !text.is_empty() {
                    return text;
                }
            }
        }
    }
    String::new()
}

#[tauri::command]
pub async fn sunshine_optimize_gpu_cmd(
    username: String,
    password: String,
    app: AppHandle,
) -> Result<String, String> {
    let clean_user = {
        let t = username.trim();
        if t.is_empty() {
            "admin".to_string()
        } else {
            t.to_string()
        }
    };
    let app_clone = app.clone();

    tauri::async_runtime::spawn_blocking(move || {
        let host_name = detect_stream_host(&app_clone).name;
        let raw_gpus = detect_gpu_vendor_label();
        let lower = raw_gpus.to_ascii_lowercase();

        let (label, updates): (&str, Vec<(&str, &str)>) = if lower.contains("nvidia") {
            (
                "NVIDIA (NVENC P2 + Low Latency)",
                vec![
                    ("encoder", "nvenc"),
                    ("nvenc_preset", "2"),
                    ("nvenc_twopass", "disabled"),
                    ("nvenc_realtime_hags", "enabled"),
                    ("hevc_mode", "2"),
                    ("lan_encryption_mode", "0"),
                ],
            )
        } else if lower.contains("amd") || lower.contains("radeon") {
            (
                "AMD (AMF + HEVC)",
                vec![
                    ("encoder", "amf"),
                    ("hevc_mode", "2"),
                    ("lan_encryption_mode", "0"),
                ],
            )
        } else if lower.contains("intel") {
            (
                "Intel (QuickSync + HEVC)",
                vec![
                    ("encoder", "quicksync"),
                    ("hevc_mode", "2"),
                    ("lan_encryption_mode", "0"),
                ],
            )
        } else {
            return Err(format!(
                "Could not detect a supported NVIDIA, AMD, or Intel GPU ({}).",
                if raw_gpus.is_empty() {
                    "none reported"
                } else {
                    raw_gpus.trim()
                }
            ));
        };

        // Read existing config first so user settings are preserved across Apollo & Sunshine builds
        let creds = format!("{clean_user}:{password}");
        let get_out = silent_cmd("curl.exe")
            .args([
                "-k",
                "--ssl-no-revoke",
                "-s",
                "--connect-timeout",
                "5",
                "--max-time",
                "10",
                "-w",
                "\n%{http_code}",
                "-u",
                &creds,
                "https://localhost:47990/api/config",
            ])
            .output()
            .map_err(|e| format!("Failed to query {host_name} config: {e}"))?;
        let (get_body, get_code) = split_curl_body_and_status(&get_out.stdout);
        if get_code != 200 {
            return Err(format_sunshine_http_error(host_name, get_code, &get_body, "config read"));
        }

        let mut cfg_obj = serde_json::from_str::<serde_json::Value>(&get_body)
            .ok()
            .and_then(|v| v.as_object().cloned())
            .unwrap_or_default();
        cfg_obj.remove("status");
        for (k, v) in updates {
            cfg_obj.insert(k.to_string(), serde_json::Value::String(v.to_string()));
        }

        let (post_body, post_code) = sunshine_post_json(
            "https://localhost:47990/api/config",
            &clean_user,
            &password,
            &serde_json::Value::Object(cfg_obj),
        )?;
        if post_code != 200 {
            return Err(format_sunshine_http_error(
                host_name,
                post_code,
                &post_body,
                "config update",
            ));
        }

        // Restart host; connection drops immediately during restart so ignore network error after config save
        let _ = silent_cmd("curl.exe")
            .args([
                "-k",
                "--ssl-no-revoke",
                "-s",
                "-X",
                "POST",
                "--connect-timeout",
                "3",
                "--max-time",
                "6",
                "-u",
                &creds,
                "https://localhost:47990/api/restart",
            ])
            .output();

        Ok(format!("Optimized {host_name} for {label} & restarting service!"))
    })
    .await
    .map_err(|e| format!("Stream host GPU optimization task failed: {e}"))?
}

fn parse_phone_mode_preset(preset: &str) -> (u32, u32) {
    match preset.trim().to_ascii_lowercase().as_str() {
        "1600x900" => (1600, 900),
        _ => (
            rpr_core::display::DEFAULT_PHONE_WIDTH,
            rpr_core::display::DEFAULT_PHONE_HEIGHT,
        ),
    }
}

#[tauri::command]
pub fn get_display_mode_cmd() -> rpr_core::display::DisplayModeStatus {
    rpr_core::display::get_display_mode_status()
}

#[tauri::command]
pub fn get_touch_prefs_cmd() -> rpr_core::touch_profile::TouchPrefs {
    rpr_core::touch_profile::prefs()
}

#[tauri::command]
pub fn set_touch_prefs_cmd(
    prefs: rpr_core::touch_profile::TouchPrefs,
) -> Result<rpr_core::touch_profile::TouchPrefs, String> {
    rpr_core::touch_profile::set_prefs(prefs).map_err(|e| e.to_string())?;
    Ok(prefs)
}

#[tauri::command]
pub async fn set_phone_display_mode_cmd(
    enabled: bool,
    width: Option<u32>,
    height: Option<u32>,
    app: AppHandle,
) -> Result<rpr_core::display::DisplayModeStatus, String> {
    let (default_w, default_h) = app
        .try_state::<AppState>()
        .map(|st| {
            let preset = st.settings.lock().unwrap().phone_mode_preset.clone();
            parse_phone_mode_preset(&preset)
        })
        .unwrap_or((
            rpr_core::display::DEFAULT_PHONE_WIDTH,
            rpr_core::display::DEFAULT_PHONE_HEIGHT,
        ));
    let target_w = width.unwrap_or(default_w);
    let target_h = height.unwrap_or(default_h);
    let app_clone = app.clone();
    tauri::async_runtime::spawn_blocking(move || {
        let status = rpr_core::display::set_phone_display_mode(enabled, target_w, target_h, None)
            .map_err(|e| e.to_string())?;
        let _ = app_clone.emit("display-mode-changed", &status);
        Ok(status)
    })
    .await
    .map_err(|e| format!("Display mode change task failed: {e}"))?
}
