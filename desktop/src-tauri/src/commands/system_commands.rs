use std::path::PathBuf;
use std::time::Duration;

use tauri::ipc::Channel;
use tauri::{AppHandle, Manager, State};

use crate::context_menu;
use crate::models::{
    DefaultPathsInfo, DesktopSettings, IncompleteCacheInfo, ProgressPayload, StartupAction,
};
use crate::state::{default_save_dir, AppState};

#[tauri::command]
pub fn get_context_menu_status_cmd() -> bool {
    context_menu::is_context_menu_enabled()
}

#[tauri::command]
pub fn set_context_menu_enabled_cmd(enabled: bool) -> Result<bool, String> {
    context_menu::set_context_menu_enabled(enabled)
}

#[tauri::command]
pub fn get_startup_action_cmd(state: State<'_, AppState>) -> Option<StartupAction> {
    state.take_startup_action()
}

#[tauri::command]
pub fn take_start_minimized_cmd(state: State<'_, AppState>) -> bool {
    state
        .start_minimized
        .swap(false, std::sync::atomic::Ordering::SeqCst)
}

#[tauri::command]
pub fn get_start_with_windows_cmd() -> bool {
    #[cfg(windows)]
    {
        use winreg::enums::{HKEY_CURRENT_USER, KEY_READ};
        use winreg::RegKey;
        let hkcu = RegKey::predef(HKEY_CURRENT_USER);
        if let Ok(key) = hkcu.open_subkey_with_flags(
            r"Software\Microsoft\Windows\CurrentVersion\Run",
            KEY_READ,
        ) {
            return key.get_value::<String, _>("RustyZip").is_ok();
        }
        false
    }
    #[cfg(not(windows))]
    {
        false
    }
}

#[tauri::command]
pub fn set_start_with_windows_cmd(enabled: bool) -> Result<bool, String> {
    #[cfg(windows)]
    {
        use winreg::enums::{HKEY_CURRENT_USER, KEY_WRITE};
        use winreg::RegKey;
        let hkcu = RegKey::predef(HKEY_CURRENT_USER);
        let (key, _) = hkcu
            .create_subkey_with_flags(
                r"Software\Microsoft\Windows\CurrentVersion\Run",
                KEY_WRITE,
            )
            .map_err(|e| format!("Failed to open HKCU Run key: {e}"))?;
        if enabled {
            let exe = std::env::current_exe()
                .map_err(|e| format!("Failed to locate executable: {e}"))?;
            let value = format!("\"{}\" --minimized", exe.to_string_lossy());
            key.set_value("RustyZip", &value)
                .map_err(|e| format!("Failed to enable Start with Windows: {e}"))?;
            Ok(true)
        } else {
            match key.delete_value("RustyZip") {
                Ok(()) => Ok(false),
                Err(e) if e.kind() == std::io::ErrorKind::NotFound => Ok(false),
                Err(e) => Err(format!("Failed to disable Start with Windows: {e}")),
            }
        }
    }
    #[cfg(not(windows))]
    {
        let _ = enabled;
        Err("Start with Windows is only supported on Windows".to_string())
    }
}

#[tauri::command]
pub fn get_desktop_settings_cmd(state: State<'_, AppState>) -> DesktopSettings {
    state.settings.lock().unwrap().clone()
}

#[tauri::command]
pub fn save_desktop_settings_cmd(
    mut settings: DesktopSettings,
    state: State<'_, AppState>,
) -> DesktopSettings {
    let mut guard = state.settings.lock().unwrap();
    settings.p2p_migrated_v3 = settings.p2p_migrated_v3 || guard.p2p_migrated_v3;
    *guard = settings.clone();
    state.save_settings(&settings);
    settings
}

pub fn apply_window_surface(app: &AppHandle, surface: &str) -> Result<(), String> {
    #[cfg(target_os = "windows")]
    {
        let win = app
            .get_webview_window("main")
            .ok_or_else(|| "Main window not found".to_string())?;
        let normalized = surface.trim().to_ascii_lowercase();
        match normalized.as_str() {
            "translucent" => {
                let _ = win.set_theme(Some(tauri::Theme::Dark));
                let _ = window_vibrancy::clear_acrylic(&win);
                if window_vibrancy::apply_mica(&win, Some(true)).is_err() {
                    window_vibrancy::apply_acrylic(&win, Some((18, 20, 26, 175)))
                        .map_err(|e| format!("Failed to apply translucent surface: {e}"))?;
                }
            }
            "light" => {
                let _ = window_vibrancy::clear_mica(&win);
                let _ = window_vibrancy::clear_acrylic(&win);
                let _ = win.set_theme(Some(tauri::Theme::Light));
            }
            _ => {
                let _ = window_vibrancy::clear_mica(&win);
                let _ = window_vibrancy::clear_acrylic(&win);
                let _ = win.set_theme(Some(tauri::Theme::Dark));
            }
        }
        Ok(())
    }
    #[cfg(not(target_os = "windows"))]
    {
        let _ = (app, surface);
        Ok(())
    }
}

#[tauri::command]
pub fn apply_window_surface_cmd(app: AppHandle, surface: String) -> Result<(), String> {
    apply_window_surface(&app, &surface)
}

#[tauri::command]
pub fn get_default_paths_cmd(app: AppHandle) -> DefaultPathsInfo {
    let fallback_home = std::env::var_os("USERPROFILE")
        .map(PathBuf::from)
        .unwrap_or_else(std::env::temp_dir);

    let home_dir = app
        .path()
        .home_dir()
        .unwrap_or_else(|_| fallback_home.clone())
        .to_string_lossy()
        .into_owned();

    let downloads_dir = app
        .path()
        .download_dir()
        .unwrap_or_else(|_| fallback_home.join("Downloads"))
        .to_string_lossy()
        .into_owned();

    let documents_dir = app
        .path()
        .document_dir()
        .unwrap_or_else(|_| fallback_home.join("Documents"))
        .to_string_lossy()
        .into_owned();

    let desktop_dir = app
        .path()
        .desktop_dir()
        .unwrap_or_else(|_| fallback_home.join("Desktop"))
        .to_string_lossy()
        .into_owned();

    DefaultPathsInfo {
        home_dir,
        downloads_dir,
        documents_dir,
        desktop_dir,
        default_save_dir: default_save_dir(&app),
    }
}

#[tauri::command]
pub fn get_app_version_cmd(app: AppHandle) -> String {
    app.package_info().version.to_string()
}

#[tauri::command]
pub fn get_changelog_cmd() -> String {
    include_str!("../../../../CHANGELOG.md").to_string()
}

#[tauri::command]
pub fn open_external_url_cmd(url: String) -> Result<(), String> {
    let trimmed = url.trim();
    if !trimmed.starts_with("https://") && !trimmed.starts_with("http://") {
        return Err("Only http/https URLs are allowed".to_string());
    }

    #[cfg(target_os = "windows")]
    {
        std::process::Command::new("cmd")
            .args(["/C", "start", "", trimmed])
            .spawn()
            .map_err(|e| format!("Failed to open browser: {e}"))?;
        Ok(())
    }

    #[cfg(not(target_os = "windows"))]
    {
        let _ = trimmed;
        Err("Unsupported platform".to_string())
    }
}

#[tauri::command]
pub async fn download_and_run_installer_cmd(
    app: AppHandle,
    url: String,
    file_name: String,
    expected_size: Option<u64>,
    on_progress: Channel<ProgressPayload>,
) -> Result<String, String> {
    let trimmed = url.trim().to_string();
    if !trimmed.starts_with("https://github.com/MorteVoces/RustyZip/")
        && !trimmed.starts_with("https://objects.githubusercontent.com/")
    {
        return Err("Update download URL must come from RustyZip GitHub Releases".to_string());
    }

    let safe_name: String = file_name
        .chars()
        .filter(|c| c.is_ascii_alphanumeric() || matches!(c, '.' | '-' | '_'))
        .collect();
    let final_name = if safe_name.ends_with(".exe") {
        safe_name
    } else {
        "RustyZip-update-setup.exe".to_string()
    };

    let expected = expected_size.unwrap_or(0);
    let current_exe = std::env::current_exe().ok();

    let dest_str = tauri::async_runtime::spawn_blocking(move || {
        #[cfg(target_os = "windows")]
        use std::os::windows::process::CommandExt;
        #[cfg(target_os = "windows")]
        const CREATE_NO_WINDOW: u32 = 0x0800_0000;

        let dir = std::env::temp_dir().join("RustyZip-Update");
        std::fs::create_dir_all(&dir).map_err(|e| format!("Failed to create temp dir: {e}"))?;
        let dest = dir.join(&final_name);
        let part_dest = dir.join(format!("{final_name}.part"));

        let already_complete = dest
            .metadata()
            .map(|m| m.len() >= 100_000 && (expected == 0 || m.len() == expected))
            .unwrap_or(false);

        if !already_complete {
            if let Ok(m) = part_dest.metadata() {
                if expected > 0 && m.len() > expected {
                    let _ = std::fs::remove_file(&part_dest);
                }
            }

            const MAX_ATTEMPTS: u32 = 6;
            let mut last_err = String::new();
            let mut succeeded = false;

            for attempt in 0..MAX_ATTEMPTS {
                let mut cmd = std::process::Command::new("curl.exe");
                cmd.args([
                    "-fSL",
                    "-C",
                    "-",
                    "--retry",
                    "3",
                    "--retry-all-errors",
                    "--retry-delay",
                    "2",
                    "--connect-timeout",
                    "15",
                    "--speed-limit",
                    "1024",
                    "--speed-time",
                    "20",
                    "-o",
                ])
                .arg(&part_dest)
                .arg(&trimmed);

                #[cfg(target_os = "windows")]
                cmd.creation_flags(CREATE_NO_WINDOW);

                let mut child = cmd
                    .spawn()
                    .map_err(|e| format!("Failed to run curl.exe: {e}"))?;

                let status = loop {
                    if let Ok(meta) = part_dest.metadata() {
                        let _ = on_progress.send(ProgressPayload {
                            current: meta.len(),
                            total: expected,
                            message: if attempt > 0 {
                                format!("Resuming download (retry {attempt})...")
                            } else {
                                "Downloading update...".to_string()
                            },
                            phase: "download".to_string(),
                        });
                    }
                    match child.try_wait() {
                        Ok(Some(st)) => break st,
                        Ok(None) => std::thread::sleep(Duration::from_millis(150)),
                        Err(e) => return Err(format!("Failed while downloading update: {e}")),
                    }
                };

                let downloaded_len = part_dest.metadata().map(|m| m.len()).unwrap_or(0);
                if status.success()
                    && downloaded_len >= 100_000
                    && (expected == 0 || downloaded_len == expected)
                {
                    let _ = on_progress.send(ProgressPayload {
                        current: downloaded_len,
                        total: expected.max(downloaded_len),
                        message: "Installing update...".to_string(),
                        phase: "install".to_string(),
                    });
                    succeeded = true;
                    break;
                }

                // Exit 33 = HTTP range error; reset partial file before retrying
                if status.code() == Some(33) {
                    let _ = std::fs::remove_file(&part_dest);
                }

                last_err = format!(
                    "Download interrupted (exit {:?}). Click again to resume.",
                    status.code()
                );
                if attempt + 1 < MAX_ATTEMPTS {
                    let wait_secs = (1u64 << attempt.min(3)).min(8);
                    std::thread::sleep(Duration::from_secs(wait_secs));
                }
            }

            if !succeeded {
                return Err(last_err);
            }

            let _ = std::fs::remove_file(&dest);
            std::fs::rename(&part_dest, &dest)
                .or_else(|_| {
                    std::fs::copy(&part_dest, &dest)?;
                    let _ = std::fs::remove_file(&part_dest);
                    Ok::<(), std::io::Error>(())
                })
                .map_err(|e| format!("Failed to finalize installer: {e}"))?;
        } else {
            let len = dest.metadata().map(|m| m.len()).unwrap_or(expected);
            let _ = on_progress.send(ProgressPayload {
                current: len,
                total: len,
                message: "Installing update...".to_string(),
                phase: "install".to_string(),
            });
        }

        // Launch NSIS installer silently after a short delay so this process can exit
        // and release its .exe lock, then relaunch RustyZip automatically.
        // Write a temporary .cmd script instead of passing inline quoted args to
        // `cmd.exe /C`, because Rust escapes `"` as `\"` (MSVC rules), which breaks `start ""`.
        #[cfg(target_os = "windows")]
        {
            let dest_s = dest.to_string_lossy().replace('"', "\"\"");
            let relaunch_line = current_exe
                .as_ref()
                .map(|p| {
                    format!(
                        "\r\nstart \"\" \"{}\"",
                        p.to_string_lossy().replace('"', "\"\"")
                    )
                })
                .unwrap_or_default();
            let bat_path = dir.join("run-update.cmd");
            let bat_contents = format!(
                "@echo off\r\nping 127.0.0.1 -n 3 >nul\r\nstart /wait \"\" \"{dest_s}\" /S{relaunch_line}\r\n"
            );
            std::fs::write(&bat_path, bat_contents)
                .map_err(|e| format!("Failed to write update launcher script: {e}"))?;
            std::process::Command::new("cmd.exe")
                .arg("/C")
                .arg(&bat_path)
                .creation_flags(CREATE_NO_WINDOW)
                .spawn()
                .map_err(|e| format!("Failed to launch silent installer: {e}"))?;
        }

        #[cfg(not(target_os = "windows"))]
        {
            let _ = current_exe;
            std::process::Command::new(&dest)
                .spawn()
                .map_err(|e| format!("Failed to launch installer: {e}"))?;
        }

        Ok::<String, String>(dest.to_string_lossy().into_owned())
    })
    .await
    .map_err(|e| format!("Updater task failed: {e}"))??;

    let handle = app.clone();
    std::thread::spawn(move || {
        std::thread::sleep(Duration::from_millis(350));
        handle.exit(0);
    });

    Ok(dest_str)
}

#[cfg(target_os = "windows")]
fn set_windows_keep_awake(prevent: bool) {
    use std::sync::{mpsc, OnceLock};
    static TX: OnceLock<mpsc::Sender<bool>> = OnceLock::new();
    let tx = TX.get_or_init(|| {
        let (sender, receiver) = mpsc::channel::<bool>();
        let _ = std::thread::Builder::new()
            .name("rzy-keep-awake".to_string())
            .spawn(move || {
                #[link(name = "kernel32")]
                extern "system" {
                    fn SetThreadExecutionState(es_flags: u32) -> u32;
                }
                const ES_CONTINUOUS: u32 = 0x8000_0000;
                const ES_SYSTEM_REQUIRED: u32 = 0x0000_0001;
                while let Ok(active) = receiver.recv() {
                    let flags = if active {
                        ES_CONTINUOUS | ES_SYSTEM_REQUIRED
                    } else {
                        ES_CONTINUOUS
                    };
                    unsafe {
                        SetThreadExecutionState(flags);
                    }
                }
                unsafe {
                    SetThreadExecutionState(ES_CONTINUOUS);
                }
            });
        sender
    });
    let _ = tx.send(prevent);
}

#[tauri::command]
pub fn set_prevent_sleep_cmd(prevent: bool) {
    #[cfg(target_os = "windows")]
    set_windows_keep_awake(prevent);
    #[cfg(not(target_os = "windows"))]
    let _ = prevent;
}

fn collect_incomplete_cache_files(save_dir: &str) -> Vec<(PathBuf, u64)> {
    let mut out = Vec::new();
    let mut scan = |dir: PathBuf, matcher: &dyn Fn(&str) -> bool| {
        if let Ok(entries) = std::fs::read_dir(dir) {
            for entry in entries.flatten() {
                let path = entry.path();
                if let Some(name) = path.file_name().and_then(|s| s.to_str()) {
                    let lower = name.to_ascii_lowercase();
                    if matcher(&lower) {
                        if let Ok(meta) = entry.metadata() {
                            if meta.is_file() {
                                out.push((path, meta.len()));
                            }
                        }
                    }
                }
            }
        }
    };

    if !save_dir.trim().is_empty() {
        scan(PathBuf::from(save_dir), &|n| {
            n.ends_with(".rprpart") || n.ends_with(".rprtmp")
        });
    }
    let tmp = std::env::temp_dir();
    scan(tmp.clone(), &|n| n.starts_with("rpr_pack_") && n.ends_with(".rzx"));
    scan(tmp.join("RustyZip-Update"), &|n| n.ends_with(".part"));
    scan(tmp.join("RustyZip-Addons"), &|n| n.ends_with(".part"));
    out
}

#[tauri::command]
pub fn get_incomplete_cache_info_cmd(state: State<'_, AppState>) -> IncompleteCacheInfo {
    let save_dir = state.link_config.lock().unwrap().save_dir.clone();
    let files = collect_incomplete_cache_files(&save_dir);
    let total_bytes = files.iter().map(|(_, sz)| *sz).sum();
    IncompleteCacheInfo {
        file_count: files.len(),
        total_bytes,
    }
}

#[tauri::command]
pub fn clear_incomplete_cache_cmd(state: State<'_, AppState>) -> IncompleteCacheInfo {
    let save_dir = state.link_config.lock().unwrap().save_dir.clone();
    let files = collect_incomplete_cache_files(&save_dir);
    for (path, _) in files {
        let _ = std::fs::remove_file(path);
    }
    // Re-scan in case an active transfer currently holds a lock on a file
    let remaining = collect_incomplete_cache_files(&save_dir);
    let total_bytes = remaining.iter().map(|(_, sz)| *sz).sum();
    IncompleteCacheInfo {
        file_count: remaining.len(),
        total_bytes,
    }
}
