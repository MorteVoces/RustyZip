use std::path::PathBuf;
use std::sync::atomic::{AtomicBool, AtomicUsize, Ordering};
use std::sync::Mutex;

use memchr::memmem;
use rayon::prelude::*;

use crate::archive::list_archive;
use crate::format::ArchiveFormat;
use crate::models::ArchiveSearchMatch;
use crate::stream_io::thermal_safe_threads;

fn contains_case_insensitive(
    finder: &memmem::Finder<'_>,
    haystack: &str,
    scratch: &mut Vec<u8>,
) -> bool {
    scratch.clear();
    if haystack.is_ascii() {
        scratch.extend(haystack.bytes().map(|b| b.to_ascii_lowercase()));
    } else {
        scratch.extend_from_slice(haystack.to_lowercase().as_bytes());
    }
    finder.find(scratch).is_some()
}

/// Search entry paths across multiple archives in parallel using a thermal-safe Rayon pool (2..=4 threads).
/// Gracefully skips corrupt, unreadable, or password-header-locked archives and stops at `max_results`.
pub fn search_in_archives(
    archive_paths: &[PathBuf],
    query: &str,
    max_results: usize,
) -> (Vec<ArchiveSearchMatch>, usize) {
    if query.is_empty() || max_results == 0 || archive_paths.is_empty() {
        return (Vec::new(), 0);
    }

    let needle = query.to_lowercase();
    let finder = memmem::Finder::new(needle.as_bytes());
    let stop = AtomicBool::new(false);
    let scanned_archives = AtomicUsize::new(0);
    let results = Mutex::new(Vec::<ArchiveSearchMatch>::with_capacity(max_results.min(256)));

    let scan_one = |path: &PathBuf| {
        if stop.load(Ordering::Relaxed) {
            return;
        }
        if !path.is_file() || ArchiveFormat::detect(path).is_none() {
            return;
        }
        let Ok((_, entries)) = list_archive(path, None) else {
            // Gracefully skip corrupt or password-header-locked archives
            return;
        };
        if stop.load(Ordering::Relaxed) {
            return;
        }
        scanned_archives.fetch_add(1, Ordering::Relaxed);

        let archive_path_str = path.to_string_lossy().into_owned();
        let archive_name = path
            .file_name()
            .and_then(|s| s.to_str())
            .unwrap_or("")
            .to_string();

        let mut scratch = Vec::with_capacity(128);
        let mut local_matches = Vec::new();
        for entry in entries {
            if stop.load(Ordering::Relaxed) {
                break;
            }
            if contains_case_insensitive(&finder, &entry.path, &mut scratch) {
                local_matches.push(ArchiveSearchMatch {
                    archive_path: archive_path_str.clone(),
                    archive_name: archive_name.clone(),
                    entry_path: entry.path,
                    entry_name: entry.name,
                    size: entry.size,
                    is_dir: entry.is_dir,
                });
                if local_matches.len() >= max_results {
                    break;
                }
            }
        }

        if local_matches.is_empty() {
            return;
        }

        if let Ok(mut guard) = results.lock() {
            let remaining = max_results.saturating_sub(guard.len());
            if remaining == 0 {
                stop.store(true, Ordering::Relaxed);
                return;
            }
            guard.extend(local_matches.into_iter().take(remaining));
            if guard.len() >= max_results {
                stop.store(true, Ordering::Relaxed);
            }
        }
    };

    if let Ok(pool) = rayon::ThreadPoolBuilder::new()
        .num_threads(thermal_safe_threads())
        .build()
    {
        pool.install(|| {
            archive_paths.par_iter().for_each(scan_one);
        });
    } else {
        for path in archive_paths {
            scan_one(path);
        }
    }

    let matches = results.into_inner().unwrap_or_default();
    let scanned = scanned_archives.load(Ordering::Relaxed);
    (matches, scanned)
}
