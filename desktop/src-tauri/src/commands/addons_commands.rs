use std::fs;
use std::path::{Path, PathBuf};
use std::process::Command;
use std::time::Duration;

use rpr_core::archive;
use serde::Serialize;
use tauri::ipc::Channel;
use tauri::{AppHandle, Manager};

use crate::models::ProgressPayload;

#[cfg(target_os = "windows")]
const CREATE_NO_WINDOW: u32 = 0x0800_0000;

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct AddonInfo {
    pub id: String,
    pub name: String,
    pub direction: String,
    pub description: String,
    pub license: String,
    pub repo_url: String,
    pub installed: bool,
    pub executable_path: Option<String>,
    pub install_kind: String, // "portable" | "installer"
    #[serde(skip_serializing_if = "Option::is_none")]
    pub warning: Option<String>,
}

pub(crate) fn silent_cmd(program: &str) -> Command {
    #[cfg(target_os = "windows")]
    use std::os::windows::process::CommandExt;
    let mut cmd = Command::new(program);
    #[cfg(target_os = "windows")]
    cmd.creation_flags(CREATE_NO_WINDOW);
    cmd
}

/// Shared resumable downloader (`curl.exe -C - --retry-all-errors`) writing to `*.part`
/// with real-time progress reporting via Tauri `Channel<ProgressPayload>`.
pub fn download_file_resumable(
    url: &str,
    dest: &Path,
    expected_size: u64,
    allowed_prefixes: &[&str],
    on_progress: Option<&Channel<ProgressPayload>>,
) -> Result<(), String> {
    let trimmed = url.trim();
    let allowed = allowed_prefixes.iter().any(|p| trimmed.starts_with(p))
        || trimmed.starts_with("https://objects.githubusercontent.com/");
    if !allowed {
        return Err("Download URL origin is not in the trusted allowlist".to_string());
    }

    if let Some(parent) = dest.parent() {
        fs::create_dir_all(parent).map_err(|e| format!("Failed to create directory: {e}"))?;
    }

    let part_dest = PathBuf::from(format!("{}.part", dest.to_string_lossy()));
    if let Ok(m) = part_dest.metadata() {
        if expected_size > 0 && m.len() > expected_size {
            let _ = fs::remove_file(&part_dest);
        }
    }

    const MAX_ATTEMPTS: u32 = 5;
    let mut last_err = String::new();
    let mut succeeded = false;

    for attempt in 0..MAX_ATTEMPTS {
        let mut child = silent_cmd("curl.exe")
            .args([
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
            .arg(trimmed)
            .spawn()
            .map_err(|e| format!("Failed to run curl.exe: {e}"))?;

        let status = loop {
            if let Some(ch) = on_progress {
                if let Ok(meta) = part_dest.metadata() {
                    let _ = ch.send(ProgressPayload {
                        current: meta.len(),
                        total: expected_size,
                        message: if attempt > 0 {
                            format!("Resuming download (retry {attempt})...")
                        } else {
                            "Downloading...".to_string()
                        },
                        phase: "download".to_string(),
                    });
                }
            }
            match child.try_wait() {
                Ok(Some(st)) => break st,
                Ok(None) => std::thread::sleep(Duration::from_millis(150)),
                Err(e) => return Err(format!("Download error: {e}")),
            }
        };

        let len = part_dest.metadata().map(|m| m.len()).unwrap_or(0);
        if status.success() && len > 10_000 && (expected_size == 0 || len == expected_size) {
            succeeded = true;
            break;
        }
        if status.code() == Some(33) {
            let _ = fs::remove_file(&part_dest);
        }
        last_err = format!(
            "Download interrupted (exit {:?}). Click again to resume.",
            status.code()
        );
        if attempt + 1 < MAX_ATTEMPTS {
            let secs = (1u64 << attempt.min(3)).min(8);
            std::thread::sleep(Duration::from_secs(secs));
        }
    }

    if !succeeded {
        return Err(last_err);
    }

    let _ = fs::remove_file(dest);
    fs::rename(&part_dest, dest)
        .or_else(|_| {
            fs::copy(&part_dest, dest)?;
            let _ = fs::remove_file(&part_dest);
            Ok::<(), std::io::Error>(())
        })
        .map_err(|e| format!("Failed to finalize download: {e}"))?;
    Ok(())
}

fn app_data_root(app: &AppHandle) -> PathBuf {
    app.path()
        .app_data_dir()
        .unwrap_or_else(|_| std::env::temp_dir().join("rustyzip-desktop"))
}

fn addon_dir(app: &AppHandle, id: &str) -> PathBuf {
    if id == "scrcpy" {
        app_data_root(app).join("scrcpy")
    } else {
        app_data_root(app).join("addons").join(id)
    }
}

fn find_nested_exe(dir: &Path, exe_name: &str) -> Option<PathBuf> {
    let direct = dir.join(exe_name);
    if direct.is_file() {
        return Some(direct);
    }
    if let Ok(entries) = fs::read_dir(dir) {
        for entry in entries.flatten() {
            let p = entry.path();
            if p.is_dir() {
                let nested = p.join(exe_name);
                if nested.is_file() {
                    return Some(nested);
                }
            }
        }
    }
    None
}

fn find_nested_any_exe(dir: &Path, exe_names: &[&str]) -> Option<PathBuf> {
    for exe_name in exe_names {
        if let Some(found) = find_nested_exe(dir, exe_name) {
            return Some(found);
        }
    }
    None
}

pub(crate) fn resolve_apollo_exe(app: &AppHandle) -> Option<PathBuf> {
    let managed = addon_dir(app, "apollo");
    if let Some(found) = find_nested_any_exe(&managed, &["apollo.exe", "sunshine.exe"]) {
        return Some(found);
    }
    let mut dirs = vec![PathBuf::from(r"C:\Program Files\Apollo")];
    if let Some(pf) = std::env::var_os("ProgramFiles") {
        let p = PathBuf::from(pf).join("Apollo");
        if !dirs.iter().any(|d| d == &p) {
            dirs.push(p);
        }
    }
    if let Some(pf86) = std::env::var_os("ProgramFiles(x86)") {
        let p = PathBuf::from(pf86).join("Apollo");
        if !dirs.iter().any(|d| d == &p) {
            dirs.push(p);
        }
    }
    for dir in dirs {
        for exe_name in ["apollo.exe", "sunshine.exe"] {
            let candidate = dir.join(exe_name);
            if candidate.is_file() {
                return Some(candidate);
            }
        }
    }
    None
}

pub(crate) fn resolve_legacy_sunshine_exe(app: &AppHandle) -> Option<PathBuf> {
    let managed = addon_dir(app, "sunshine");
    if let Some(found) = find_nested_exe(&managed, "sunshine.exe") {
        return Some(found);
    }
    let mut dirs = vec![PathBuf::from(r"C:\Program Files\Sunshine")];
    if let Some(pf) = std::env::var_os("ProgramFiles") {
        let p = PathBuf::from(pf).join("Sunshine");
        if !dirs.iter().any(|d| d == &p) {
            dirs.push(p);
        }
    }
    for dir in dirs {
        let candidate = dir.join("sunshine.exe");
        if candidate.is_file() {
            return Some(candidate);
        }
    }
    None
}

pub(crate) fn resolve_addon_exe(app: &AppHandle, id: &str) -> Option<PathBuf> {
    if id == "apollo" {
        return resolve_apollo_exe(app);
    }
    if id == "sunshine" {
        return resolve_apollo_exe(app).or_else(|| resolve_legacy_sunshine_exe(app));
    }

    let local_app = std::env::var_os("LOCALAPPDATA").map(PathBuf::from);
    let prog_files = std::env::var_os("ProgramFiles").map(PathBuf::from);
    let prog_files_x86 = std::env::var_os("ProgramFiles(x86)").map(PathBuf::from);
    let managed = addon_dir(app, id);

    let (exe_name, extra_dirs): (&str, Vec<PathBuf>) = match id {
        "scrcpy" => ("scrcpy.exe", vec![]),
        "deskflow" => {
            let mut v = Vec::new();
            if let Some(ref pf) = prog_files {
                v.push(pf.join("Deskflow"));
            }
            if let Some(ref la) = local_app {
                v.push(la.join("Programs").join("Deskflow"));
            }
            ("deskflow.exe", v)
        }
        "rustdesk" => {
            let mut v = Vec::new();
            if let Some(ref pf) = prog_files {
                v.push(pf.join("RustDesk"));
            }
            if let Some(ref la) = local_app {
                v.push(la.join("Programs").join("RustDesk"));
            }
            ("rustdesk.exe", v)
        }
        "tailscale" => {
            let mut v = Vec::new();
            if let Some(ref pf) = prog_files {
                v.push(pf.join("Tailscale"));
            }
            if let Some(ref pf86) = prog_files_x86 {
                v.push(pf86.join("Tailscale"));
            }
            ("tailscale-ipn.exe", v)
        }
        _ => return None,
    };

    if let Some(found) = find_nested_exe(&managed, exe_name) {
        return Some(found);
    }
    for dir in &extra_dirs {
        let candidate = dir.join(exe_name);
        if candidate.is_file() {
            return Some(candidate);
        }
    }
    if id == "tailscale" {
        for dir in &extra_dirs {
            let candidate = dir.join("tailscale.exe");
            if candidate.is_file() {
                return Some(candidate);
            }
        }
    }
    None
}

fn build_addon_info(app: &AppHandle, id: &str) -> Option<AddonInfo> {
    if id == "sunshine" || id == "apollo" {
        let apollo_exe = resolve_apollo_exe(app);
        let sunshine_exe = resolve_legacy_sunshine_exe(app);
        let (apollo_svc, _) = crate::commands::hub_commands::query_windows_service("ApolloService");
        let (sunshine_svc, _) =
            crate::commands::hub_commands::query_windows_service("SunshineService");
        let apollo_installed = apollo_svc || apollo_exe.is_some();
        let sunshine_installed = sunshine_svc || sunshine_exe.is_some();

        let (name, description, repo_url, installed, executable_path, warning) = if apollo_installed
        {
            (
                "Apollo",
                "Virtual Display (20:9), Clipboard Sync & 60–120 FPS NVENC/AMF/QSV streaming for Moonlight on Android.",
                "https://github.com/ClassicOldSong/Apollo",
                true,
                apollo_exe.map(|p| p.to_string_lossy().into_owned()),
                None,
            )
        } else if sunshine_installed {
            (
                "Sunshine",
                "Installed (legacy). Self-hosted 60–120 FPS GPU game/screen streaming host for Moonlight on Android.",
                "https://github.com/SunshineStream/Sunshine",
                true,
                sunshine_exe.map(|p| p.to_string_lossy().into_owned()),
                Some(
                    "Apollo is recommended for Virtual Display (20:9) & Clipboard Sync. Uninstall Sunshine first to avoid port 47989/47990 conflicts."
                        .to_string(),
                ),
            )
        } else {
            (
                "Apollo",
                "Default GPU streaming host — Virtual Display (20:9), Clipboard Sync & NVENC/AMF/QSV for Moonlight on Android.",
                "https://github.com/ClassicOldSong/Apollo",
                false,
                None,
                None,
            )
        };

        return Some(AddonInfo {
            id: "sunshine".to_string(),
            name: name.to_string(),
            direction: "PC → Phone (Gaming)".to_string(),
            description: description.to_string(),
            license: "GPL-3.0".to_string(),
            repo_url: repo_url.to_string(),
            installed,
            executable_path,
            install_kind: "installer".to_string(),
            warning,
        });
    }

    let exe = resolve_addon_exe(app, id);
    let installed = exe.is_some();
    let executable_path = exe.map(|p| p.to_string_lossy().into_owned());
    let info = match id {
        "scrcpy" => AddonInfo {
            id: "scrcpy".to_string(),
            name: "scrcpy".to_string(),
            direction: "PC → Android".to_string(),
            description: "Mirror & control your Android screen (USB/Wi-Fi, Virtual Display, KB/Mouse-only).".to_string(),
            license: "Apache-2.0".to_string(),
            repo_url: "https://github.com/Genymobile/scrcpy".to_string(),
            installed,
            executable_path,
            install_kind: "portable".to_string(),
            warning: None,
        },
        "deskflow" => AddonInfo {
            id: "deskflow".to_string(),
            name: "Deskflow".to_string(),
            direction: "PC ↔ Laptop".to_string(),
            description: "Software KVM to glide your mouse, keyboard & clipboard seamlessly across PCs.".to_string(),
            license: "GPL-2.0".to_string(),
            repo_url: "https://github.com/deskflow/deskflow".to_string(),
            installed,
            executable_path,
            install_kind: "installer".to_string(),
            warning: None,
        },
        "rustdesk" => AddonInfo {
            id: "rustdesk".to_string(),
            name: "RustDesk".to_string(),
            direction: "PC ↔ Phone / PC".to_string(),
            description: "Open-source remote desktop for work & accessing your PC from outside home.".to_string(),
            license: "AGPL-3.0".to_string(),
            repo_url: "https://github.com/rustdesk/rustdesk".to_string(),
            installed,
            executable_path,
            install_kind: "portable".to_string(),
            warning: None,
        },
        "tailscale" => AddonInfo {
            id: "tailscale".to_string(),
            name: "Tailscale".to_string(),
            direction: "PC ↔ Phone (Anywhere)".to_string(),
            description: "Zero-config private WireGuard mesh VPN to reach your PC from anywhere.".to_string(),
            license: "BSD-3-Clause".to_string(),
            repo_url: "https://tailscale.com/download/windows".to_string(),
            installed,
            executable_path,
            install_kind: "installer".to_string(),
            warning: None,
        },
        _ => return None,
    };
    Some(info)
}

#[tauri::command]
pub fn list_addons_cmd(app: AppHandle) -> Vec<AddonInfo> {
    ["scrcpy", "deskflow", "sunshine", "rustdesk", "tailscale"]
        .iter()
        .filter_map(|id| build_addon_info(&app, id))
        .collect()
}

fn fetch_latest_github_asset(
    repo: &str,
    predicate: &dyn Fn(&str) -> bool,
) -> Result<(String, String, u64), String> {
    let api_url = format!("https://api.github.com/repos/{repo}/releases/latest");
    let out = silent_cmd("curl.exe")
        .args([
            "-fsSL",
            "-H",
            "Accept: application/vnd.github+json",
            "-H",
            "User-Agent: RustyZip-Desktop",
            &api_url,
        ])
        .output()
        .map_err(|e| format!("Failed to query GitHub for {repo}: {e}"))?;
    if !out.status.success() {
        return Err(format!(
            "GitHub release lookup failed for {repo}: {}",
            String::from_utf8_lossy(&out.stderr).trim()
        ));
    }
    let json: serde_json::Value =
        serde_json::from_slice(&out.stdout).map_err(|e| format!("Invalid GitHub JSON: {e}"))?;
    let assets = json["assets"]
        .as_array()
        .ok_or_else(|| format!("No release assets found for {repo}"))?;
    let asset = assets
        .iter()
        .find(|a| {
            let name = a["name"].as_str().unwrap_or("").to_ascii_lowercase();
            predicate(&name)
        })
        .ok_or_else(|| format!("No compatible Windows asset found in latest {repo} release"))?;
    let name = asset["name"].as_str().unwrap_or("addon").to_string();
    let url = asset["browser_download_url"]
        .as_str()
        .ok_or_else(|| "Missing download URL".to_string())?
        .to_string();
    let size = asset["size"].as_u64().unwrap_or(0);
    Ok((name, url, size))
}

#[tauri::command]
pub async fn install_addon_cmd(
    app: AppHandle,
    id: String,
    on_progress: Channel<ProgressPayload>,
) -> Result<AddonInfo, String> {
    let id_clone = id.clone();
    let app_clone = app.clone();

    tauri::async_runtime::spawn_blocking(move || -> Result<(), String> {
        let dl_dir = std::env::temp_dir().join("RustyZip-Addons");
        fs::create_dir_all(&dl_dir).map_err(|e| format!("Failed to create temp dir: {e}"))?;

        if id_clone == "tailscale" {
            let dest_file = dl_dir.join("tailscale-setup-latest-amd64.msi");
            download_file_resumable(
                "https://pkgs.tailscale.com/stable/tailscale-setup-latest-amd64.msi",
                &dest_file,
                0,
                &["https://pkgs.tailscale.com/"],
                Some(&on_progress),
            )?;
            let _ = on_progress.send(ProgressPayload {
                current: 1,
                total: 1,
                message: "Launching Tailscale installer...".to_string(),
                phase: "install".to_string(),
            });
            #[cfg(target_os = "windows")]
            Command::new("msiexec")
                .args(["/i"])
                .arg(&dest_file)
                .spawn()
                .map_err(|e| format!("Failed to launch Tailscale MSI installer: {e}"))?;
            return Ok(());
        }

        let (repo, allow_prefixes, asset_pred): (&str, &[&str], Box<dyn Fn(&str) -> bool>) =
            match id_clone.as_str() {
                "scrcpy" => (
                    "Genymobile/scrcpy",
                    &["https://github.com/Genymobile/scrcpy/"],
                    Box::new(|n| n.starts_with("scrcpy-win64-v") && n.ends_with(".zip")),
                ),
                "deskflow" => (
                    "deskflow/deskflow",
                    &["https://github.com/deskflow/deskflow/"],
                    Box::new(|n| {
                        n.contains("win")
                            && (n.contains("x86_64") || n.contains("amd64") || n.contains("x64"))
                            && (n.ends_with(".msi") || n.ends_with(".exe") || n.ends_with(".zip"))
                            && !n.contains("arm")
                    }),
                ),
                "sunshine" | "apollo" => {
                    let (apollo_svc, _) =
                        crate::commands::hub_commands::query_windows_service("ApolloService");
                    let (sunshine_svc, _) =
                        crate::commands::hub_commands::query_windows_service("SunshineService");
                    let apollo_installed = apollo_svc || resolve_apollo_exe(&app_clone).is_some();
                    let sunshine_installed =
                        sunshine_svc || resolve_legacy_sunshine_exe(&app_clone).is_some();
                    if !apollo_installed && sunshine_installed {
                        return Err(
                            "Sunshine is already installed. Uninstall Sunshine first in Windows Apps & Features to avoid port 47989/47990 conflicts before installing Apollo."
                                .to_string(),
                        );
                    }
                    // Default GPU streaming host is Apollo (Virtual Display 20:9 + Clipboard Sync).
                    // Preserve Sunshine allowlist prefixes alongside Apollo releases.
                    (
                        "ClassicOldSong/Apollo",
                        &[
                            "https://github.com/ClassicOldSong/Apollo/releases/",
                            "https://github.com/SunshineStream/Sunshine/",
                            "https://github.com/LizardByte/Sunshine/",
                        ],
                        Box::new(|n| {
                            n.contains("apollo")
                                && (n.ends_with(".exe") || n.ends_with(".msi"))
                                && !n.contains("arm")
                                && !n.contains("aarch64")
                                && !n.contains("debuginfo")
                                && !n.contains("portable")
                                && !n.contains("linux")
                                && !n.contains("mac")
                        }),
                    )
                }
                "rustdesk" => (
                    "rustdesk/rustdesk",
                    &["https://github.com/rustdesk/rustdesk/"],
                    Box::new(|n| {
                        n.starts_with("rustdesk-")
                            && n.ends_with("x86_64.exe")
                            && !n.contains("sciter")
                    }),
                ),
                _ => return Err(format!("Unknown add-on: {id_clone}")),
            };

        let (asset_name, download_url, expected_size) =
            fetch_latest_github_asset(repo, asset_pred.as_ref())?;
        let safe_name: String = asset_name
            .chars()
            .filter(|c| c.is_ascii_alphanumeric() || matches!(c, '.' | '-' | '_'))
            .collect();
        let dest_file = dl_dir.join(&safe_name);

        download_file_resumable(
            &download_url,
            &dest_file,
            expected_size,
            allow_prefixes,
            Some(&on_progress),
        )?;

        let lower = safe_name.to_ascii_lowercase();
        let _ = on_progress.send(ProgressPayload {
            current: expected_size.max(1),
            total: expected_size.max(1),
            message: if lower.ends_with(".zip") {
                "Extracting add-on...".to_string()
            } else {
                "Launching installer...".to_string()
            },
            phase: "install".to_string(),
        });

        let target_dir = addon_dir(&app_clone, &id_clone);
        if lower.ends_with(".zip") {
            let _ = fs::remove_dir_all(&target_dir);
            fs::create_dir_all(&target_dir)
                .map_err(|e| format!("Failed to create add-on folder: {e}"))?;
            archive::extract_all_pro(&dest_file, &target_dir, None, false, true, None)
                .map_err(|e| format!("Failed to extract {id_clone}: {e}"))?;
            let _ = fs::remove_file(&dest_file);
        } else if id_clone == "rustdesk" && lower.ends_with(".exe") {
            fs::create_dir_all(&target_dir)
                .map_err(|e| format!("Failed to create RustDesk folder: {e}"))?;
            let portable_exe = target_dir.join("rustdesk.exe");
            let _ = fs::remove_file(&portable_exe);
            fs::rename(&dest_file, &portable_exe)
                .or_else(|_| {
                    fs::copy(&dest_file, &portable_exe)?;
                    let _ = fs::remove_file(&dest_file);
                    Ok::<(), std::io::Error>(())
                })
                .map_err(|e| format!("Failed to save RustDesk: {e}"))?;
        } else if lower.ends_with(".msi") {
            #[cfg(target_os = "windows")]
            Command::new("msiexec")
                .args(["/i"])
                .arg(&dest_file)
                .spawn()
                .map_err(|e| format!("Failed to launch MSI installer: {e}"))?;
        } else {
            Command::new(&dest_file)
                .spawn()
                .map_err(|e| format!("Failed to launch installer: {e}"))?;
        }

        Ok(())
    })
    .await
    .map_err(|e| format!("Install add-on task failed: {e}"))??;

    let info_id = if id == "apollo" { "sunshine" } else { id.as_str() };
    build_addon_info(&app, info_id).ok_or_else(|| format!("Unknown add-on: {id}"))
}

#[tauri::command]
pub fn launch_addon_cmd(app: AppHandle, id: String) -> Result<(), String> {
    #[cfg(target_os = "windows")]
    {
        if id == "sunshine" || id == "apollo" {
            let (apollo_svc, _) =
                crate::commands::hub_commands::query_windows_service("ApolloService");
            let (sunshine_svc, _) =
                crate::commands::hub_commands::query_windows_service("SunshineService");
            let exe = resolve_addon_exe(&app, &id);
            if exe.is_none() && !apollo_svc && !sunshine_svc {
                return Err("Apollo is not installed yet".to_string());
            }
            if let Some(path) = exe {
                let _ = Command::new(&path).spawn();
            }
            let _ = silent_cmd("cmd")
                .args(["/C", "start", "", "https://localhost:47990"])
                .spawn();
            return Ok(());
        }
        let exe = resolve_addon_exe(&app, &id)
            .ok_or_else(|| format!("{id} is not installed yet"))?;
        if id == "tailscale" {
            let gui_exe = exe
                .parent()
                .map(|p| p.join("tailscale-ipn.exe"))
                .filter(|p| p.is_file())
                .unwrap_or(exe);
            Command::new(&gui_exe)
                .spawn()
                .map_err(|e| format!("Failed to launch Tailscale: {e}"))?;
            return Ok(());
        }
        Command::new(&exe)
            .spawn()
            .map_err(|e| format!("Failed to launch {id}: {e}"))?;
        Ok(())
    }
    #[cfg(not(target_os = "windows"))]
    {
        let _ = resolve_addon_exe(&app, &id);
        Err("Add-ons are currently supported on Windows only".to_string())
    }
}

#[tauri::command]
pub fn uninstall_addon_cmd(app: AppHandle, id: String) -> Result<AddonInfo, String> {
    if id == "sunshine" || id == "apollo" {
        let managed_apollo = addon_dir(&app, "apollo");
        let managed_sunshine = addon_dir(&app, "sunshine");
        if managed_apollo.exists() {
            fs::remove_dir_all(&managed_apollo)
                .map_err(|e| format!("Failed to remove Apollo (close it first if running): {e}"))?;
        } else if managed_sunshine.exists() {
            fs::remove_dir_all(&managed_sunshine).map_err(|e| {
                format!("Failed to remove Sunshine (close it first if running): {e}")
            })?;
        } else {
            let (apollo_svc, _) =
                crate::commands::hub_commands::query_windows_service("ApolloService");
            let (sunshine_svc, _) =
                crate::commands::hub_commands::query_windows_service("SunshineService");
            let apollo_installed = apollo_svc || resolve_apollo_exe(&app).is_some();
            let sunshine_installed =
                sunshine_svc || resolve_legacy_sunshine_exe(&app).is_some();
            if apollo_installed || sunshine_installed {
                let host_name = if apollo_installed {
                    "Apollo"
                } else {
                    "Sunshine"
                };
                #[cfg(target_os = "windows")]
                let _ = silent_cmd("cmd")
                    .args(["/C", "start", "", "ms-settings:appsfeatures"])
                    .spawn();
                return Err(format!(
                    "{host_name} is installed system-wide. Opened Windows Apps & Features to uninstall."
                ));
            }
        }
        return build_addon_info(&app, "sunshine")
            .ok_or_else(|| format!("Unknown add-on: {id}"));
    }

    let managed = addon_dir(&app, &id);
    if managed.exists() {
        fs::remove_dir_all(&managed)
            .map_err(|e| format!("Failed to remove {id} (close it first if running): {e}"))?;
    } else if resolve_addon_exe(&app, &id).is_some() {
        #[cfg(target_os = "windows")]
        let _ = silent_cmd("cmd")
            .args(["/C", "start", "", "ms-settings:appsfeatures"])
            .spawn();
        return Err(format!(
            "{id} is installed system-wide. Opened Windows Apps & Features to uninstall."
        ));
    }
    build_addon_info(&app, &id).ok_or_else(|| format!("Unknown add-on: {id}"))
}
