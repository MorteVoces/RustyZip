use std::fs::{self, File};
use std::io::Write;
use std::path::{Path, PathBuf};

use anyhow::{anyhow, Context, Result};
use serde::de::DeserializeOwned;
use serde::{Deserialize, Serialize};

use crate::touch_profile::{TouchDevice, TouchProfileStatus};

pub const DEFAULT_PHONE_WIDTH: u32 = 1280;
pub const DEFAULT_PHONE_HEIGHT: u32 = 720;
#[cfg(any(windows, test))]
const PREFERRED_BITS_PER_PEL: u32 = 32;
const BACKUP_APP_DIR: &str = "com.rustyzip.desktop";
const BACKUP_FILE_NAME: &str = "display_mode_backup.json";

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct DisplayModeSpec {
    pub width: u32,
    pub height: u32,
    pub refresh_hz: u32,
    pub bits_per_pel: u32,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct DisplayModeStatus {
    pub supported: bool,
    pub phone_mode: bool,
    pub current: Option<DisplayModeSpec>,
    pub original: Option<DisplayModeSpec>,
    pub preset_width: u32,
    pub preset_height: u32,
    pub message: String,
    #[serde(default)]
    pub touch: TouchProfileStatus,
}

/// Returns the atomic backup file path used to restore the user's original desktop display mode.
/// On Windows this lives at `%APPDATA%\com.rustyzip.desktop\display_mode_backup.json`,
/// falling back to the OS temp directory when `APPDATA` is unset.
pub fn backup_file_path() -> PathBuf {
    #[cfg(windows)]
    if let Some(appdata) = std::env::var_os("APPDATA") {
        if !appdata.is_empty() {
            return PathBuf::from(appdata)
                .join(BACKUP_APP_DIR)
                .join(BACKUP_FILE_NAME);
        }
    }
    std::env::temp_dir()
        .join(BACKUP_APP_DIR)
        .join(BACKUP_FILE_NAME)
}

/// Saves `spec` atomically by writing to a sibling `.tmp` file, syncing to disk, and renaming.
pub fn save_backup_atomic(path: &Path, spec: &DisplayModeSpec) -> Result<()> {
    save_json_atomic(path, spec)
}

/// Loads the saved original display mode if present and valid JSON.
pub fn load_backup(path: &Path) -> Option<DisplayModeSpec> {
    load_json(path)
}

pub(crate) fn load_json<T: DeserializeOwned>(path: &Path) -> Option<T> {
    let bytes = fs::read(path).ok()?;
    serde_json::from_slice(&bytes).ok()
}

pub(crate) fn save_json_atomic<T: Serialize>(path: &Path, spec: &T) -> Result<()> {
    let parent = path
        .parent()
        .filter(|p| !p.as_os_str().is_empty())
        .ok_or_else(|| anyhow!("Path backup display mode tidak memiliki folder induk"))?;
    fs::create_dir_all(parent)
        .with_context(|| format!("Gagal membuat folder backup '{}'", parent.display()))?;

    let tmp_name = match path.file_name().and_then(|s| s.to_str()) {
        Some(name) if !name.is_empty() => format!("{}.tmp", name),
        _ => "display_mode_backup.json.tmp".to_string(),
    };
    let tmp_path = parent.join(tmp_name);
    let payload = serde_json::to_vec_pretty(spec)
        .context("Gagal serialisasi backup display mode")?;

    let write_res: Result<()> = (|| {
        let mut f = File::create(&tmp_path)
            .with_context(|| format!("Gagal membuat file sementara '{}'", tmp_path.display()))?;
        f.write_all(&payload)?;
        f.sync_all()?;
        Ok(())
    })();

    if let Err(e) = write_res {
        let _ = fs::remove_file(&tmp_path);
        return Err(e);
    }

    if let Err(e) = fs::rename(&tmp_path, path) {
        let _ = fs::remove_file(&tmp_path);
        return Err(e).with_context(|| {
            format!(
                "Gagal memindahkan backup display mode ke '{}'",
                path.display()
            )
        });
    }
    Ok(())
}

/// Deletes the backup file if it exists (idempotent).
pub fn clear_backup(path: &Path) {
    let _ = fs::remove_file(path);
}

/// Picks the best matching display mode for `(target_w, target_h)`:
/// prefers matching `bits_per_pel`, then higher `bits_per_pel`, then highest `refresh_hz`.
pub fn select_best_mode(
    available: &[DisplayModeSpec],
    target_w: u32,
    target_h: u32,
    preferred_bpp: u32,
) -> Option<DisplayModeSpec> {
    available
        .iter()
        .filter(|m| m.width == target_w && m.height == target_h)
        .max_by_key(|m| (m.bits_per_pel == preferred_bpp, m.bits_per_pel, m.refresh_hz))
        .cloned()
}

/// Picks the mode whose shape matches the viewing device (so the stream fills its screen
/// without black bars), preferring the height closest to `near_height`.
/// Returns `None` when the monitor has no mode within 3% of the device's aspect ratio.
pub fn select_mode_for_device(
    available: &[DisplayModeSpec],
    device: &TouchDevice,
    near_height: u32,
    preferred_bpp: u32,
) -> Option<DisplayModeSpec> {
    let (long, short) = (device.width.max(device.height), device.width.min(device.height));
    if short == 0 {
        return None;
    }
    let device_aspect = long as f64 / short as f64;
    let (w, h) = available
        .iter()
        .filter(|m| m.height >= 720 && m.width > m.height)
        .filter(|m| {
            let aspect = m.width as f64 / m.height as f64;
            (aspect - device_aspect).abs() / device_aspect <= 0.03
        })
        .map(|m| (m.width, m.height))
        .min_by_key(|(_, h)| h.abs_diff(near_height))?;
    select_best_mode(available, w, h, preferred_bpp)
}

#[cfg(windows)]
mod win32 {
    use std::ffi::c_void;
    use std::mem::size_of;
    use std::ptr::{null, null_mut};

    use anyhow::{anyhow, Context, Result};

    use super::{
        backup_file_path, clear_backup, load_backup, save_backup_atomic, select_best_mode,
        select_mode_for_device, DisplayModeSpec, DisplayModeStatus, DEFAULT_PHONE_HEIGHT,
        DEFAULT_PHONE_WIDTH, PREFERRED_BITS_PER_PEL,
    };
    use crate::touch_profile::{self, TouchDevice};
    use crate::link::strip_windows_verbatim;

    const CCHDEVICENAME: usize = 32;
    const CCHFORMNAME: usize = 32;

    const ENUM_CURRENT_SETTINGS: u32 = u32::MAX;
    const DM_BITSPERPEL: u32 = 0x0004_0000;
    const DM_PELSWIDTH: u32 = 0x0008_0000;
    const DM_PELSHEIGHT: u32 = 0x0010_0000;
    const DM_DISPLAYFREQUENCY: u32 = 0x0040_0000;

    // dwflags = 0 applies dynamically (non-persistent across reboot for maximum safety).
    const CDS_DYNAMIC: u32 = 0;
    const CDS_TEST: u32 = 0x0000_0002;

    const DISP_CHANGE_SUCCESSFUL: i32 = 0;
    const DISP_CHANGE_RESTART: i32 = 1;
    const DISP_CHANGE_FAILED: i32 = -1;
    const DISP_CHANGE_BADMODE: i32 = -2;
    const DISP_CHANGE_NOTUPDATED: i32 = -3;
    const DISP_CHANGE_BADFLAGS: i32 = -4;
    const DISP_CHANGE_BADPARAM: i32 = -5;
    const DISP_CHANGE_BADDUALVIEW: i32 = -6;

    const SW_SHOWNORMAL: i32 = 1;

    #[repr(C)]
    #[derive(Clone, Copy)]
    struct DevModeW {
        dm_device_name: [u16; CCHDEVICENAME],
        dm_spec_version: u16,
        dm_driver_version: u16,
        dm_size: u16,
        dm_driver_extra: u16,
        dm_fields: u32,
        dm_position_x: i32,
        dm_position_y: i32,
        dm_display_orientation: u32,
        dm_display_fixed_output: u32,
        dm_color: i16,
        dm_duplex: i16,
        dm_y_resolution: i16,
        dm_tt_option: i16,
        dm_collate: i16,
        dm_form_name: [u16; CCHFORMNAME],
        dm_log_pixels: u16,
        dm_bits_per_pel: u32,
        dm_pels_width: u32,
        dm_pels_height: u32,
        dm_display_flags: u32,
        dm_display_frequency: u32,
        dm_icm_method: u32,
        dm_icm_intent: u32,
        dm_media_type: u32,
        dm_dither_type: u32,
        dm_reserved1: u32,
        dm_reserved2: u32,
        dm_panning_width: u32,
        dm_panning_height: u32,
    }

    const _: () = assert!(size_of::<DevModeW>() == 220);

    impl DevModeW {
        fn zeroed() -> Self {
            let mut dm: Self = unsafe { std::mem::zeroed() };
            dm.dm_size = size_of::<Self>() as u16;
            dm
        }

        fn to_spec(&self) -> DisplayModeSpec {
            DisplayModeSpec {
                width: self.dm_pels_width,
                height: self.dm_pels_height,
                refresh_hz: self.dm_display_frequency,
                bits_per_pel: self.dm_bits_per_pel,
            }
        }
    }

    #[link(name = "user32")]
    extern "system" {
        fn EnumDisplaySettingsExW(
            lpsz_device_name: *const u16,
            i_mode_num: u32,
            lp_dev_mode: *mut DevModeW,
            dw_flags: u32,
        ) -> i32;

        fn ChangeDisplaySettingsExW(
            lpsz_device_name: *const u16,
            lp_dev_mode: *mut DevModeW,
            hwnd: *mut c_void,
            dwflags: u32,
            l_param: *mut c_void,
        ) -> i32;
    }

    #[link(name = "shell32")]
    extern "system" {
        fn ShellExecuteW(
            hwnd: *mut c_void,
            lp_operation: *const u16,
            lp_file: *const u16,
            lp_parameters: *const u16,
            lp_directory: *const u16,
            n_show_cmd: i32,
        ) -> isize;
    }

    fn to_wide_null(s: &str) -> Vec<u16> {
        s.encode_utf16().chain(std::iter::once(0)).collect()
    }

    fn disp_change_error_text(code: i32) -> String {
        match code {
            DISP_CHANGE_RESTART => "Komputer perlu restart untuk menerapkan resolusi ini".to_string(),
            DISP_CHANGE_FAILED => "Driver grafis gagal menerapkan resolusi".to_string(),
            DISP_CHANGE_BADMODE => "Resolusi atau refresh rate tidak didukung monitor".to_string(),
            DISP_CHANGE_NOTUPDATED => "Tidak dapat menyimpan pengaturan tampilan".to_string(),
            DISP_CHANGE_BADFLAGS => "Parameter flag tampilan tidak valid".to_string(),
            DISP_CHANGE_BADPARAM => "Parameter DEVMODE tidak valid".to_string(),
            DISP_CHANGE_BADDUALVIEW => "Mode dual-view tidak mendukung perubahan ini".to_string(),
            other => format!("ChangeDisplaySettingsExW gagal (kode {})", other),
        }
    }

    fn shell_execute_error_text(code: isize) -> String {
        match code {
            0 => "Memori atau resource sistem tidak cukup".to_string(),
            2 => "File tidak ditemukan".to_string(),
            3 => "Folder tidak ditemukan".to_string(),
            5 => "Akses ditolak oleh Windows".to_string(),
            8 => "Memori tidak cukup untuk membuka file".to_string(),
            26 => "Terjadi konflik sharing file".to_string(),
            27 => "Asosiasi file tidak lengkap".to_string(),
            31 => "Tidak ada aplikasi di PC yang terasosiasi untuk membuka tipe file ini".to_string(),
            other => format!("ShellExecuteW gagal (kode {})", other),
        }
    }

    fn query_current_devmode() -> Option<DevModeW> {
        let mut dm = DevModeW::zeroed();
        let ok = unsafe { EnumDisplaySettingsExW(null(), ENUM_CURRENT_SETTINGS, &mut dm, 0) };
        if ok != 0 {
            Some(dm)
        } else {
            None
        }
    }

    fn enumerate_devmodes() -> Vec<DevModeW> {
        let mut out = Vec::new();
        let mut idx: u32 = 0;
        loop {
            let mut dm = DevModeW::zeroed();
            let ok = unsafe { EnumDisplaySettingsExW(null(), idx, &mut dm, 0) };
            if ok == 0 {
                break;
            }
            if dm.dm_pels_width > 0 && dm.dm_pels_height > 0 {
                out.push(dm);
            }
            idx = match idx.checked_add(1) {
                Some(next) => next,
                None => break,
            };
        }
        out
    }

    fn find_matching_devmode(spec: &DisplayModeSpec) -> Option<DevModeW> {
        enumerate_devmodes().into_iter().find(|dm| {
            dm.dm_pels_width == spec.width
                && dm.dm_pels_height == spec.height
                && dm.dm_bits_per_pel == spec.bits_per_pel
                && (spec.refresh_hz == 0 || dm.dm_display_frequency == spec.refresh_hz)
        })
    }

    fn build_devmode_from_spec(spec: &DisplayModeSpec) -> DevModeW {
        if let Some(mut matched) = find_matching_devmode(spec) {
            matched.dm_size = size_of::<DevModeW>() as u16;
            matched.dm_fields = DM_PELSWIDTH | DM_PELSHEIGHT | DM_BITSPERPEL;
            if matched.dm_display_frequency > 0 {
                matched.dm_fields |= DM_DISPLAYFREQUENCY;
            }
            return matched;
        }
        let mut dm = DevModeW::zeroed();
        dm.dm_pels_width = spec.width;
        dm.dm_pels_height = spec.height;
        dm.dm_bits_per_pel = spec.bits_per_pel;
        dm.dm_display_frequency = spec.refresh_hz;
        dm.dm_fields = DM_PELSWIDTH | DM_PELSHEIGHT;
        if spec.bits_per_pel > 0 {
            dm.dm_fields |= DM_BITSPERPEL;
        }
        if spec.refresh_hz > 0 {
            dm.dm_fields |= DM_DISPLAYFREQUENCY;
        }
        dm
    }

    fn test_and_apply_devmode(dm: &mut DevModeW) -> Result<()> {
        let test_res = unsafe {
            ChangeDisplaySettingsExW(null(), dm, null_mut(), CDS_TEST, null_mut())
        };
        if test_res != DISP_CHANGE_SUCCESSFUL {
            return Err(anyhow!(
                "Uji resolusi {}×{} @ {}Hz gagal: {}",
                dm.dm_pels_width,
                dm.dm_pels_height,
                dm.dm_display_frequency,
                disp_change_error_text(test_res)
            ));
        }

        let apply_res = unsafe {
            ChangeDisplaySettingsExW(null(), dm, null_mut(), CDS_DYNAMIC, null_mut())
        };
        if apply_res != DISP_CHANGE_SUCCESSFUL {
            return Err(anyhow!(
                "Gagal menerapkan resolusi {}×{} @ {}Hz: {}",
                dm.dm_pels_width,
                dm.dm_pels_height,
                dm.dm_display_frequency,
                disp_change_error_text(apply_res)
            ));
        }
        Ok(())
    }

    pub fn get_display_mode_status() -> DisplayModeStatus {
        let current = query_current_devmode().map(|dm| dm.to_spec());
        let backup = load_backup(&backup_file_path());
        let phone_mode = backup.is_some();
        let (preset_width, preset_height) = if phone_mode {
            current
                .as_ref()
                .map(|c| (c.width, c.height))
                .unwrap_or((DEFAULT_PHONE_WIDTH, DEFAULT_PHONE_HEIGHT))
        } else {
            (DEFAULT_PHONE_WIDTH, DEFAULT_PHONE_HEIGHT)
        };

        let message = match (&current, phone_mode) {
            (Some(cur), true) => format!(
                "Mode Layar HP aktif ({}×{} @ {}Hz)",
                cur.width, cur.height, cur.refresh_hz
            ),
            (Some(cur), false) => format!(
                "Resolusi normal ({}×{} @ {}Hz)",
                cur.width, cur.height, cur.refresh_hz
            ),
            (None, _) => "Tidak dapat membaca konfigurasi layar Windows".to_string(),
        };
        let touch = touch_profile::status();
        let message = match touch.scale_percent {
            Some(pct) if phone_mode => format!("{} · skala {}%", message, pct),
            _ => message,
        };

        DisplayModeStatus {
            supported: current.is_some(),
            phone_mode,
            current,
            original: backup,
            preset_width,
            preset_height,
            message,
            touch,
        }
    }

    pub fn set_phone_display_mode(
        enabled: bool,
        target_w: u32,
        target_h: u32,
        device: Option<TouchDevice>,
    ) -> Result<DisplayModeStatus> {
        if !enabled {
            return restore_display_mode_if_needed();
        }

        let req_w = if target_w == 0 {
            DEFAULT_PHONE_WIDTH
        } else {
            target_w
        };
        let req_h = if target_h == 0 {
            DEFAULT_PHONE_HEIGHT
        } else {
            target_h
        };

        let current_dm = query_current_devmode()
            .ok_or_else(|| anyhow!("Tidak dapat membaca resolusi layar PC saat ini"))?;
        let current_spec = current_dm.to_spec();

        let backup_path = backup_file_path();
        let created_backup = if load_backup(&backup_path).is_none() {
            save_backup_atomic(&backup_path, &current_spec)?;
            true
        } else {
            false
        };

        let all_modes: Vec<DisplayModeSpec> = enumerate_devmodes()
            .into_iter()
            .map(|dm| dm.to_spec())
            .collect();
        let preferred_bpp = if current_spec.bits_per_pel > 0 {
            current_spec.bits_per_pel
        } else {
            PREFERRED_BITS_PER_PEL
        };

        let chosen = if touch_profile::prefs().keep_resolution {
            Some(current_spec.clone())
        } else {
            // A mode shaped like the device is picked as close to the device's own
            // resolution as the monitor allows, so the stream stays sharp on its panel.
            device
                .and_then(|d| {
                    select_mode_for_device(&all_modes, &d, d.width.min(d.height), preferred_bpp)
                })
                .or_else(|| select_best_mode(&all_modes, req_w, req_h, preferred_bpp))
        };
        let best = match chosen {
            Some(spec) => spec,
            None => {
                if created_backup {
                    clear_backup(&backup_path);
                }
                return Err(anyhow!(
                    "Monitor PC tidak mendukung resolusi {}×{}",
                    req_w,
                    req_h
                ));
            }
        };

        if best != current_spec {
            let mut target_dm = build_devmode_from_spec(&best);
            if let Err(e) = test_and_apply_devmode(&mut target_dm) {
                if created_backup {
                    clear_backup(&backup_path);
                }
                return Err(e);
            }
        }

        // After the resolution change, so the automatic scale is picked for the new resolution.
        touch_profile::apply(device);

        let mut status = get_display_mode_status();
        status.preset_width = req_w;
        status.preset_height = req_h;
        Ok(status)
    }

    pub fn restore_display_mode_if_needed() -> Result<DisplayModeStatus> {
        let backup_path = backup_file_path();
        let Some(original) = load_backup(&backup_path) else {
            touch_profile::restore();
            return Ok(get_display_mode_status());
        };

        let current = query_current_devmode().map(|dm| dm.to_spec());
        let resolution_restored = if current.as_ref() != Some(&original) {
            let mut dm = build_devmode_from_spec(&original);
            test_and_apply_devmode(&mut dm).context("Gagal mengembalikan resolusi layar asli PC")
        } else {
            Ok(())
        };
        // After the resolution is back, because the saved scale is relative to the scale
        // Windows recommends for that resolution. Runs even if the resolution could not be restored.
        touch_profile::restore();
        resolution_restored?;

        clear_backup(&backup_path);

        let mut status = get_display_mode_status();
        status.phone_mode = false;
        status.original = None;
        status.message = format!(
            "Resolusi asli PC dipulihkan ({}×{} @ {}Hz)",
            original.width, original.height, original.refresh_hz
        );
        Ok(status)
    }

    pub fn open_file_on_pc(path: &str) -> Result<String> {
        let trimmed = path.trim();
        if trimmed.is_empty() {
            anyhow::bail!("Path file kosong");
        }
        let raw_path = std::path::Path::new(trimmed);
        if !raw_path.exists() {
            anyhow::bail!("File tidak ditemukan di PC: {}", trimmed);
        }

        let canon = std::fs::canonicalize(raw_path)
            .with_context(|| format!("Gagal mengakses file di PC: {}", trimmed))?;
        let clean_path = strip_windows_verbatim(&canon);
        let parent_dir = if canon.is_dir() {
            clean_path.clone()
        } else {
            canon
                .parent()
                .map(strip_windows_verbatim)
                .unwrap_or_default()
        };

        let op_w = to_wide_null("open");
        let file_w = to_wide_null(&clean_path);
        let dir_w = if parent_dir.is_empty() {
            None
        } else {
            Some(to_wide_null(&parent_dir))
        };
        let dir_ptr = dir_w.as_ref().map(|v| v.as_ptr()).unwrap_or(null());

        let ret = unsafe {
            ShellExecuteW(
                null_mut(),
                op_w.as_ptr(),
                file_w.as_ptr(),
                null(),
                dir_ptr,
                SW_SHOWNORMAL,
            )
        };
        if ret <= 32 {
            anyhow::bail!(
                "Gagal membuka '{}' di PC: {}",
                clean_path,
                shell_execute_error_text(ret)
            );
        }

        Ok(clean_path)
    }

    /// Safely restores display mode (if Phone Mode is active) and schedules a graceful
    /// 5-second Windows shutdown or restart so the encrypted RPC reply reaches Android cleanly.
    pub fn trigger_pc_power_action(action: &str) -> Result<String> {
        let normalized = action.trim().to_ascii_lowercase();
        let (flag, label) = match normalized.as_str() {
            "shutdown" => ("/s", "Shutdown PC dijadwalkan dalam 5 detik"),
            "restart" => ("/r", "Restart PC dijadwalkan dalam 5 detik"),
            other => anyhow::bail!("Aksi power tidak valid: '{}' (gunakan 'shutdown' atau 'restart')", other),
        };

        // Always restore original resolution before shutting down / restarting.
        let _ = restore_display_mode_if_needed();

        use std::os::windows::process::CommandExt;
        const CREATE_NO_WINDOW: u32 = 0x0800_0000;
        let status = std::process::Command::new("shutdown.exe")
            .args([flag, "/t", "5", "/c", "RustyZip Remote Power Action"])
            .creation_flags(CREATE_NO_WINDOW)
            .status()
            .with_context(|| format!("Gagal menjalankan shutdown.exe untuk {}", normalized))?;

        if !status.success() {
            anyhow::bail!("shutdown.exe keluar dengan kode {:?}", status.code());
        }
        Ok(label.to_string())
    }
}

#[cfg(not(windows))]
mod fallback {
    use anyhow::{anyhow, Result};

    use super::{DisplayModeStatus, DEFAULT_PHONE_HEIGHT, DEFAULT_PHONE_WIDTH};

    pub fn get_display_mode_status() -> DisplayModeStatus {
        DisplayModeStatus {
            supported: false,
            phone_mode: false,
            current: None,
            original: None,
            preset_width: DEFAULT_PHONE_WIDTH,
            preset_height: DEFAULT_PHONE_HEIGHT,
            message: "Fitur ini hanya didukung di Windows PC".to_string(),
            touch: Default::default(),
        }
    }

    pub fn set_phone_display_mode(
        _enabled: bool,
        _target_w: u32,
        _target_h: u32,
        _device: Option<crate::touch_profile::TouchDevice>,
    ) -> Result<DisplayModeStatus> {
        Err(anyhow!("Fitur ini hanya didukung di Windows PC"))
    }

    pub fn restore_display_mode_if_needed() -> Result<DisplayModeStatus> {
        Ok(get_display_mode_status())
    }

    pub fn open_file_on_pc(_path: &str) -> Result<String> {
        Err(anyhow!("Fitur ini hanya didukung di Windows PC"))
    }

    pub fn trigger_pc_power_action(_action: &str) -> Result<String> {
        Err(anyhow!("Fitur ini hanya didukung di Windows PC"))
    }
}

#[cfg(windows)]
pub use win32::{
    get_display_mode_status, open_file_on_pc, restore_display_mode_if_needed,
    set_phone_display_mode, trigger_pc_power_action,
};

#[cfg(not(windows))]
pub use fallback::{
    get_display_mode_status, open_file_on_pc, restore_display_mode_if_needed,
    set_phone_display_mode, trigger_pc_power_action,
};

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn select_best_mode_prefers_bpp_and_highest_refresh() {
        let modes = vec![
            DisplayModeSpec {
                width: 1280,
                height: 720,
                refresh_hz: 60,
                bits_per_pel: 32,
            },
            DisplayModeSpec {
                width: 1280,
                height: 720,
                refresh_hz: 120,
                bits_per_pel: 16,
            },
            DisplayModeSpec {
                width: 1280,
                height: 720,
                refresh_hz: 100,
                bits_per_pel: 32,
            },
            DisplayModeSpec {
                width: 1920,
                height: 1080,
                refresh_hz: 144,
                bits_per_pel: 32,
            },
        ];

        let best = select_best_mode(&modes, 1280, 720, PREFERRED_BITS_PER_PEL).unwrap();
        assert_eq!(best.width, 1280);
        assert_eq!(best.height, 720);
        assert_eq!(best.bits_per_pel, 32);
        assert_eq!(best.refresh_hz, 100);
        assert!(select_best_mode(&modes, 800, 600, PREFERRED_BITS_PER_PEL).is_none());
    }

    #[test]
    fn select_mode_for_device_matches_aspect_or_declines() {
        let mode = |width, height| DisplayModeSpec {
            width,
            height,
            refresh_hz: 60,
            bits_per_pel: 32,
        };
        let modes = vec![
            mode(1024, 768),
            mode(1280, 720),
            mode(1280, 800),
            mode(1680, 1050),
            mode(1920, 1080),
        ];
        let device = |width, height| TouchDevice {
            width,
            height,
            tablet: false,
        };

        // 16:10 tablet held in portrait: closest 16:10 mode to the 720p preset.
        let best = select_mode_for_device(&modes, &device(1600, 2560), 720, 32).unwrap();
        assert_eq!((best.width, best.height), (1280, 800));
        // 4:3 tablet.
        let best = select_mode_for_device(&modes, &device(2048, 1536), 720, 32).unwrap();
        assert_eq!((best.width, best.height), (1024, 768));
        // 20:9 phone: no monitor mode has that shape, caller falls back to the preset.
        assert!(select_mode_for_device(&modes, &device(2400, 1080), 720, 32).is_none());
        assert!(select_mode_for_device(&modes, &device(0, 0), 720, 32).is_none());
    }

    #[test]
    fn backup_atomic_round_trip() {
        let dir = std::env::temp_dir().join(format!("rzy_disp_unit_{}", std::process::id()));
        let _ = fs::remove_dir_all(&dir);
        let path = dir.join("display_mode_backup.json");
        let spec = DisplayModeSpec {
            width: 2560,
            height: 1440,
            refresh_hz: 165,
            bits_per_pel: 32,
        };

        assert!(load_backup(&path).is_none());
        save_backup_atomic(&path, &spec).unwrap();
        assert_eq!(load_backup(&path), Some(spec));
        clear_backup(&path);
        assert!(load_backup(&path).is_none());

        let _ = fs::remove_dir_all(&dir);
    }
}
