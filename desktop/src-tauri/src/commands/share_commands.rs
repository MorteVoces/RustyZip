use std::process::Command;
use std::sync::Arc;

use rpr_core::share::{CreateShareRequest, ShareManager, ShareStatus};
use tauri::State;

use crate::commands::addons_commands::silent_cmd;
use crate::commands::hub_commands::find_tailscale_exe;
use crate::state::AppState;

pub fn tailscale_command() -> Result<Command, String> {
    find_tailscale_exe()
        .map(|exe| silent_cmd(&exe.to_string_lossy()))
        .ok_or_else(|| {
            "Share via Link needs Tailscale. Install it from Add-ons and sign in, then try again."
                .to_string()
        })
}

/// Runs off the UI thread because starting or stopping the tunnel waits for the Tailscale CLI.
async fn with_shares<F>(shares: Arc<ShareManager>, work: F) -> Result<ShareStatus, String>
where
    F: FnOnce(&ShareManager) -> Result<(), String> + Send + 'static,
{
    tauri::async_runtime::spawn_blocking(move || {
        work(&shares)?;
        Ok(shares.status())
    })
    .await
    .map_err(|e| format!("Share task failed: {e}"))?
}

#[tauri::command]
pub async fn get_share_status_cmd(state: State<'_, AppState>) -> Result<ShareStatus, String> {
    with_shares(state.shares.clone(), |_| Ok(())).await
}

#[tauri::command]
pub async fn create_share_cmd(
    request: CreateShareRequest,
    state: State<'_, AppState>,
) -> Result<ShareStatus, String> {
    with_shares(state.shares.clone(), |s| s.create(request).map(|_| ())).await
}

#[tauri::command]
pub async fn stop_share_cmd(
    id: String,
    state: State<'_, AppState>,
) -> Result<ShareStatus, String> {
    with_shares(state.shares.clone(), move |s| {
        s.stop(&id);
        Ok(())
    })
    .await
}
