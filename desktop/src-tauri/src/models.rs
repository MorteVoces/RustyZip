use rpr_core::link::{LinkConfig, PairingInfo, TransferRecord, TrustedPeer};
use rpr_core::models::{ArchiveEntry, ArchiveInfo, ArchiveSearchMatch};
use serde::{Deserialize, Serialize};

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct ProgressPayload {
    pub current: u64,
    pub total: u64,
    pub message: String,
    pub phase: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct DriveInfo {
    pub name: String,
    pub mount_point: String,
    pub file_system: String,
    pub total_bytes: u64,
    pub available_bytes: u64,
    pub used_bytes: u64,
    pub usage_percent: f64,
    pub is_removable: bool,
    pub kind: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct FsEntry {
    pub name: String,
    pub path: String,
    pub is_dir: bool,
    pub size: u64,
    pub modified_ms: u64,
    pub created_ms: u64,
    pub extension: String,
    pub is_archive: bool,
}

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct FileSearchBatch {
    pub entries: Vec<FsEntry>,
    pub done: bool,
    pub truncated: bool,
}

#[derive(Debug, Clone, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct CompressProRequest {
    pub input_paths: Vec<String>,
    pub output_path: String,
    pub format: String,
    pub mode: i32,
    pub password: Option<String>,
    #[serde(default)]
    pub split_size_bytes: u64,
    #[serde(default)]
    pub recovery_percent: i32,
    #[serde(default = "default_true")]
    pub auto_verify: bool,
    #[serde(default)]
    pub delete_source_after_verify: bool,
    #[serde(default)]
    pub shred_source_files: bool,
}

fn default_true() -> bool {
    true
}

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct CompressProResult {
    pub ok: bool,
    pub cancelled: bool,
    pub output_path: Option<String>,
    pub file_count: Option<usize>,
    pub output_size: Option<u64>,
    pub split_count: Option<usize>,
    pub recovery_path: Option<String>,
    pub recovery_embedded: Option<bool>,
    pub dedup_saved_bytes: Option<u64>,
    pub verified: bool,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub deleted_source_count: Option<usize>,
    pub error: Option<String>,
}

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct ListArchiveResult {
    pub ok: bool,
    pub info: Option<ArchiveInfo>,
    pub entries: Vec<ArchiveEntry>,
    pub error: Option<String>,
}

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct ExtractProResult {
    pub ok: bool,
    pub cancelled: bool,
    pub extracted_count: Option<usize>,
    pub extracted_path: Option<String>,
    pub healed: bool,
    pub heal_message: Option<String>,
    pub error: Option<String>,
}

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct ReadEntryTextResult {
    pub ok: bool,
    pub text: Option<String>,
    pub truncated: bool,
    pub error: Option<String>,
}

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct TestArchiveResult {
    pub ok: bool,
    pub valid: bool,
    pub checked_files: usize,
    pub error: Option<String>,
}

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct RepairArchiveResult {
    pub ok: bool,
    pub repaired_shards: usize,
    pub total_stripes: u64,
    pub error: Option<String>,
}

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct SearchArchivesResult {
    pub ok: bool,
    pub matches: Vec<ArchiveSearchMatch>,
    pub scanned_archives: usize,
    pub error: Option<String>,
}

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct DuplicateFileItem {
    pub path: String,
    pub name: String,
    pub modified_ms: u64,
}

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct DuplicateGroup {
    pub blake3_hex: String,
    pub file_size: u64,
    pub wasted_bytes: u64,
    pub files: Vec<DuplicateFileItem>,
}

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct DuplicateScanResult {
    pub ok: bool,
    pub cancelled: bool,
    pub groups: Vec<DuplicateGroup>,
    pub scanned_files: usize,
    pub total_wasted_bytes: u64,
    pub error: Option<String>,
}

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct ShredResult {
    pub ok: bool,
    pub shredded_count: usize,
    pub failed_count: usize,
    pub error: Option<String>,
}

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct DiscoveredArchiveItem {
    pub name: String,
    pub path: String,
    pub parent_dir: String,
    pub size_bytes: u64,
    pub format: String,
    pub modified_ms: u64,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct StartupAction {
    pub action: String,
    pub paths: Vec<String>,
}

fn default_surface() -> String {
    "dark".to_string()
}

fn default_phone_mode_preset() -> String {
    "1280x720".to_string()
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", default)]
pub struct DesktopSettings {
    #[serde(default = "default_surface")]
    pub surface: String,
    pub accent: String,
    pub default_format: String,
    pub default_mode: i32,
    pub auto_start_link: bool,
    #[serde(default)]
    pub minimize_to_tray: bool,
    #[serde(default)]
    pub start_with_windows: bool,
    #[serde(default)]
    pub p2p_migrated_v3: bool,
    #[serde(default = "default_phone_mode_preset")]
    pub phone_mode_preset: String,
    pub recent_archives: Vec<String>,
}

impl Default for DesktopSettings {
    fn default() -> Self {
        Self {
            surface: default_surface(),
            accent: "copper".to_string(),
            default_format: "rzx".to_string(),
            default_mode: 1,
            auto_start_link: true,
            minimize_to_tray: false,
            start_with_windows: false,
            p2p_migrated_v3: false,
            phone_mode_preset: default_phone_mode_preset(),
            recent_archives: Vec::new(),
        }
    }
}

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct LinkStatusResponse {
    pub running: bool,
    pub port: u16,
    pub config: LinkConfig,
    pub pairing_info: PairingInfo,
    pub trusted_peers: Vec<TrustedPeer>,
    pub transfers: Vec<TransferRecord>,
}

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct DefaultPathsInfo {
    pub home_dir: String,
    pub downloads_dir: String,
    pub documents_dir: String,
    pub desktop_dir: String,
    pub default_save_dir: String,
}

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct IncompleteCacheInfo {
    pub file_count: usize,
    pub total_bytes: u64,
}
