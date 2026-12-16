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
