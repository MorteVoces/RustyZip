use std::collections::HashMap;
use std::fs;
use std::path::{Path, PathBuf};
use std::process::Command;
use std::sync::{Mutex, OnceLock};
use std::time::{Duration, Instant};

use rpr_core::archive;
use serde::{Deserialize, Serialize};
use tauri::ipc::Channel;
use tauri::{AppHandle, Manager};

use crate::models::ProgressPayload;

const UPDATE_CACHE_TTL: Duration = Duration::from_secs(10 * 60);
static UPDATE_CACHE: OnceLock<Mutex<Option<(Instant, Vec<AddonUpdateInfo>)>>> = OnceLock::new();
static VERSIONS_FILE_LOCK: OnceLock<Mutex<()>> = OnceLock::new();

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

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct AddonUpdateInfo {
    pub id: String,
    pub name: String,
    pub installed_version: Option<String>,
    pub latest_version: Option<String>,
    pub has_update: bool,
    pub release_url: String,
    pub error: Option<String>,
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

fn default_versions_file_path() -> PathBuf {
    std::env::var_os("APPDATA")
        .map(PathBuf::from)
        .unwrap_or_else(std::env::temp_dir)
        .join("com.rustyzip.desktop")
        .join("addons")
        .join("versions.json")
}

fn versions_file_path(app: &AppHandle) -> PathBuf {
    app_data_root(app).join("addons").join("versions.json")
}

fn read_versions_map(path: &Path) -> HashMap<String, String> {
    let _guard = VERSIONS_FILE_LOCK
        .get_or_init(|| Mutex::new(()))
        .lock()
        .unwrap_or_else(|e| e.into_inner());
    fs::read_to_string(path)
        .ok()
        .and_then(|s| serde_json::from_str::<HashMap<String, String>>(&s).ok())
        .unwrap_or_default()
}

pub(crate) fn save_addon_version(app: &AppHandle, id: &str, tag: &str) {
    let tag = tag.trim();
    if tag.is_empty() {
        return;
    }
    let path = versions_file_path(app);
    let _guard = VERSIONS_FILE_LOCK
        .get_or_init(|| Mutex::new(()))
        .lock()
        .unwrap_or_else(|e| e.into_inner());
    let mut map: HashMap<String, String> = fs::read_to_string(&path)
        .ok()
        .and_then(|s| serde_json::from_str::<HashMap<String, String>>(&s).ok())
        .unwrap_or_default();
    map.insert(id.to_string(), tag.to_string());
    if let Some(parent) = path.parent() {
        let _ = fs::create_dir_all(parent);
    }
    if let Ok(json) = serde_json::to_string_pretty(&map) {
        let _ = fs::write(&path, json);
    }
}

fn remove_addon_version(app: &AppHandle, id: &str) {
    let path = versions_file_path(app);
    let _guard = VERSIONS_FILE_LOCK
        .get_or_init(|| Mutex::new(()))
        .lock()
        .unwrap_or_else(|e| e.into_inner());
    let Ok(raw) = fs::read_to_string(&path) else {
        return;
    };
    let Ok(mut map) = serde_json::from_str::<HashMap<String, String>>(&raw) else {
        return;
    };
    if map.remove(id).is_some() {
        if let Ok(json) = serde_json::to_string_pretty(&map) {
            let _ = fs::write(&path, json);
        }
    }
}

pub(crate) fn invalidate_update_cache() {
    if let Some(cache) = UPDATE_CACHE.get() {
        if let Ok(mut guard) = cache.lock() {
            *guard = None;
        }
    }
}

fn parse_first_version_token(line: &str) -> Option<String> {
    line.split_whitespace()
        .find(|tok| {
            let s = tok.trim_start_matches(['v', 'V']);
            s.chars().next().is_some_and(|c| c.is_ascii_digit())
        })
        .map(|s| s.to_string())
}

#[derive(Debug, Clone, PartialEq, Eq)]
struct ParsedVersion {
    nums: Vec<u64>,
    prerelease: Vec<String>,
}

fn parse_version(raw: &str) -> Option<ParsedVersion> {
    let trimmed = raw.trim().trim_start_matches(['v', 'V']);
    if trimmed.is_empty() {
        return None;
    }
    let without_build = trimmed.split('+').next().unwrap_or(trimmed);
    let (core, pre) = match without_build.split_once('-') {
        Some((c, p)) => (c, Some(p)),
        None => (without_build, None),
    };
    let mut nums = Vec::new();
    for part in core.split('.') {
        let digits: String = part.chars().take_while(|c| c.is_ascii_digit()).collect();
        if digits.is_empty() {
            if nums.is_empty() {
                return None;
            }
            break;
        }
        nums.push(digits.parse::<u64>().ok()?);
    }
    if nums.is_empty() {
        return None;
    }
    let prerelease = match pre {
        Some(p) if !p.trim().is_empty() => p
            .trim()
            .split('.')
            .filter(|s| !s.is_empty())
            .map(|s| s.to_ascii_lowercase())
            .collect(),
        _ => Vec::new(),
    };
    Some(ParsedVersion { nums, prerelease })
}

pub fn is_newer_version(installed: &str, latest: &str) -> bool {
    let (Some(inst), Some(lat)) = (parse_version(installed), parse_version(latest)) else {
        return false;
    };
    let max_len = inst.nums.len().max(lat.nums.len());
    for i in 0..max_len {
        let a = *inst.nums.get(i).unwrap_or(&0);
        let b = *lat.nums.get(i).unwrap_or(&0);
        if a != b {
            return b > a;
        }
    }
    match (inst.prerelease.is_empty(), lat.prerelease.is_empty()) {
        (true, true) => false,
        (false, true) => true,
        (true, false) => false,
        (false, false) => {
            let common = inst.prerelease.len().min(lat.prerelease.len());
            for i in 0..common {
                let a = &inst.prerelease[i];
                let b = &lat.prerelease[i];
                if a == b {
                    continue;
                }
                return match (a.parse::<u64>(), b.parse::<u64>()) {
                    (Ok(an), Ok(bn)) => bn > an,
                    (Ok(_), Err(_)) => true,
                    (Err(_), Ok(_)) => false,
                    (Err(_), Err(_)) => b > a,
                };
            }
            lat.prerelease.len() > inst.prerelease.len()
        }
    }
}

fn detect_scrcpy_version(exe_path: Option<&Path>) -> Option<String> {
    let exe = exe_path?;
    let out = silent_cmd(exe.to_string_lossy().as_ref())
        .arg("--version")
        .output()
        .ok()?;
    if !out.status.success() {
        return None;
    }
    let first = String::from_utf8_lossy(&out.stdout)
        .lines()
        .next()?
        .trim()
        .to_string();
    let parts: Vec<&str> = first.split_whitespace().collect();
    if parts.len() >= 2 && parts[0].eq_ignore_ascii_case("scrcpy") {
        Some(parts[1].to_string())
    } else {
        parse_first_version_token(&first)
    }
}

fn detect_tailscale_version(exe_path: Option<&Path>) -> Option<String> {
    let cli_exe = exe_path
        .and_then(|p| {
            let name = p.file_name()?.to_string_lossy().to_ascii_lowercase();
            if name == "tailscale.exe" {
                Some(p.to_path_buf())
            } else {
                p.parent()
                    .map(|d| d.join("tailscale.exe"))
                    .filter(|c| c.is_file())
            }
        })
        .or_else(|| {
            let candidates = [
                std::env::var_os("ProgramFiles")
                    .map(|pf| PathBuf::from(pf).join("Tailscale").join("tailscale.exe")),
                std::env::var_os("ProgramFiles(x86)")
                    .map(|pf| PathBuf::from(pf).join("Tailscale").join("tailscale.exe")),
                Some(PathBuf::from("tailscale.exe")),
            ];
            candidates
                .into_iter()
                .flatten()
                .find(|p| p.is_file() || p == Path::new("tailscale.exe"))
        })?;
    let out = silent_cmd(cli_exe.to_string_lossy().as_ref())
        .arg("version")
        .output()
        .ok()?;
    if !out.status.success() {
        return None;
    }
    let first = String::from_utf8_lossy(&out.stdout)
        .lines()
        .next()?
        .trim()
        .to_string();
    parse_first_version_token(&first)
}

#[cfg(target_os = "windows")]
fn detect_windows_uninstall_version(targets: &[&str]) -> Option<String> {
    use winreg::enums::{HKEY_CURRENT_USER, HKEY_LOCAL_MACHINE, KEY_READ};
    use winreg::RegKey;

    let roots = [
        (
            HKEY_LOCAL_MACHINE,
            r"SOFTWARE\Microsoft\Windows\CurrentVersion\Uninstall",
        ),
        (
            HKEY_LOCAL_MACHINE,
            r"SOFTWARE\WOW6432Node\Microsoft\Windows\CurrentVersion\Uninstall",
        ),
        (
            HKEY_CURRENT_USER,
            r"SOFTWARE\Microsoft\Windows\CurrentVersion\Uninstall",
        ),
    ];

    for (hive, subkey_path) in roots {
        let root = RegKey::predef(hive);
        let Ok(uninstall_key) = root.open_subkey_with_flags(subkey_path, KEY_READ) else {
            continue;
        };
        for key_name in uninstall_key.enum_keys().flatten() {
            let Ok(entry) = uninstall_key.open_subkey_with_flags(&key_name, KEY_READ) else {
                continue;
            };
            let Ok(display_name) = entry.get_value::<String, _>("DisplayName") else {
                continue;
            };
            let name_lower = display_name.trim().to_ascii_lowercase();
            let matched = targets.iter().any(|target| {
                let t = target.to_ascii_lowercase();
                if name_lower == t {
                    return true;
                }
                let Some(rest) = name_lower.strip_prefix(&t) else {
                    return false;
                };
                if !rest.starts_with([' ', '-', '_', '/', '(']) {
                    return false;
                }
                if t == "apollo" {
                    let after = rest.trim_start_matches([' ', '-', '_', '/']);
                    let looks_versioned = after
                        .chars()
                        .next()
                        .is_some_and(|c| c.is_ascii_digit() || c == 'v');
                    let publisher_ok = entry
                        .get_value::<String, _>("Publisher")
                        .is_ok_and(|p| p.to_ascii_lowercase().contains("classicoldsong"));
                    let loc_ok = entry
                        .get_value::<String, _>("InstallLocation")
                        .is_ok_and(|l| l.to_ascii_lowercase().contains("\\apollo"));
                    looks_versioned || publisher_ok || loc_ok
                } else {
                    true
                }
            });
            if !matched {
                continue;
            }
            if let Ok(version) = entry.get_value::<String, _>("DisplayVersion") {
                let trimmed = version.trim();
                if !trimmed.is_empty() {
                    return Some(trimmed.to_string());
                }
            }
        }
    }
    None
}

#[cfg(not(target_os = "windows"))]
fn detect_windows_uninstall_version(_targets: &[&str]) -> Option<String> {
    None
}

fn detect_installed_addon_version_with_map(
    id: &str,
    exe_path: Option<&Path>,
    versions: &HashMap<String, String>,
) -> Option<String> {
    if let Some(v) = versions
        .get(id)
        .map(|s| s.trim())
        .filter(|s| !s.is_empty())
    {
        return Some(v.to_string());
    }
    match id {
        "scrcpy" => detect_scrcpy_version(exe_path),
        "tailscale" => detect_tailscale_version(exe_path)
            .or_else(|| detect_windows_uninstall_version(&["Tailscale"])),
        "apollo" => detect_windows_uninstall_version(&["Apollo"]),
        "sunshine" => detect_windows_uninstall_version(&["Sunshine"]),
        "rustdesk" => detect_windows_uninstall_version(&["RustDesk"]),
        "deskflow" => detect_windows_uninstall_version(&["Deskflow"]),
        _ => None,
    }
}

pub fn detect_installed_addon_version(id: &str, exe_path: Option<&Path>) -> Option<String> {
    let versions = read_versions_map(&default_versions_file_path());
    detect_installed_addon_version_with_map(id, exe_path, &versions)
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

fn fetch_latest_github_release(
    repo: &str,
    timeout_secs: u32,
) -> Result<serde_json::Value, String> {
    let api_url = format!("https://api.github.com/repos/{repo}/releases/latest");
    let max_time = timeout_secs.to_string();
    let connect_timeout = timeout_secs.min(5).to_string();
    let out = silent_cmd("curl.exe")
        .args([
            "-fsSL",
            "--connect-timeout",
            &connect_timeout,
            "--max-time",
            &max_time,
            "-H",
            "Accept: application/vnd.github+json",
            "-H",
            "User-Agent: RustyZip-Desktop",
            &api_url,
        ])
        .output()
        .map_err(|e| format!("Failed to query GitHub for {repo}: {e}"))?;
    if !out.status.success() {
        let err = String::from_utf8_lossy(&out.stderr).trim().to_string();
        return Err(if err.is_empty() {
            format!(
                "GitHub release lookup failed for {repo} (exit {:?})",
                out.status.code()
            )
        } else {
            format!("GitHub release lookup failed for {repo}: {err}")
        });
    }
    serde_json::from_slice(&out.stdout).map_err(|e| format!("Invalid GitHub JSON for {repo}: {e}"))
}

fn fetch_latest_github_asset(
    repo: &str,
    predicate: &dyn Fn(&str) -> bool,
) -> Result<(String, String, String, u64), String> {
    let json = fetch_latest_github_release(repo, 15)?;
    let tag_name = json["tag_name"].as_str().unwrap_or("").trim().to_string();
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
    Ok((tag_name, name, url, size))
}

struct UpdateCheckTarget {
    id: &'static str,
    version_key: &'static str,
    name: &'static str,
    repo: &'static str,
    fallback_url: &'static str,
    exe_path: Option<PathBuf>,
}

#[tauri::command]
pub async fn check_addon_updates_cmd(
    app: AppHandle,
    force: Option<bool>,
) -> Vec<AddonUpdateInfo> {
    let force_refresh = force.unwrap_or(false);
    if !force_refresh {
        let cache = UPDATE_CACHE.get_or_init(|| Mutex::new(None));
        if let Ok(guard) = cache.lock() {
            if let Some((checked_at, ref cached)) = *guard {
                if checked_at.elapsed() < UPDATE_CACHE_TTL {
                    return cached.clone();
                }
            }
        }
    }

    tauri::async_runtime::spawn_blocking(move || {
        let mut targets: Vec<UpdateCheckTarget> = Vec::new();

        if let Some(exe) = resolve_addon_exe(&app, "scrcpy") {
            targets.push(UpdateCheckTarget {
                id: "scrcpy",
                version_key: "scrcpy",
                name: "scrcpy",
                repo: "Genymobile/scrcpy",
                fallback_url: "https://github.com/Genymobile/scrcpy/releases",
                exe_path: Some(exe),
            });
        }

        if let Some(exe) = resolve_addon_exe(&app, "deskflow") {
            targets.push(UpdateCheckTarget {
                id: "deskflow",
                version_key: "deskflow",
                name: "Deskflow",
                repo: "deskflow/deskflow",
                fallback_url: "https://github.com/deskflow/deskflow/releases",
                exe_path: Some(exe),
            });
        }

        let apollo_exe = resolve_apollo_exe(&app);
        let sunshine_exe = resolve_legacy_sunshine_exe(&app);
        let (apollo_svc, _) =
            crate::commands::hub_commands::query_windows_service("ApolloService");
        let (sunshine_svc, _) =
            crate::commands::hub_commands::query_windows_service("SunshineService");
        if apollo_svc || apollo_exe.is_some() {
            targets.push(UpdateCheckTarget {
                id: "sunshine",
                version_key: "apollo",
                name: "Apollo",
                repo: "ClassicOldSong/Apollo",
                fallback_url: "https://github.com/ClassicOldSong/Apollo/releases",
                exe_path: apollo_exe,
            });
        } else if sunshine_svc || sunshine_exe.is_some() {
            targets.push(UpdateCheckTarget {
                id: "sunshine",
                version_key: "sunshine",
                name: "Sunshine",
                repo: "SunshineStream/Sunshine",
                fallback_url: "https://github.com/SunshineStream/Sunshine/releases",
                exe_path: sunshine_exe,
            });
        }

        if let Some(exe) = resolve_addon_exe(&app, "rustdesk") {
            targets.push(UpdateCheckTarget {
                id: "rustdesk",
                version_key: "rustdesk",
                name: "RustDesk",
                repo: "rustdesk/rustdesk",
                fallback_url: "https://github.com/rustdesk/rustdesk/releases",
                exe_path: Some(exe),
            });
        }

        if let Some(exe) = resolve_addon_exe(&app, "tailscale") {
            targets.push(UpdateCheckTarget {
                id: "tailscale",
                version_key: "tailscale",
                name: "Tailscale",
                repo: "tailscale/tailscale",
                fallback_url: "https://tailscale.com/download/windows",
                exe_path: Some(exe),
            });
        }

        let versions = read_versions_map(&versions_file_path(&app));

        let results: Vec<AddonUpdateInfo> = std::thread::scope(|s| {
            let handles: Vec<_> = targets
                .iter()
                .map(|target| {
                    let versions_ref = &versions;
                    s.spawn(move || {
                        let installed_version = detect_installed_addon_version_with_map(
                            target.version_key,
                            target.exe_path.as_deref(),
                            versions_ref,
                        );
                        match fetch_latest_github_release(target.repo, 8) {
                            Ok(json) => {
                                let latest_version = json["tag_name"]
                                    .as_str()
                                    .map(str::trim)
                                    .filter(|v| !v.is_empty())
                                    .map(str::to_string);
                                let release_url = json["html_url"]
                                    .as_str()
                                    .map(str::trim)
                                    .filter(|u| !u.is_empty())
                                    .unwrap_or(target.fallback_url)
                                    .to_string();
                                let has_update = match (
                                    installed_version.as_deref(),
                                    latest_version.as_deref(),
                                ) {
                                    (Some(inst), Some(lat)) => is_newer_version(inst, lat),
                                    _ => false,
                                };
                                AddonUpdateInfo {
                                    id: target.id.to_string(),
                                    name: target.name.to_string(),
                                    installed_version,
                                    latest_version,
                                    has_update,
                                    release_url,
                                    error: None,
                                }
                            }
                            Err(err) => AddonUpdateInfo {
                                id: target.id.to_string(),
                                name: target.name.to_string(),
                                installed_version,
                                latest_version: None,
                                has_update: false,
                                release_url: target.fallback_url.to_string(),
                                error: Some(err),
                            },
                        }
                    })
                })
                .collect();

            handles
                .into_iter()
                .filter_map(|h| h.join().ok())
                .collect()
        });

        let cache = UPDATE_CACHE.get_or_init(|| Mutex::new(None));
        if let Ok(mut guard) = cache.lock() {
            *guard = Some((Instant::now(), results.clone()));
        }
        results
    })
    .await
    .unwrap_or_default()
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
            invalidate_update_cache();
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

        let (tag_name, asset_name, download_url, expected_size) =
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

        let version_key = if id_clone == "sunshine" || id_clone == "apollo" {
            "apollo"
        } else {
            id_clone.as_str()
        };
        save_addon_version(&app_clone, version_key, &tag_name);
        invalidate_update_cache();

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
            remove_addon_version(&app, "apollo");
            invalidate_update_cache();
        } else if managed_sunshine.exists() {
            fs::remove_dir_all(&managed_sunshine).map_err(|e| {
                format!("Failed to remove Sunshine (close it first if running): {e}")
            })?;
            remove_addon_version(&app, "sunshine");
            invalidate_update_cache();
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
        remove_addon_version(&app, &id);
        invalidate_update_cache();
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

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn semver_comparison_handles_tags_segments_and_prereleases() {
        assert!(is_newer_version("v0.3.5", "v0.4.0"));
        assert!(is_newer_version("0.3.5", "v0.3.6"));
        assert!(is_newer_version("3.1", "v3.1.1"));
        assert!(is_newer_version("1.80.0", "v1.82.0"));
        assert!(is_newer_version("1.2.3.4", "1.2.3.5"));
        assert!(is_newer_version("2025.122.141614", "v2025.628.100000"));
        assert!(is_newer_version("v1.0.0-alpha.1", "v1.0.0-beta.1"));
        assert!(is_newer_version("v1.0.0-rc.1", "v1.0.0-rc.2"));
        assert!(is_newer_version("v1.0.0-rc.2", "v1.0.0-rc.10"));
        assert!(is_newer_version("v1.0.0-rc.1", "v1.0.0"));

        assert!(!is_newer_version("3.1", "v3.1.0"));
        assert!(!is_newer_version("v3.2.0", "3.2.0"));
        assert!(!is_newer_version("1.2.3.4", "1.2.3"));
        assert!(!is_newer_version("v1.0.0", "v1.0.0-rc.1"));
        assert!(!is_newer_version("1.82.0", "1.80.0"));
        assert!(!is_newer_version("v1.0.0+build.1", "v1.0.0+build.2"));
        assert!(!is_newer_version("unknown", "v1.0.0"));
        assert!(!is_newer_version("v1.0.0", "invalid"));
        assert!(!is_newer_version("", "v1.0.0"));
    }

    #[test]
    fn parses_first_version_token() {
        assert_eq!(
            parse_first_version_token("scrcpy 3.1 <https://github.com/Genymobile/scrcpy>"),
            Some("3.1".to_string())
        );
        assert_eq!(
            parse_first_version_token("1.80.0"),
            Some("1.80.0".to_string())
        );
        assert_eq!(parse_first_version_token("no version here"), None);
    }
}
