//! Touch Profile: makes the Windows desktop finger-friendly while a phone or tablet streams it.
//!
//! Applied together with Phone Mode and undone by the same restore path:
//! - raises the Windows display scale of the primary display so UI targets are finger-sized,
//!   and re-applies it when a new primary display appears (e.g. a streaming virtual display);
//! - turns on the Windows touch keyboard auto-invoke so it opens when a text field is tapped.
//!
//! Every changed value is written to a backup file *before* it is changed, so a crash or reboot
//! mid-session is recovered by `restore()` on the next start.

use std::path::PathBuf;
use std::sync::{Mutex, OnceLock};

use anyhow::Result;
use serde::{Deserialize, Serialize};

/// Windows display scale steps, in percent. Scale values are exchanged with Windows as an
/// index offset relative to the display's recommended step.
pub const DPI_STEPS: [u32; 12] = [100, 125, 150, 175, 200, 225, 250, 300, 350, 400, 450, 500];

const BACKUP_FILE_NAME: &str = "touch_profile_backup.json";
const PREFS_FILE_NAME: &str = "touch_profile_prefs.json";

/// Screen of the phone/tablet that will view the stream, in physical pixels (any orientation).
#[derive(Debug, Clone, Copy, Default, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", default)]
pub struct TouchDevice {
    pub width: u32,
    pub height: u32,
    pub tablet: bool,
}

/// PC-side preferences, owned by the desktop app settings.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", default)]
pub struct TouchPrefs {
    pub scale_enabled: bool,
    /// `0` = pick automatically from the streamed resolution; otherwise a value from `DPI_STEPS`.
    pub scale_percent: u32,
    pub keyboard: bool,
    /// Leave the monitor resolution alone (for hosts that stream their own virtual display).
    pub keep_resolution: bool,
}

impl TouchPrefs {
    pub const DEFAULT: Self = Self {
        scale_enabled: true,
        scale_percent: 0,
        keyboard: true,
        keep_resolution: false,
    };
}

impl Default for TouchPrefs {
    fn default() -> Self {
        Self::DEFAULT
    }
}

#[derive(Debug, Clone, Default, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", default)]
pub struct TouchProfileStatus {
    pub active: bool,
    /// Display scale applied by the profile, if any.
    pub scale_percent: Option<u32>,
    pub keyboard: bool,
}

static PREFS: OnceLock<Mutex<TouchPrefs>> = OnceLock::new();

fn prefs_cell() -> &'static Mutex<TouchPrefs> {
    PREFS.get_or_init(|| {
        Mutex::new(crate::display::load_json(&prefs_file_path()).unwrap_or_default())
    })
}

/// Saves the preferences next to the backup files. They take effect the next time the
/// profile is applied.
pub fn set_prefs(prefs: TouchPrefs) -> Result<()> {
    crate::display::save_json_atomic(&prefs_file_path(), &prefs)?;
    *prefs_cell().lock().unwrap() = prefs;
    Ok(())
}

pub fn prefs() -> TouchPrefs {
    *prefs_cell().lock().unwrap()
}

fn prefs_file_path() -> PathBuf {
    crate::display::backup_file_path().with_file_name(PREFS_FILE_NAME)
}

pub fn backup_file_path() -> PathBuf {
    crate::display::backup_file_path().with_file_name(BACKUP_FILE_NAME)
}

/// Picks the display scale for a stream of `width`×`height` pixels viewed on a phone or tablet.
///
/// Aims for a logical desktop of about 960 px wide on a phone and 1280 px on a tablet, but never
/// lets the logical height drop below 540 / 720 px, where Windows dialogs start to get cut off.
/// Rounds down to a real Windows step.
pub fn pick_touch_scale_percent(width: u32, height: u32, tablet: bool) -> u32 {
    let (long, short) = (width.max(height), width.min(height));
    let (target_long, min_short) = if tablet { (1280, 720) } else { (960, 540) };
    let raw = (long * 100 / target_long).min(short * 100 / min_short);
    DPI_STEPS
        .iter()
        .copied()
        .filter(|step| *step <= raw)
        .max()
        .unwrap_or(DPI_STEPS[0])
}

/// Converts a scale percentage into the relative index Windows expects, clamped to what the
/// display allows. `min_rel` is the (non-positive) offset of 100% from the recommended step.
pub fn rel_for_percent(min_rel: i32, max_rel: i32, percent: u32) -> i32 {
    let idx = DPI_STEPS
        .iter()
        .rposition(|step| *step <= percent)
        .unwrap_or(0) as i32;
    (idx + min_rel).clamp(min_rel, max_rel.max(min_rel))
}

/// Inverse of `rel_for_percent`.
pub fn percent_for_rel(min_rel: i32, rel: i32) -> Option<u32> {
    usize::try_from(rel - min_rel)
        .ok()
        .and_then(|idx| DPI_STEPS.get(idx).copied())
}

#[cfg(windows)]
mod win32 {
    use std::ffi::c_void;
    use std::mem::size_of;
    use std::ptr::null_mut;
    use std::sync::atomic::{AtomicBool, Ordering};
    use std::sync::Mutex;
    use std::time::Duration;

    use serde::{Deserialize, Serialize};

    use super::{
        backup_file_path, percent_for_rel, pick_touch_scale_percent, prefs, rel_for_percent,
        TouchDevice, TouchProfileStatus,
    };
    use crate::display::{clear_backup, load_json, save_json_atomic};

    const QDC_ONLY_ACTIVE_PATHS: u32 = 0x0000_0002;
    const MODE_INFO_TYPE_SOURCE: u32 = 1;
    // Undocumented but long-stable device-info types used by the Windows Settings app itself.
    const DEVICE_INFO_GET_DPI_SCALE: i32 = -3;
    const DEVICE_INFO_SET_DPI_SCALE: i32 = -4;

    const HKEY_CURRENT_USER: isize = 0x8000_0001u32 as i32 as isize;
    const RRF_RT_REG_DWORD: u32 = 0x0000_0010;
    const REG_DWORD: u32 = 4;
    const TABLET_TIP_KEY: &str = r"Software\Microsoft\TabletTip\1.7";
    /// Windows 11: 0 = never, 1 = when no keyboard attached, 2 = always.
    const VALUE_TAP_INVOKE: &str = "TouchKeyboardTapInvoke";
    /// Windows 10: show the touch keyboard outside tablet mode.
    const VALUE_DESKTOP_AUTO_INVOKE: &str = "EnableDesktopModeAutoInvoke";

    const WATCH_INTERVAL: Duration = Duration::from_millis(1500);

    #[repr(C)]
    #[derive(Clone, Copy, PartialEq, Eq)]
    struct Luid {
        low: u32,
        high: i32,
    }

    #[repr(C)]
    #[derive(Clone, Copy)]
    struct PathSourceInfo {
        adapter_id: Luid,
        id: u32,
        mode_info_idx: u32,
        status_flags: u32,
    }

    #[repr(C)]
    #[derive(Clone, Copy)]
    struct PathTargetInfo {
        adapter_id: Luid,
        id: u32,
        mode_info_idx: u32,
        output_technology: u32,
        rotation: u32,
        scaling: u32,
        refresh_numerator: u32,
        refresh_denominator: u32,
        scan_line_ordering: u32,
        target_available: i32,
        status_flags: u32,
    }

    #[repr(C)]
    #[derive(Clone, Copy)]
    struct PathInfo {
        source: PathSourceInfo,
        target: PathTargetInfo,
        flags: u32,
    }

    /// `DISPLAYCONFIG_MODE_INFO`. The union is kept opaque; for a source mode it starts with
    /// `width: u32, height: u32, pixel_format: u32, position: POINTL`.
    #[repr(C)]
    #[derive(Clone, Copy)]
    struct ModeInfo {
        info_type: u32,
        id: u32,
        adapter_id: Luid,
        payload: [u64; 6],
    }

    #[repr(C)]
    struct DeviceInfoHeader {
        info_type: i32,
        size: u32,
        adapter_id: Luid,
        id: u32,
    }

    #[repr(C)]
    struct DpiScaleGet {
        header: DeviceInfoHeader,
        min_scale_rel: i32,
        cur_scale_rel: i32,
        max_scale_rel: i32,
    }

    #[repr(C)]
    struct DpiScaleSet {
        header: DeviceInfoHeader,
        scale_rel: i32,
    }

    const _: () = assert!(size_of::<PathInfo>() == 72);
    const _: () = assert!(size_of::<ModeInfo>() == 64);
    const _: () = assert!(size_of::<DpiScaleGet>() == 0x20);
    const _: () = assert!(size_of::<DpiScaleSet>() == 0x18);

    #[link(name = "user32")]
    extern "system" {
        fn GetDisplayConfigBufferSizes(flags: u32, num_paths: *mut u32, num_modes: *mut u32) -> i32;
        fn QueryDisplayConfig(
            flags: u32,
            num_paths: *mut u32,
            paths: *mut PathInfo,
            num_modes: *mut u32,
            modes: *mut ModeInfo,
            current_topology_id: *mut c_void,
        ) -> i32;
        fn DisplayConfigGetDeviceInfo(packet: *mut DeviceInfoHeader) -> i32;
        fn DisplayConfigSetDeviceInfo(packet: *mut DeviceInfoHeader) -> i32;
    }

    #[link(name = "advapi32")]
    extern "system" {
        fn RegGetValueW(
            hkey: isize,
            sub_key: *const u16,
            value: *const u16,
            flags: u32,
            value_type: *mut u32,
            data: *mut c_void,
            data_len: *mut u32,
        ) -> i32;
        fn RegSetKeyValueW(
            hkey: isize,
            sub_key: *const u16,
            value: *const u16,
            value_type: u32,
            data: *const c_void,
            data_len: u32,
        ) -> i32;
        fn RegDeleteKeyValueW(hkey: isize, sub_key: *const u16, value: *const u16) -> i32;
    }

    #[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
    #[serde(rename_all = "camelCase")]
    struct ScaleBackup {
        adapter_low: u32,
        adapter_high: i32,
        source_id: u32,
        original_rel: i32,
    }

    #[derive(Debug, Clone, Copy, Default, PartialEq, Eq, Serialize, Deserialize)]
    #[serde(rename_all = "camelCase", default)]
    struct KeyboardBackup {
        tap_invoke: Option<u32>,
        desktop_auto_invoke: Option<u32>,
    }

    #[derive(Debug, Clone, Default, Serialize, Deserialize)]
    #[serde(rename_all = "camelCase", default)]
    struct TouchBackup {
        scales: Vec<ScaleBackup>,
        keyboard: Option<KeyboardBackup>,
        applied_percent: Option<u32>,
        /// Scaling parameters, kept here so the watcher follows the latest `apply`.
        scale_enabled: bool,
        fixed_percent: u32,
        tablet: bool,
    }

    struct Source {
        adapter_id: Luid,
        id: u32,
        width: u32,
        height: u32,
    }

    /// Serialises every read-modify-write of the backup file and the settings it guards.
    static LOCK: Mutex<()> = Mutex::new(());
    static WATCHING: AtomicBool = AtomicBool::new(false);

    fn to_wide_null(s: &str) -> Vec<u16> {
        s.encode_utf16().chain(std::iter::once(0)).collect()
    }

    /// The display source positioned at the desktop origin, i.e. the primary display.
    fn primary_source() -> Option<Source> {
        let mut num_paths = 0u32;
        let mut num_modes = 0u32;
        if unsafe { GetDisplayConfigBufferSizes(QDC_ONLY_ACTIVE_PATHS, &mut num_paths, &mut num_modes) }
            != 0
        {
            return None;
        }
        let mut paths: Vec<PathInfo> = vec![unsafe { std::mem::zeroed() }; num_paths as usize];
        let mut modes: Vec<ModeInfo> = vec![unsafe { std::mem::zeroed() }; num_modes as usize];
        let rc = unsafe {
            QueryDisplayConfig(
                QDC_ONLY_ACTIVE_PATHS,
                &mut num_paths,
                paths.as_mut_ptr(),
                &mut num_modes,
                modes.as_mut_ptr(),
                null_mut(),
            )
        };
        if rc != 0 {
            return None;
        }
        paths.truncate(num_paths as usize);
        modes.truncate(num_modes as usize);

        paths.iter().find_map(|path| {
            let mode = modes.iter().find(|m| {
                m.info_type == MODE_INFO_TYPE_SOURCE
                    && m.id == path.source.id
                    && m.adapter_id == path.source.adapter_id
            })?;
            let width = mode.payload[0] as u32;
            let height = (mode.payload[0] >> 32) as u32;
            let pos_x = (mode.payload[1] >> 32) as u32 as i32;
            let pos_y = mode.payload[2] as u32 as i32;
            (pos_x == 0 && pos_y == 0).then_some(Source {
                adapter_id: path.source.adapter_id,
                id: path.source.id,
                width,
                height,
            })
        })
    }

    /// Returns `(min_rel, cur_rel, max_rel)` for a display source.
    fn get_scale(adapter_id: Luid, id: u32) -> Option<(i32, i32, i32)> {
        let mut packet = DpiScaleGet {
            header: DeviceInfoHeader {
                info_type: DEVICE_INFO_GET_DPI_SCALE,
                size: size_of::<DpiScaleGet>() as u32,
                adapter_id,
                id,
            },
            min_scale_rel: 0,
            cur_scale_rel: 0,
            max_scale_rel: 0,
        };
        let rc = unsafe { DisplayConfigGetDeviceInfo(&mut packet.header) };
        (rc == 0).then_some((
            packet.min_scale_rel,
            packet.cur_scale_rel,
            packet.max_scale_rel,
        ))
    }

    fn set_scale(adapter_id: Luid, id: u32, scale_rel: i32) -> bool {
        let mut packet = DpiScaleSet {
            header: DeviceInfoHeader {
                info_type: DEVICE_INFO_SET_DPI_SCALE,
                size: size_of::<DpiScaleSet>() as u32,
                adapter_id,
                id,
            },
            scale_rel,
        };
        unsafe { DisplayConfigSetDeviceInfo(&mut packet.header) == 0 }
    }

    fn reg_read_dword(value: &str) -> Option<u32> {
        let key = to_wide_null(TABLET_TIP_KEY);
        let name = to_wide_null(value);
        let mut data = 0u32;
        let mut len = size_of::<u32>() as u32;
        let rc = unsafe {
            RegGetValueW(
                HKEY_CURRENT_USER,
                key.as_ptr(),
                name.as_ptr(),
                RRF_RT_REG_DWORD,
                null_mut(),
                &mut data as *mut u32 as *mut c_void,
                &mut len,
            )
        };
        (rc == 0).then_some(data)
    }

    /// Writes `data`, or deletes the value when `data` is `None` (it did not exist before).
    fn reg_write_dword(value: &str, data: Option<u32>) {
        let key = to_wide_null(TABLET_TIP_KEY);
        let name = to_wide_null(value);
        unsafe {
            match data {
                Some(v) => {
                    RegSetKeyValueW(
                        HKEY_CURRENT_USER,
                        key.as_ptr(),
                        name.as_ptr(),
                        REG_DWORD,
                        &v as *const u32 as *const c_void,
                        size_of::<u32>() as u32,
                    );
                }
                None => {
                    RegDeleteKeyValueW(HKEY_CURRENT_USER, key.as_ptr(), name.as_ptr());
                }
            }
        }
    }

    /// Scales the primary display if the profile has not handled it yet.
    /// The original value is persisted before the change so a crash is always recoverable.
    fn scale_primary_if_new(backup: &mut TouchBackup) {
        let Some(src) = primary_source() else { return };
        let already_handled = backup.scales.iter().any(|s| {
            s.adapter_low == src.adapter_id.low
                && s.adapter_high == src.adapter_id.high
                && s.source_id == src.id
        });
        if already_handled {
            return;
        }
        let Some((min_rel, cur_rel, max_rel)) = get_scale(src.adapter_id, src.id) else {
            return;
        };

        let wanted = if backup.fixed_percent > 0 {
            backup.fixed_percent
        } else {
            pick_touch_scale_percent(src.width, src.height, backup.tablet)
        };
        let target_rel = rel_for_percent(min_rel, max_rel, wanted);

        backup.scales.push(ScaleBackup {
            adapter_low: src.adapter_id.low,
            adapter_high: src.adapter_id.high,
            source_id: src.id,
            original_rel: cur_rel,
        });
        backup.applied_percent = percent_for_rel(min_rel, target_rel);
        if save_json_atomic(&backup_file_path(), backup).is_err() {
            backup.scales.pop();
            return;
        }
        if target_rel != cur_rel {
            set_scale(src.adapter_id, src.id, target_rel);
        }
    }

    /// Follows the primary display while the profile is active, so a virtual display that a
    /// streaming host creates after `apply` gets the touch scale too.
    fn start_watcher() {
        if WATCHING.swap(true, Ordering::SeqCst) {
            return;
        }
        let spawned = std::thread::Builder::new()
            .name("rzy-touch-profile".to_string())
            .spawn(|| {
                loop {
                    std::thread::sleep(WATCH_INTERVAL);
                    let _guard = LOCK.lock().unwrap();
                    match load_json::<TouchBackup>(&backup_file_path()) {
                        Some(mut backup) if backup.scale_enabled => {
                            scale_primary_if_new(&mut backup)
                        }
                        _ => break,
                    }
                }
                WATCHING.store(false, Ordering::SeqCst);
            });
        if spawned.is_err() {
            WATCHING.store(false, Ordering::SeqCst);
        }
    }

    fn status_of(backup: Option<&TouchBackup>) -> TouchProfileStatus {
        match backup {
            Some(b) => TouchProfileStatus {
                active: true,
                scale_percent: b.applied_percent,
                keyboard: b.keyboard.is_some(),
            },
            None => TouchProfileStatus::default(),
        }
    }

    pub fn status() -> TouchProfileStatus {
        status_of(load_json::<TouchBackup>(&backup_file_path()).as_ref())
    }

    pub fn apply(device: Option<TouchDevice>) -> TouchProfileStatus {
        let prefs = prefs();
        if !prefs.scale_enabled && !prefs.keyboard {
            return status();
        }

        let _guard = LOCK.lock().unwrap();
        let path = backup_file_path();
        let mut backup: TouchBackup = load_json(&path).unwrap_or_default();
        backup.scale_enabled = prefs.scale_enabled;
        backup.fixed_percent = prefs.scale_percent;
        backup.tablet = device.map(|d| d.tablet).unwrap_or(false);

        if prefs.keyboard && backup.keyboard.is_none() {
            backup.keyboard = Some(KeyboardBackup {
                tap_invoke: reg_read_dword(VALUE_TAP_INVOKE),
                desktop_auto_invoke: reg_read_dword(VALUE_DESKTOP_AUTO_INVOKE),
            });
            if save_json_atomic(&path, &backup).is_ok() {
                reg_write_dword(VALUE_TAP_INVOKE, Some(2));
                reg_write_dword(VALUE_DESKTOP_AUTO_INVOKE, Some(1));
            } else {
                backup.keyboard = None;
            }
        }

        if prefs.scale_enabled {
            scale_primary_if_new(&mut backup);
        }
        // Persists the scaling parameters even when no display was scaled this time.
        let _ = save_json_atomic(&path, &backup);
        drop(_guard);

        if prefs.scale_enabled {
            start_watcher();
        }
        status_of(Some(&backup))
    }

    pub fn restore() {
        let _guard = LOCK.lock().unwrap();
        let path = backup_file_path();
        let Some(backup) = load_json::<TouchBackup>(&path) else {
            return;
        };

        for saved in &backup.scales {
            let adapter_id = Luid {
                low: saved.adapter_low,
                high: saved.adapter_high,
            };
            // A display that is gone (e.g. a closed virtual display) simply reports no scale.
            if let Some((_, cur_rel, _)) = get_scale(adapter_id, saved.source_id) {
                if cur_rel != saved.original_rel {
                    set_scale(adapter_id, saved.source_id, saved.original_rel);
                }
            }
        }
        if let Some(kb) = backup.keyboard {
            reg_write_dword(VALUE_TAP_INVOKE, kb.tap_invoke);
            reg_write_dword(VALUE_DESKTOP_AUTO_INVOKE, kb.desktop_auto_invoke);
        }
        clear_backup(&path);
    }

    #[cfg(test)]
    mod tests {
        use super::*;

        /// Read-only probe of the real display configuration and registry.
        /// Skipped on machines without an active display (e.g. headless CI).
        #[test]
        fn reads_primary_display_scale() {
            let Some(src) = primary_source() else { return };
            assert!(src.width > 0 && src.height > 0);

            let (min_rel, cur_rel, max_rel) =
                get_scale(src.adapter_id, src.id).expect("primary display reports its scale");
            assert!(min_rel <= 0 && max_rel >= min_rel);
            let current = percent_for_rel(min_rel, cur_rel.clamp(min_rel, max_rel));
            let max = percent_for_rel(min_rel, max_rel);
            println!(
                "primary {}x{} scale {:?}% (max {:?}%), touch keyboard tap-invoke {:?}",
                src.width,
                src.height,
                current,
                max,
                reg_read_dword(VALUE_TAP_INVOKE)
            );
            assert!(current.is_some() && max.is_some());
        }
    }
}

#[cfg(not(windows))]
mod fallback {
    use super::{TouchDevice, TouchProfileStatus};

    pub fn status() -> TouchProfileStatus {
        TouchProfileStatus::default()
    }

    pub fn apply(_device: Option<TouchDevice>) -> TouchProfileStatus {
        TouchProfileStatus::default()
    }

    pub fn restore() {}
}

#[cfg(windows)]
pub use win32::{apply, restore, status};

#[cfg(not(windows))]
pub use fallback::{apply, restore, status};

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn scale_follows_streamed_resolution_and_device_class() {
        // Phone Mode presets on a phone.
        assert_eq!(pick_touch_scale_percent(1280, 720, false), 125);
        assert_eq!(pick_touch_scale_percent(1600, 900, false), 150);
        // Native-resolution virtual display on a 20:9 phone: height is the limit.
        assert_eq!(pick_touch_scale_percent(2400, 1080, false), 200);
        // Portrait input is treated the same as landscape.
        assert_eq!(pick_touch_scale_percent(1080, 2400, false), 200);
        // Tablets keep a roomier desktop.
        assert_eq!(pick_touch_scale_percent(2560, 1600, true), 200);
        assert_eq!(pick_touch_scale_percent(1920, 1200, true), 150);
        // Never below 100%.
        assert_eq!(pick_touch_scale_percent(800, 480, false), 100);
    }

    #[test]
    fn rel_conversion_clamps_to_display_range() {
        // Recommended 150% (min_rel = -2), display allows up to 250% (max_rel = +4).
        assert_eq!(rel_for_percent(-2, 4, 100), -2);
        assert_eq!(rel_for_percent(-2, 4, 150), 0);
        assert_eq!(rel_for_percent(-2, 4, 200), 2);
        assert_eq!(rel_for_percent(-2, 4, 500), 4);
        // Recommended 100%, display allows only 125%.
        assert_eq!(rel_for_percent(0, 1, 200), 1);

        assert_eq!(percent_for_rel(-2, 2), Some(200));
        assert_eq!(percent_for_rel(0, 0), Some(100));
        assert_eq!(percent_for_rel(0, -1), None);
    }
}
