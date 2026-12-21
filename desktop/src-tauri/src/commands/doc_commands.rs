use std::fs;
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicU64, Ordering};
use std::time::{SystemTime, UNIX_EPOCH};

use rpr_core::archive;
use rpr_core::doc_reader::{self, DocumentContent};
use tauri::AppHandle;
use tauri_plugin_opener::OpenerExt;

const MAX_PDF_BYTES: u64 = 150 * 1024 * 1024;
static PDF_TMP_SEQ: AtomicU64 = AtomicU64::new(1);

struct TempDirGuard(Option<PathBuf>);

impl Drop for TempDirGuard {
    fn drop(&mut self) {
        if let Some(dir) = self.0.take() {
            let _ = fs::remove_dir_all(dir);
        }
    }
}

fn is_pdf_path(path: &Path) -> bool {
    path.extension()
        .and_then(|e| e.to_str())
        .map(|e| e.eq_ignore_ascii_case("pdf"))
        .unwrap_or(false)
}

fn is_allowed_document_or_pdf(path: &Path) -> bool {
    is_pdf_path(path) || doc_reader::is_supported_document(path)
}

fn clean_windows_path(raw: &str) -> PathBuf {
    let trimmed = raw.trim();
    let stripped = trimmed.strip_prefix(r"\\?\").unwrap_or(trimmed);
    PathBuf::from(stripped)
}

fn create_unique_temp_dir(prefix: &str) -> Result<PathBuf, String> {
    let stamp = SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_nanos())
        .unwrap_or(0);
    let seq = PDF_TMP_SEQ.fetch_add(1, Ordering::Relaxed);
    let dir = std::env::temp_dir().join(format!("{}_{}_{}_{}", prefix, std::process::id(), stamp, seq));
    fs::create_dir_all(&dir).map_err(|e| format!("Failed to create temporary folder: {}", e))?;
    Ok(dir)
}

fn read_pdf_file_checked(path: &Path) -> Result<Vec<u8>, String> {
    if !path.exists() {
        return Err(format!("PDF file not found: {}", path.display()));
    }
    let meta = fs::metadata(path).map_err(|e| format!("Failed to inspect PDF file: {}", e))?;
    if !meta.is_file() {
        return Err(format!("Path is not a file: {}", path.display()));
    }
    if meta.len() > MAX_PDF_BYTES {
        return Err(format!(
            "PDF exceeds the 150 MB in-app viewer limit ({:.1} MB). Use \"Open in Default App\" instead.",
            meta.len() as f64 / (1024.0 * 1024.0)
        ));
    }
    fs::read(path).map_err(|e| format!("Failed to read PDF file: {}", e))
}

#[tauri::command]
pub async fn parse_document_cmd(path: String) -> Result<DocumentContent, String> {
    tauri::async_runtime::spawn_blocking(move || {
        let target = clean_windows_path(&path);
        doc_reader::parse_document_file(&target)
    })
    .await
    .map_err(|e| format!("Document reader task failed: {}", e))?
}

#[tauri::command]
pub async fn parse_archive_document_cmd(
    archive_path: String,
    entry_path: String,
    password: Option<String>,
) -> Result<DocumentContent, String> {
    tauri::async_runtime::spawn_blocking(move || {
        let target = clean_windows_path(&archive_path);
        doc_reader::parse_document_in_archive(&target, &entry_path, password.as_deref())
    })
    .await
    .map_err(|e| format!("Archive document reader task failed: {}", e))?
}

#[tauri::command]
pub async fn read_pdf_bytes_cmd(path: String) -> Result<Vec<u8>, String> {
    tauri::async_runtime::spawn_blocking(move || {
        let target = clean_windows_path(&path);
        if !is_pdf_path(&target) {
            return Err(format!("Not a PDF file: {}", target.display()));
        }
        read_pdf_file_checked(&target)
    })
    .await
    .map_err(|e| format!("PDF read task failed: {}", e))?
}

#[tauri::command]
pub async fn read_archive_pdf_bytes_cmd(
    archive_path: String,
    entry_path: String,
    password: Option<String>,
) -> Result<Vec<u8>, String> {
    tauri::async_runtime::spawn_blocking(move || {
        if !is_pdf_path(Path::new(&entry_path)) {
            return Err(format!("Archive entry is not a PDF file: {}", entry_path));
        }

        let tmp_dir = create_unique_temp_dir("rzy_pdf")?;
        let _guard = TempDirGuard(Some(tmp_dir.clone()));

        let target_archive = clean_windows_path(&archive_path);
        let extracted = archive::extract_single_entry(
            &target_archive,
            &entry_path,
            &tmp_dir,
            password.as_deref(),
        )
        .map_err(|e| format!("Failed to extract PDF from archive: {}", e))?;

        read_pdf_file_checked(&extracted)
    })
    .await
    .map_err(|e| format!("Archive PDF read task failed: {}", e))?
}

#[tauri::command]
pub async fn open_document_default_app_cmd(
    app: AppHandle,
    path: Option<String>,
    archive_path: Option<String>,
    entry_path: Option<String>,
    password: Option<String>,
) -> Result<(), String> {
    let target_path = tauri::async_runtime::spawn_blocking(move || -> Result<PathBuf, String> {
        if let Some(raw) = path {
            let p = clean_windows_path(&raw);
            if !p.exists() || !p.is_file() {
                return Err(format!("Document file not found: {}", p.display()));
            }
            if !is_allowed_document_or_pdf(&p) {
                return Err(format!(
                    "Unsupported document extension for direct launch: {}",
                    p.display()
                ));
            }
            return Ok(p);
        }

        let (Some(arch), Some(entry)) = (archive_path, entry_path) else {
            return Err("Missing document path".to_string());
        };
        if !is_allowed_document_or_pdf(Path::new(&entry)) {
            return Err(format!(
                "Unsupported document extension for direct launch: {}",
                entry
            ));
        }
        let tmp_dir = create_unique_temp_dir("rzy_doc_open")?;
        let arch_path = clean_windows_path(&arch);
        archive::extract_single_entry(&arch_path, &entry, &tmp_dir, password.as_deref()).map_err(
            |e| {
                let _ = fs::remove_dir_all(&tmp_dir);
                format!("Failed to extract document: {}", e)
            },
        )
    })
    .await
    .map_err(|e| format!("Open document task failed: {}", e))??;

    app.opener()
        .open_path(target_path.to_string_lossy().into_owned(), None::<&str>)
        .map_err(|e| format!("Failed to open document in default app: {}", e))
}
