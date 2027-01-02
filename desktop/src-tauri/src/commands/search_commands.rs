//! Find files and folders by name below a folder, streaming hits to the UI as they are found.

use std::collections::VecDeque;
use std::fs;
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicU64, Ordering};
use std::time::{Duration, Instant};

use tauri::ipc::Channel;

use super::fs_commands::fs_entry_from;
use crate::models::{FileSearchBatch, FsEntry};

const MAX_RESULTS: usize = 1000;
const BATCH_INTERVAL: Duration = Duration::from_millis(150);

/// Only the newest search may run: starting or cancelling one moves this forward.
static CURRENT_SEARCH: AtomicU64 = AtomicU64::new(0);

/// Words that must all appear in a name. `*` separates words, so `*.pdf` finds `.pdf`.
/// Keep in step with `searchTerms` in `desktop/src/api/tauri.ts`.
fn search_terms(query: &str) -> Vec<String> {
    query
        .to_lowercase()
        .split(|c: char| c.is_whitespace() || c == '*')
        .filter(|t| !t.is_empty())
        .map(str::to_string)
        .collect()
}

fn is_system_dir(name: &str) -> bool {
    name.eq_ignore_ascii_case("$recycle.bin")
        || name.eq_ignore_ascii_case("system volume information")
}

/// Walks level by level so the closest hits come first. Folders that cannot be read are skipped,
/// and links are listed but not followed. Returns whether more than `limit` items matched.
fn search_names(
    root: &Path,
    terms: &[String],
    limit: usize,
    is_cancelled: impl Fn() -> bool,
    mut on_entries: impl FnMut(Vec<FsEntry>),
) -> bool {
    let mut queue = VecDeque::from([root.to_path_buf()]);
    let mut pending = Vec::new();
    let mut found = 0usize;
    let mut last_flush = Instant::now();

    while let Some(dir) = queue.pop_front() {
        let Ok(items) = fs::read_dir(&dir) else {
            continue;
        };
        for item in items.flatten() {
            if is_cancelled() {
                return false;
            }
            let raw_name = item.file_name();
            let name = raw_name.to_string_lossy();
            let is_real_dir = item.file_type().map(|t| t.is_dir()).unwrap_or(false);
            if is_real_dir {
                if is_system_dir(&name) {
                    continue;
                }
                queue.push_back(item.path());
            }
            let lower = name.to_lowercase();
            if terms.iter().all(|t| lower.contains(t.as_str())) {
                if let Some(entry) = fs_entry_from(&item) {
                    if found == limit {
                        on_entries(pending);
                        return true;
                    }
                    found += 1;
                    pending.push(entry);
                }
            }
            if !pending.is_empty() && last_flush.elapsed() >= BATCH_INTERVAL {
                on_entries(std::mem::take(&mut pending));
                last_flush = Instant::now();
            }
        }
    }
    on_entries(pending);
    false
}

/// The final batch has `done` set. It travels on the channel, not as the return value, because
/// the return value can reach the UI before the last entries do.
#[tauri::command]
pub async fn search_files_cmd(
    root: String,
    query: String,
    on_batch: Channel<FileSearchBatch>,
) -> Result<(), String> {
    let id = CURRENT_SEARCH.fetch_add(1, Ordering::SeqCst) + 1;
    tauri::async_runtime::spawn_blocking(move || {
        let root = PathBuf::from(root.trim());
        if !root.is_dir() {
            return Err(format!("Path is not a directory: {}", root.display()));
        }
        let terms = search_terms(&query);
        let truncated = !terms.is_empty()
            && search_names(
                &root,
                &terms,
                MAX_RESULTS,
                || CURRENT_SEARCH.load(Ordering::SeqCst) != id,
                |entries| {
                    let _ = on_batch.send(FileSearchBatch {
                        entries,
                        done: false,
                        truncated: false,
                    });
                },
            );
        let _ = on_batch.send(FileSearchBatch {
            entries: Vec::new(),
            done: true,
            truncated,
        });
        Ok(())
    })
    .await
    .map_err(|e| format!("Search task failed: {}", e))?
}

#[tauri::command]
pub fn cancel_file_search_cmd() {
    CURRENT_SEARCH.fetch_add(1, Ordering::SeqCst);
}

#[cfg(test)]
mod tests {
    use super::*;

    struct TempTree(PathBuf);

    impl TempTree {
        fn new(tag: &str, files: &[&str]) -> Self {
            let root = std::env::temp_dir().join(format!("rz-search-{}-{}", tag, std::process::id()));
            let _ = fs::remove_dir_all(&root);
            fs::create_dir_all(&root).unwrap();
            for f in files {
                let p = root.join(f);
                fs::create_dir_all(p.parent().unwrap()).unwrap();
                fs::write(p, b"x").unwrap();
            }
            Self(root)
        }

        fn search(&self, query: &str, limit: usize) -> (Vec<String>, bool) {
            let mut names = Vec::new();
            let truncated = search_names(&self.0, &search_terms(query), limit, || false, |batch| {
                names.extend(batch.into_iter().map(|e| {
                    Path::new(&e.path)
                        .strip_prefix(&self.0)
                        .unwrap()
                        .to_string_lossy()
                        .replace('\\', "/")
                }))
            });
            (names, truncated)
        }
    }

    impl Drop for TempTree {
        fn drop(&mut self) {
            let _ = fs::remove_dir_all(&self.0);
        }
    }

    #[test]
    fn finds_names_in_subfolders_closest_first() {
        let t = TempTree::new("deep", &["a/b/c/Laporan.pdf", "laporan.txt", "a/other.pdf"]);
        let (names, truncated) = t.search("LAPORAN", 10);
        assert_eq!(names, ["laporan.txt", "a/b/c/Laporan.pdf"]);
        assert!(!truncated);
    }

    #[test]
    fn matches_folders_all_words_and_star_patterns() {
        let t = TempTree::new("words", &["Foto Bali 2026/img.jpg", "bali.pdf", "foto.pdf"]);
        assert_eq!(t.search("2026 foto", 10).0, ["Foto Bali 2026"]);
        let mut pdfs = t.search("*.pdf", 10).0;
        pdfs.sort();
        assert_eq!(pdfs, ["bali.pdf", "foto.pdf"]);
    }

    #[test]
    fn skips_the_recycle_bin() {
        let t = TempTree::new("bin", &["$RECYCLE.BIN/old.txt", "keep/old.txt"]);
        assert_eq!(t.search("old", 10).0, ["keep/old.txt"]);
    }

    #[test]
    fn reports_truncation_only_when_more_items_match() {
        let t = TempTree::new("limit", &["1.txt", "2.txt", "3.txt"]);
        let (names, truncated) = t.search("txt", 2);
        assert_eq!((names.len(), truncated), (2, true));
        let (names, truncated) = t.search("txt", 3);
        assert_eq!((names.len(), truncated), (3, false));
    }

    #[test]
    fn a_cancelled_search_returns_nothing() {
        let t = TempTree::new("cancel", &["1.txt"]);
        let mut hits = 0;
        search_names(&t.0, &search_terms("txt"), 10, || true, |b| hits += b.len());
        assert_eq!(hits, 0);
    }

    #[cfg(unix)]
    #[test]
    fn does_not_follow_links_into_a_loop() {
        let t = TempTree::new("loop", &["sub/file.txt"]);
        std::os::unix::fs::symlink(&t.0, t.0.join("sub/back")).unwrap();
        assert_eq!(t.search("file", 10).0, ["sub/file.txt"]);
    }
}
