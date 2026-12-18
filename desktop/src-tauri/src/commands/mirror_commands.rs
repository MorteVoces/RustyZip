use std::fs;
use std::path::{Path, PathBuf};
use std::process::{Command, Stdio};

use rpr_core::archive;
use rpr_core::link::DEFAULT_LINK_PORT;
use serde::{Deserialize, Serialize};
use tauri::{AppHandle, Manager, State};

use crate::state::AppState;

#[cfg(target_os = "windows")]
const CREATE_NO_WINDOW: u32 = 0x08000000;

fn silent_cmd(program: impl AsRef<std::ffi::OsStr>) -> Command {
    let mut cmd = Command::new(program);
    #[cfg(target_os = "windows")]
    {
        use std::os::windows::process::CommandExt;
        cmd.creation_flags(CREATE_NO_WINDOW);
    }
    cmd
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct AdbDevice {
    pub serial: String,
    pub state: String,
    pub model: String,
    pub transport: String, // "usb" | "wireless"
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct MirrorStatus {
    pub installed: bool,
    pub scrcpy_path: Option<String>,
    pub adb_path: Option<String>,
    pub version: Option<String>,
    pub running: bool,
    pub devices: Vec<AdbDevice>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct MirrorOptions {
    #[serde(default)]
    pub serial: Option<String>,
    /// "usb" | "wireless_auto" | "wireless_ip" | "virtual_display" | "hid_only"
    #[serde(default = "default_mode")]
    pub mode: String,
    #[serde(default)]
    pub target_ip: Option<String>,
    #[serde(default)]
    pub max_size: u32,
    #[serde(default = "default_fps")]
    pub max_fps: u32,
    #[serde(default)]
    pub turn_screen_off: bool,
    #[serde(default = "default_true")]
    pub stay_awake: bool,
    /// "forward" | "duplicate" | "off"
    #[serde(default = "default_audio_mode")]
    pub audio_mode: String,
    #[serde(default)]
    pub always_on_top: bool,
    #[serde(default)]
    pub virtual_resolution: Option<String>,
    #[serde(default)]
    pub start_app: Option<String>,
    #[serde(default)]
    pub window_title: Option<String>,
}

fn default_mode() -> String {
    "usb".to_string()
}
fn default_fps() -> u32 {
    60
}
fn default_true() -> bool {
    true
}
fn default_audio_mode() -> String {
    "forward".to_string()
}

fn scrcpy_base_dir(app: &AppHandle) -> PathBuf {
    app.path()
        .app_data_dir()
        .unwrap_or_else(|_| std::env::temp_dir().join("rustyzip-desktop"))
        .join("scrcpy")
}

fn find_file_in_dir(dir: &Path, target_name: &str) -> Option<PathBuf> {
    if !dir.exists() {
        return None;
    }
    let direct = dir.join(target_name);
    if direct.is_file() {
        return Some(direct);
    }
    if let Ok(entries) = fs::read_dir(dir) {
        for entry in entries.flatten() {
            let p = entry.path();
            if p.is_dir() {
                let nested = p.join(target_name);
                if nested.is_file() {
                    return Some(nested);
                }
            }
        }
    }
    None
}

fn find_on_path(bin_name: &str) -> Option<PathBuf> {
    #[cfg(target_os = "windows")]
    let out = silent_cmd("where").arg(bin_name).output().ok()?;
    #[cfg(not(target_os = "windows"))]
    let out = silent_cmd("which").arg(bin_name).output().ok()?;

    if !out.status.success() {
        return None;
    }
    let stdout = String::from_utf8_lossy(&out.stdout);
    stdout
        .lines()
        .map(str::trim)
        .find(|line| !line.is_empty() && Path::new(line).is_file())
        .map(PathBuf::from)
}

fn resolve_scrcpy_and_adb(app: &AppHandle) -> (Option<PathBuf>, Option<PathBuf>) {
    let base = scrcpy_base_dir(app);
    #[cfg(target_os = "windows")]
    let (scrcpy_name, adb_name) = ("scrcpy.exe", "adb.exe");
    #[cfg(not(target_os = "windows"))]
    let (scrcpy_name, adb_name) = ("scrcpy", "adb");

    let scrcpy = find_file_in_dir(&base, scrcpy_name).or_else(|| find_on_path(scrcpy_name));

    let adb = scrcpy
        .as_ref()
        .and_then(|s| s.parent().map(|p| p.join(adb_name)))
        .filter(|p| p.is_file())
        .or_else(|| find_file_in_dir(&base, adb_name))
        .or_else(|| find_on_path(adb_name))
        .or_else(|| {
            std::env::var_os("ANDROID_HOME")
                .map(PathBuf::from)
                .map(|sdk| sdk.join("platform-tools").join(adb_name))
                .filter(|p| p.is_file())
        })
        .or_else(|| {
            std::env::var_os("LOCALAPPDATA")
                .map(PathBuf::from)
                .map(|la| {
                    la.join("Android")
                        .join("Sdk")
                        .join("platform-tools")
                        .join(adb_name)
                })
                .filter(|p| p.is_file())
        });

    (scrcpy, adb)
}

fn query_scrcpy_version(scrcpy: &Path) -> Option<String> {
    let out = silent_cmd(scrcpy).arg("--version").output().ok()?;
    if !out.status.success() {
        return None;
    }
    let first = String::from_utf8_lossy(&out.stdout)
        .lines()
        .next()?
        .trim()
        .to_string();
    // "scrcpy 3.1 <https://...>" -> "3.1"
    let parts: Vec<&str> = first.split_whitespace().collect();
    if parts.len() >= 2 && parts[0].eq_ignore_ascii_case("scrcpy") {
        Some(parts[1].to_string())
    } else if !first.is_empty() {
        Some(first)
    } else {
        None
    }
}

fn list_adb_devices(adb: &Path) -> Vec<AdbDevice> {
    let out = match silent_cmd(adb).args(["devices", "-l"]).output() {
        Ok(o) if o.status.success() => o,
        _ => return Vec::new(),
    };
    let text = String::from_utf8_lossy(&out.stdout);
    let mut devices = Vec::new();
    for line in text.lines().skip(1) {
        let trimmed = line.trim();
        if trimmed.is_empty() || trimmed.starts_with('*') {
            continue;
        }
        let mut parts = trimmed.split_whitespace();
        let Some(serial) = parts.next() else {
            continue;
        };
        let Some(state) = parts.next() else {
            continue;
        };
        let mut model = String::new();
        for token in parts {
            if let Some(m) = token.strip_prefix("model:") {
                model = m.replace('_', " ");
            }
        }
        let transport = if serial.contains(':') || serial.contains("._adb") {
            "wireless"
        } else {
            "usb"
        };
        devices.push(AdbDevice {
            serial: serial.to_string(),
            state: state.to_string(),
            model: if model.is_empty() {
                serial.to_string()
            } else {
                model
            },
            transport: transport.to_string(),
        });
    }
    devices
}

fn is_mirror_running(state: &AppState) -> bool {
    let mut guard = state.mirror_child.lock().unwrap();
    if let Some(child) = guard.as_mut() {
        match child.try_wait() {
            Ok(Some(_)) => {
                *guard = None;
                false
            }
            Ok(None) => true,
            Err(_) => {
                *guard = None;
                false
            }
        }
    } else {
        false
    }
}

#[tauri::command]
pub async fn get_mirror_status_cmd(
    app: AppHandle,
    state: State<'_, AppState>,
) -> Result<MirrorStatus, String> {
    let running = is_mirror_running(&state);
    let app_clone = app.clone();
    tauri::async_runtime::spawn_blocking(move || {
        let (scrcpy, adb) = resolve_scrcpy_and_adb(&app_clone);
        let version = scrcpy.as_deref().and_then(query_scrcpy_version);
        let devices = adb.as_deref().map(list_adb_devices).unwrap_or_default();
        MirrorStatus {
            installed: scrcpy.is_some(),
            scrcpy_path: scrcpy.map(|p| p.to_string_lossy().into_owned()),
            adb_path: adb.map(|p| p.to_string_lossy().into_owned()),
            version,
            running,
            devices,
        }
    })
    .await
    .map_err(|e| format!("Mirror status check failed: {e}"))
}

#[tauri::command]
pub async fn download_scrcpy_cmd(
    app: AppHandle,
    state: State<'_, AppState>,
) -> Result<MirrorStatus, String> {
    let app_clone = app.clone();
    tauri::async_runtime::spawn_blocking(move || -> Result<(), String> {
        let meta_out = silent_cmd("curl.exe")
            .args([
                "-fsSL",
                "-H",
                "Accept: application/vnd.github+json",
                "-H",
                "User-Agent: RustyZip-Desktop",
                "https://api.github.com/repos/Genymobile/scrcpy/releases/latest",
            ])
            .output()
            .map_err(|e| format!("Failed to query GitHub for scrcpy: {e}"))?;

        if !meta_out.status.success() {
            return Err(format!(
                "GitHub release lookup failed: {}",
                String::from_utf8_lossy(&meta_out.stderr).trim()
            ));
        }

        let json: serde_json::Value = serde_json::from_slice(&meta_out.stdout)
            .map_err(|e| format!("Invalid GitHub JSON: {e}"))?;
        let assets = json["assets"]
            .as_array()
            .ok_or_else(|| "No release assets found for scrcpy".to_string())?;

        let win_asset = assets
            .iter()
            .find(|a| {
                let name = a["name"].as_str().unwrap_or("").to_lowercase();
                name.starts_with("scrcpy-win64-v") && name.ends_with(".zip")
            })
            .ok_or_else(|| "Could not find scrcpy win64 zip in latest release".to_string())?;

        let download_url = win_asset["browser_download_url"]
            .as_str()
            .ok_or_else(|| "Missing download URL".to_string())?;

        if !download_url.starts_with("https://github.com/Genymobile/scrcpy/")
            && !download_url.starts_with("https://objects.githubusercontent.com/")
        {
            return Err("Unexpected scrcpy download origin".to_string());
        }

        let temp_zip = std::env::temp_dir().join("rustyzip-scrcpy-win64.zip");
        let _ = fs::remove_file(&temp_zip);

        let dl_status = silent_cmd("curl.exe")
            .args(["-fSL", "--retry", "2", "-o"])
            .arg(&temp_zip)
            .arg(download_url)
            .status()
            .map_err(|e| format!("Failed to download scrcpy: {e}"))?;

        if !dl_status.success() {
            let _ = fs::remove_file(&temp_zip);
            return Err("Failed to download scrcpy archive from GitHub".to_string());
        }

        let base = scrcpy_base_dir(&app_clone);
        let _ = fs::remove_dir_all(&base);
        fs::create_dir_all(&base).map_err(|e| format!("Failed to create scrcpy folder: {e}"))?;

        // Extract using our own Rust Core engine!
        let extract_res = archive::extract_all_pro(&temp_zip, &base, None, false, true, None);
        let _ = fs::remove_file(&temp_zip);
        extract_res.map_err(|e| format!("Failed to extract scrcpy: {e}"))?;

        Ok(())
    })
    .await
    .map_err(|e| format!("Download task failed: {e}"))??;

    get_mirror_status_cmd(app, state).await
}

#[tauri::command]
pub fn start_mirror_cmd(
    options: MirrorOptions,
    app: AppHandle,
    state: State<'_, AppState>,
) -> Result<String, String> {
    let (scrcpy_opt, adb_opt) = resolve_scrcpy_and_adb(&app);
    let scrcpy = scrcpy_opt.ok_or_else(|| {
        "scrcpy is not installed yet. Click 'Download scrcpy' first.".to_string()
    })?;

    // Stop any existing mirror session cleanly before launching a new one
    state.stop_mirror_internal();

    // Auto-enable USB Direct reverse tunnel when mirroring over USB
    if let Some(adb) = adb_opt.as_ref() {
        if options.mode == "usb" || options.mode == "virtual_display" || options.mode == "hid_only"
        {
            let mut rev = silent_cmd(adb);
            if let Some(serial) = options.serial.as_deref().filter(|s| !s.trim().is_empty()) {
                rev.args(["-s", serial]);
            }
            let _ = rev
                .args([
                    "reverse",
                    &format!("tcp:{DEFAULT_LINK_PORT}"),
                    &format!("tcp:{DEFAULT_LINK_PORT}"),
                ])
                .output();
        }
    }

    let mut cmd = silent_cmd(&scrcpy);
    if let Some(parent) = scrcpy.parent() {
        cmd.current_dir(parent);
    }

    if let Some(serial) = options.serial.as_deref().filter(|s| !s.trim().is_empty()) {
        if options.mode != "wireless_ip" {
            cmd.args(["-s", serial]);
        }
    }

    match options.mode.as_str() {
        "wireless_auto" => {
            cmd.arg("--tcpip");
        }
        "wireless_ip" => {
            let ip = options
                .target_ip
                .as_deref()
                .map(str::trim)
                .filter(|s| !s.is_empty())
                .ok_or_else(|| "Enter the phone's IP address for wireless reconnect.".to_string())?;
            let formatted = if ip.starts_with('+') {
                ip.to_string()
            } else {
                format!("+{ip}")
            };
            cmd.arg(format!("--tcpip={formatted}"));
        }
        "virtual_display" => {
            let res = options
                .virtual_resolution
                .as_deref()
                .map(str::trim)
                .filter(|s| !s.is_empty())
                .unwrap_or("1920x1080");
            cmd.arg(format!("--new-display={res}"));
            if let Some(pkg) = options
                .start_app
                .as_deref()
                .map(str::trim)
                .filter(|s| !s.is_empty())
            {
                cmd.arg(format!("--start-app={pkg}"));
            }
        }
        "hid_only" => {
            cmd.args(["--no-video", "--no-audio", "--mouse=uhid", "--keyboard=uhid"]);
        }
        _ => {
            // Standard USB/selected device mirror
        }
    }

    if options.mode != "hid_only" {
        if options.max_size > 0 {
            cmd.arg(format!("--max-size={}", options.max_size));
        }
        if options.max_fps > 0 {
            cmd.arg(format!("--max-fps={}", options.max_fps));
        }
        match options.audio_mode.as_str() {
            "duplicate" => {
                cmd.arg("--audio-dup");
            }
            "off" => {
                cmd.arg("--no-audio");
            }
            _ => {}
        }
        if options.turn_screen_off {
            cmd.arg("--turn-screen-off");
        }
        if options.stay_awake {
            cmd.arg("--stay-awake");
        }
        if options.always_on_top {
            cmd.arg("--always-on-top");
        }
    }

    let title = options
        .window_title
        .as_deref()
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .unwrap_or("RustyZip — Phone Mirror");
    cmd.arg(format!("--window-title={title}"));

    cmd.stdin(Stdio::null())
        .stdout(Stdio::null())
        .stderr(Stdio::null());

    let child = cmd
        .spawn()
        .map_err(|e| format!("Failed to launch scrcpy: {e}"))?;

    *state.mirror_child.lock().unwrap() = Some(child);
    Ok("Phone mirror started".to_string())
}

#[tauri::command]
pub fn stop_mirror_cmd(state: State<'_, AppState>) -> bool {
    state.stop_mirror_internal()
}

#[tauri::command]
pub async fn adb_pair_wireless_cmd(
    addr: String,
    code: String,
    app: AppHandle,
) -> Result<String, String> {
    let (_, adb_opt) = resolve_scrcpy_and_adb(&app);
    let adb = adb_opt.ok_or_else(|| "adb not found. Download scrcpy first.".to_string())?;
    let addr = addr.trim().to_string();
    let code = code.trim().to_string();
    if addr.is_empty() || code.is_empty() {
        return Err("Both pairing IP:port and 6-digit code are required.".to_string());
    }
    tauri::async_runtime::spawn_blocking(move || {
        let out = silent_cmd(adb)
            .args(["pair", &addr, &code])
            .output()
            .map_err(|e| format!("Failed to run adb pair: {e}"))?;
        let combined = format!(
            "{} {}",
            String::from_utf8_lossy(&out.stdout),
            String::from_utf8_lossy(&out.stderr)
        )
        .trim()
        .to_string();
        if out.status.success() {
            Ok(combined)
        } else {
            Err(if combined.is_empty() {
                "adb pair failed".to_string()
            } else {
                combined
            })
        }
    })
    .await
    .map_err(|e| format!("adb pair task failed: {e}"))?
}

#[tauri::command]
pub async fn adb_connect_wireless_cmd(addr: String, app: AppHandle) -> Result<String, String> {
    let (_, adb_opt) = resolve_scrcpy_and_adb(&app);
    let adb = adb_opt.ok_or_else(|| "adb not found. Download scrcpy first.".to_string())?;
    let addr = addr.trim().to_string();
    if addr.is_empty() {
        return Err("Enter device IP:port to connect.".to_string());
    }
    tauri::async_runtime::spawn_blocking(move || {
        let out = silent_cmd(adb)
            .args(["connect", &addr])
            .output()
            .map_err(|e| format!("Failed to run adb connect: {e}"))?;
        let combined = format!(
            "{} {}",
            String::from_utf8_lossy(&out.stdout),
            String::from_utf8_lossy(&out.stderr)
        )
        .trim()
        .to_string();
        if out.status.success() && !combined.to_lowercase().contains("cannot connect") {
            Ok(combined)
        } else {
            Err(if combined.is_empty() {
                "adb connect failed".to_string()
            } else {
                combined
            })
        }
    })
    .await
    .map_err(|e| format!("adb connect task failed: {e}"))?
}

#[tauri::command]
pub async fn enable_usb_direct_link_cmd(
    serial: Option<String>,
    app: AppHandle,
) -> Result<String, String> {
    let (_, adb_opt) = resolve_scrcpy_and_adb(&app);
    let adb = adb_opt.ok_or_else(|| "adb not found. Download scrcpy first.".to_string())?;
    tauri::async_runtime::spawn_blocking(move || {
        let mut cmd = silent_cmd(adb);
        if let Some(s) = serial.as_deref().filter(|v| !v.trim().is_empty()) {
            cmd.args(["-s", s]);
        }
        let spec = format!("tcp:{DEFAULT_LINK_PORT}");
        let out = cmd
            .args(["reverse", &spec, &spec])
            .output()
            .map_err(|e| format!("Failed to run adb reverse: {e}"))?;
        if out.status.success() {
            Ok(format!(
                "USB Direct tunnel active on 127.0.0.1:{DEFAULT_LINK_PORT}"
            ))
        } else {
            let err = String::from_utf8_lossy(&out.stderr).trim().to_string();
            Err(if err.is_empty() {
                "No USB debugging device found".to_string()
            } else {
                err
            })
        }
    })
    .await
    .map_err(|e| format!("USB direct task failed: {e}"))?
}
