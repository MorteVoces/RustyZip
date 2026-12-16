use std::path::PathBuf;

use tauri::{AppHandle, Manager, State};

use crate::context_menu;
use crate::models::{DefaultPathsInfo, DesktopSettings, StartupAction};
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
    state.startup_action.lock().unwrap().take()
}

#[tauri::command]
pub fn get_desktop_settings_cmd(state: State<'_, AppState>) -> DesktopSettings {
    state.settings.lock().unwrap().clone()
}

#[tauri::command]
pub fn save_desktop_settings_cmd(
    settings: DesktopSettings,
    state: State<'_, AppState>,
) -> DesktopSettings {
    *state.settings.lock().unwrap() = settings.clone();
    state.save_settings(&settings);
    settings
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
    url: String,
    file_name: String,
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

    tauri::async_runtime::spawn_blocking(move || {
        let dir = std::env::temp_dir().join("RustyZip-Update");
        std::fs::create_dir_all(&dir).map_err(|e| format!("Failed to create temp dir: {e}"))?;
        let dest = dir.join(&final_name);

        let status = std::process::Command::new("curl.exe")
            .args(["-fSL", "--retry", "2", "-o"])
            .arg(&dest)
            .arg(&trimmed)
            .status()
            .map_err(|e| format!("Failed to run curl.exe: {e}"))?;

        if !status.success() {
            return Err("Failed to download installer from GitHub Releases".to_string());
        }

        let meta = std::fs::metadata(&dest).map_err(|e| format!("Download missing: {e}"))?;
        if meta.len() < 100_000 {
            let _ = std::fs::remove_file(&dest);
            return Err("Downloaded installer appears incomplete".to_string());
        }

        std::process::Command::new(&dest)
            .spawn()
            .map_err(|e| format!("Failed to launch installer: {e}"))?;

        Ok(dest.to_string_lossy().into_owned())
    })
    .await
    .map_err(|e| format!("Updater task failed: {e}"))?
}
