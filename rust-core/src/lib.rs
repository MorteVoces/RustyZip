pub mod archive;
pub mod display;
pub mod doc_reader;
pub mod format;
pub mod iso;
pub mod link;
pub mod media_opt;
pub mod models;
pub mod p2p;
pub mod recovery;
pub mod rzx;
pub mod search;
#[cfg(feature = "share")]
pub mod share;
pub mod shred;
pub mod stream_io;
pub mod touch_profile;

use std::collections::HashMap;
use std::panic::{self, AssertUnwindSafe};
use std::path::{Path, PathBuf};
use std::time::{Duration, Instant};

use jni::objects::{JClass, JObject, JString, JValue};
use jni::sys::{jboolean, jint, jlong, jstring};
use jni::JNIEnv;

use crate::archive::CANCELLED_ERR_MARKER;
use crate::models::{
    CompressProResponse, CompressResponse, CompressionMode, ExtractProResponse, ExtractResponse,
    ExtractSelectedResponse, HashFileResponse, ListResponse, ModifyZipResponse,
    OptimizeMediaResponse, ReadEntryTextResponse, SearchInArchivesResponse, ShredFilesResponse,
    TestResponse,
};

fn jstring_to_string(env: &mut JNIEnv, s: &JString) -> Option<String> {
    if s.is_null() {
        return None;
    }
    env.get_string(s).ok().map(|js| js.into())
}

fn to_jstring(env: &mut JNIEnv, s: String) -> jstring {
    match env.new_string(s) {
        Ok(js) => js.into_raw(),
        Err(_) => std::ptr::null_mut(),
    }
}

/// Emits progress to Java/Kotlin `ProgressCallback` (throttled to ~80 ms for high throughput)
/// while ALWAYS checking `isCancelled(): Boolean` immediately.
/// Returns `true` to continue, `false` if the user cancelled.
fn emit_progress_and_check_cancel(
    env: &mut JNIEnv,
    callback: &JObject,
    last_emit: &mut Instant,
    current: u64,
    total: u64,
    name: &str,
) -> bool {
    if callback.is_null() {
        return true;
    }
    let keep_going = match env.call_method(callback, "isCancelled", "()Z", &[]) {
        Ok(val) => !val.z().unwrap_or(false),
        Err(_) => {
            let _ = env.exception_clear();
            true
        }
    };
    if !keep_going {
        return false;
    }
    let is_final = total > 0 && current >= total;
    if is_final || last_emit.elapsed() >= Duration::from_millis(80) {
        *last_emit = Instant::now();
        if let Ok(jname) = env.new_string(name) {
            let _ = env.call_method(
                callback,
                "onProgress",
                "(JJLjava/lang/String;)V",
                &[
                    JValue::Long(current as i64),
                    JValue::Long(total as i64),
                    JValue::Object(&jname),
                ],
            );
        }
    }
    true
}

#[no_mangle]
pub extern "system" fn Java_com_rustyzip_app_core_NativeEngine_nativeListArchive(
    mut env: JNIEnv,
    _class: JClass,
    archive_path: JString,
    password: JString,
) -> jstring {
    let path_str = match jstring_to_string(&mut env, &archive_path) {
        Some(s) => s,
        None => {
            let resp = ListResponse {
                ok: false,
                info: None,
                entries: None,
                error: Some("Path arsip kosong".to_string()),
            };
            return to_jstring(&mut env, serde_json::to_string(&resp).unwrap_or_default());
        }
    };
    let pw = jstring_to_string(&mut env, &password);

    let result = panic::catch_unwind(AssertUnwindSafe(|| {
        archive::list_archive(Path::new(&path_str), pw.as_deref())
    }));

    let resp = match result {
        Ok(Ok((info, entries))) => ListResponse {
            ok: true,
            info: Some(info),
            entries: Some(entries),
            error: None,
        },
        Ok(Err(e)) => ListResponse {
            ok: false,
            info: None,
            entries: None,
            error: Some(e.to_string()),
        },
        Err(_) => ListResponse {
            ok: false,
            info: None,
            entries: None,
            error: Some("Terjadi kesalahan internal saat membaca arsip".to_string()),
        },
    };

    to_jstring(&mut env, serde_json::to_string(&resp).unwrap_or_default())
}

#[no_mangle]
pub extern "system" fn Java_com_rustyzip_app_core_NativeEngine_nativeExtractAll(
    mut env: JNIEnv,
    _class: JClass,
    archive_path: JString,
    dest_dir: JString,
    password: JString,
    callback: JObject,
) -> jstring {
    let path_str = match jstring_to_string(&mut env, &archive_path) {
        Some(s) => s,
        None => {
            let resp = ExtractResponse {
                ok: false,
                cancelled: false,
                extracted_count: None,
                extracted_path: None,
                error: Some("Path arsip kosong".to_string()),
            };
            return to_jstring(&mut env, serde_json::to_string(&resp).unwrap_or_default());
        }
    };
    let dest_str = match jstring_to_string(&mut env, &dest_dir) {
        Some(s) => s,
        None => {
            let resp = ExtractResponse {
                ok: false,
                cancelled: false,
                extracted_count: None,
                extracted_path: None,
                error: Some("Folder tujuan kosong".to_string()),
            };
            return to_jstring(&mut env, serde_json::to_string(&resp).unwrap_or_default());
        }
    };
    let pw = jstring_to_string(&mut env, &password);

    let has_cb = !callback.is_null();
    let result = panic::catch_unwind(AssertUnwindSafe(|| {
        let mut last_emit = Instant::now() - Duration::from_secs(1);
        if has_cb {
            let mut cb = |cur: u64, tot: u64, name: &str| -> bool {
                emit_progress_and_check_cancel(&mut env, &callback, &mut last_emit, cur, tot, name)
            };
            archive::extract_all(
                Path::new(&path_str),
                Path::new(&dest_str),
                pw.as_deref(),
                Some(&mut cb),
            )
        } else {
            archive::extract_all(
                Path::new(&path_str),
                Path::new(&dest_str),
                pw.as_deref(),
                None,
            )
        }
    }));

    let resp = match result {
        Ok(Ok(count)) => ExtractResponse {
            ok: true,
            cancelled: false,
            extracted_count: Some(count),
            extracted_path: Some(dest_str),
            error: None,
        },
        Ok(Err(e)) => {
            let msg = e.to_string();
            let is_cancelled = msg.contains(CANCELLED_ERR_MARKER);
            ExtractResponse {
                ok: false,
                cancelled: is_cancelled,
                extracted_count: None,
                extracted_path: None,
                error: Some(if is_cancelled {
                    "Dibatalkan oleh pengguna".to_string()
                } else {
                    msg
                }),
            }
        }
        Err(_) => ExtractResponse {
            ok: false,
            cancelled: false,
            extracted_count: None,
            extracted_path: None,
            error: Some("Terjadi kesalahan internal saat mengekstrak arsip".to_string()),
        },
    };

    to_jstring(&mut env, serde_json::to_string(&resp).unwrap_or_default())
}

#[no_mangle]
pub extern "system" fn Java_com_rustyzip_app_core_NativeEngine_nativeExtractEntry(
    mut env: JNIEnv,
    _class: JClass,
    archive_path: JString,
    entry_path: JString,
    dest_dir: JString,
    password: JString,
) -> jstring {
    let path_str = jstring_to_string(&mut env, &archive_path).unwrap_or_default();
    let entry_str = jstring_to_string(&mut env, &entry_path).unwrap_or_default();
    let dest_str = jstring_to_string(&mut env, &dest_dir).unwrap_or_default();
    let pw = jstring_to_string(&mut env, &password);

    let result = panic::catch_unwind(AssertUnwindSafe(|| {
        archive::extract_single_entry(
            Path::new(&path_str),
            &entry_str,
            Path::new(&dest_str),
            pw.as_deref(),
        )
    }));

    let resp = match result {
        Ok(Ok(extracted)) => ExtractResponse {
            ok: true,
            cancelled: false,
            extracted_count: Some(1),
            extracted_path: Some(extracted.to_string_lossy().to_string()),
            error: None,
        },
        Ok(Err(e)) => ExtractResponse {
            ok: false,
            cancelled: false,
            extracted_count: None,
            extracted_path: None,
            error: Some(e.to_string()),
        },
        Err(_) => ExtractResponse {
            ok: false,
            cancelled: false,
            extracted_count: None,
            extracted_path: None,
            error: Some("Terjadi kesalahan internal saat mengekstrak entri".to_string()),
        },
    };

    to_jstring(&mut env, serde_json::to_string(&resp).unwrap_or_default())
}

#[no_mangle]
pub extern "system" fn Java_com_rustyzip_app_core_NativeEngine_nativeCompress(
    mut env: JNIEnv,
    _class: JClass,
    input_paths_json: JString,
    output_path: JString,
    format: JString,
    mode: jint,
    password: JString,
    callback: JObject,
) -> jstring {
    let inputs_raw = jstring_to_string(&mut env, &input_paths_json).unwrap_or_default();
    let out_str = jstring_to_string(&mut env, &output_path).unwrap_or_default();
    let fmt_str = jstring_to_string(&mut env, &format).unwrap_or_else(|| "zip".to_string());
    let pw = jstring_to_string(&mut env, &password);
    let comp_mode = CompressionMode::from(mode);

    let input_strings: Vec<String> = match serde_json::from_str(&inputs_raw) {
        Ok(v) => v,
        Err(e) => {
            let resp = CompressResponse {
                ok: false,
                cancelled: false,
                output_path: None,
                file_count: None,
                output_size: None,
                error: Some(format!("Input path tidak valid: {}", e)),
            };
            return to_jstring(&mut env, serde_json::to_string(&resp).unwrap_or_default());
        }
    };
    let input_paths: Vec<PathBuf> = input_strings.into_iter().map(PathBuf::from).collect();

    let has_cb = !callback.is_null();
    let result = panic::catch_unwind(AssertUnwindSafe(|| {
        let mut last_emit = Instant::now() - Duration::from_secs(1);
        if has_cb {
            let mut cb = |cur: u64, tot: u64, name: &str| -> bool {
                emit_progress_and_check_cancel(&mut env, &callback, &mut last_emit, cur, tot, name)
            };
            archive::compress_files(
                &input_paths,
                Path::new(&out_str),
                &fmt_str,
                comp_mode,
                pw.as_deref(),
                Some(&mut cb),
            )
        } else {
            archive::compress_files(
                &input_paths,
                Path::new(&out_str),
                &fmt_str,
                comp_mode,
                pw.as_deref(),
                None,
            )
        }
    }));

    let resp = match result {
        Ok(Ok((count, size))) => CompressResponse {
            ok: true,
            cancelled: false,
            output_path: Some(out_str),
            file_count: Some(count),
            output_size: Some(size),
            error: None,
        },
        Ok(Err(e)) => {
            let msg = e.to_string();
            let is_cancelled = msg.contains(CANCELLED_ERR_MARKER);
            CompressResponse {
                ok: false,
                cancelled: is_cancelled,
                output_path: None,
                file_count: None,
                output_size: None,
                error: Some(if is_cancelled {
                    "Dibatalkan oleh pengguna".to_string()
                } else {
                    msg
                }),
            }
        }
        Err(_) => CompressResponse {
            ok: false,
            cancelled: false,
            output_path: None,
            file_count: None,
            output_size: None,
            error: Some("Terjadi kesalahan internal saat mengompres file".to_string()),
        },
    };

    to_jstring(&mut env, serde_json::to_string(&resp).unwrap_or_default())
}

#[no_mangle]
pub extern "system" fn Java_com_rustyzip_app_core_NativeEngine_nativeTestArchive(
    mut env: JNIEnv,
    _class: JClass,
    archive_path: JString,
    password: JString,
) -> jstring {
    let path_str = jstring_to_string(&mut env, &archive_path).unwrap_or_default();
    let pw = jstring_to_string(&mut env, &password);

    let result = panic::catch_unwind(AssertUnwindSafe(|| {
        archive::test_archive(Path::new(&path_str), pw.as_deref())
    }));

    let resp = match result {
        Ok(Ok(checked)) => TestResponse {
            ok: true,
            valid: true,
            checked_files: checked,
            error: None,
        },
        Ok(Err(e)) => TestResponse {
            ok: false,
            valid: false,
            checked_files: 0,
            error: Some(e.to_string()),
        },
        Err(_) => TestResponse {
            ok: false,
            valid: false,
            checked_files: 0,
            error: Some("Terjadi kesalahan internal saat menguji arsip".to_string()),
        },
    };

    to_jstring(&mut env, serde_json::to_string(&resp).unwrap_or_default())
}

#[no_mangle]
pub extern "system" fn Java_com_rustyzip_app_core_NativeEngine_nativeCompressPro(
    mut env: JNIEnv,
    _class: JClass,
    input_paths_json: JString,
    output_path: JString,
    format: JString,
    mode: jint,
    password: JString,
    split_size_bytes: jlong,
    recovery_percent: jint,
    auto_verify: jboolean,
    callback: JObject,
) -> jstring {
    let inputs_raw = jstring_to_string(&mut env, &input_paths_json).unwrap_or_default();
    let out_str = jstring_to_string(&mut env, &output_path).unwrap_or_default();
    let fmt_str = jstring_to_string(&mut env, &format).unwrap_or_else(|| "zip".to_string());
    let pw = jstring_to_string(&mut env, &password);
    let comp_mode = CompressionMode::from(mode);
    let split_bytes = (split_size_bytes.max(0)) as u64;
    let do_verify = auto_verify != 0;

    let input_strings: Vec<String> = match serde_json::from_str(&inputs_raw) {
        Ok(v) => v,
        Err(e) => {
            let resp = CompressProResponse {
                ok: false,
                cancelled: false,
                output_path: None,
                file_count: None,
                output_size: None,
                split_count: None,
                recovery_path: None,
                recovery_embedded: None,
                dedup_saved_bytes: None,
                verified: false,
                error: Some(format!("Input path tidak valid: {}", e)),
            };
            return to_jstring(&mut env, serde_json::to_string(&resp).unwrap_or_default());
        }
    };
    let input_paths: Vec<PathBuf> = input_strings.into_iter().map(PathBuf::from).collect();

    let has_cb = !callback.is_null();
    let result = panic::catch_unwind(AssertUnwindSafe(|| {
        let mut last_emit = Instant::now() - Duration::from_secs(1);
        if has_cb {
            let mut cb = |cur: u64, tot: u64, name: &str| -> bool {
                emit_progress_and_check_cancel(&mut env, &callback, &mut last_emit, cur, tot, name)
            };
            archive::compress_pro(
                &input_paths,
                Path::new(&out_str),
                &fmt_str,
                comp_mode,
                pw.as_deref(),
                split_bytes,
                recovery_percent,
                do_verify,
                Some(&mut cb),
            )
        } else {
            archive::compress_pro(
                &input_paths,
                Path::new(&out_str),
                &fmt_str,
                comp_mode,
                pw.as_deref(),
                split_bytes,
                recovery_percent,
                do_verify,
                None,
            )
        }
    }));

    let resp = match result {
        Ok(Ok(outcome)) => CompressProResponse {
            ok: true,
            cancelled: false,
            output_path: Some(outcome.output_path.to_string_lossy().to_string()),
            file_count: Some(outcome.file_count),
            output_size: Some(outcome.output_size),
            split_count: Some(outcome.split_count),
            recovery_path: outcome
                .recovery_path
                .map(|p| p.to_string_lossy().to_string()),
            recovery_embedded: outcome.recovery_embedded,
            dedup_saved_bytes: outcome.dedup_saved_bytes,
            verified: outcome.verified,
            error: None,
        },
        Ok(Err(e)) => {
            let msg = e.to_string();
            let is_cancelled = msg.contains(CANCELLED_ERR_MARKER);
            CompressProResponse {
                ok: false,
                cancelled: is_cancelled,
                output_path: None,
                file_count: None,
                output_size: None,
                split_count: None,
                recovery_path: None,
                recovery_embedded: None,
                dedup_saved_bytes: None,
                verified: false,
                error: Some(if is_cancelled {
                    "Dibatalkan oleh pengguna".to_string()
                } else {
                    msg
                }),
            }
        }
        Err(_) => CompressProResponse {
            ok: false,
            cancelled: false,
            output_path: None,
            file_count: None,
            output_size: None,
            split_count: None,
            recovery_path: None,
            recovery_embedded: None,
            dedup_saved_bytes: None,
            verified: false,
            error: Some("Terjadi kesalahan internal saat mengompres arsip".to_string()),
        },
    };

    to_jstring(&mut env, serde_json::to_string(&resp).unwrap_or_default())
}

#[no_mangle]
pub extern "system" fn Java_com_rustyzip_app_core_NativeEngine_nativeExtractAllPro(
    mut env: JNIEnv,
    _class: JClass,
    archive_path: JString,
    dest_dir: JString,
    password: JString,
    auto_heal: jboolean,
    overwrite: jboolean,
    callback: JObject,
) -> jstring {
    let path_str = match jstring_to_string(&mut env, &archive_path) {
        Some(s) if !s.is_empty() => s,
        _ => {
            let resp = ExtractProResponse {
                ok: false,
                cancelled: false,
                extracted_count: None,
                extracted_path: None,
                healed: false,
                heal_message: None,
                error: Some("Path arsip kosong".to_string()),
            };
            return to_jstring(&mut env, serde_json::to_string(&resp).unwrap_or_default());
        }
    };
    let dest_str = match jstring_to_string(&mut env, &dest_dir) {
        Some(s) if !s.is_empty() => s,
        _ => {
            let resp = ExtractProResponse {
                ok: false,
                cancelled: false,
                extracted_count: None,
                extracted_path: None,
                healed: false,
                heal_message: None,
                error: Some("Folder tujuan kosong".to_string()),
            };
            return to_jstring(&mut env, serde_json::to_string(&resp).unwrap_or_default());
        }
    };
    let pw = jstring_to_string(&mut env, &password);
    let do_heal = auto_heal != 0;
    let do_overwrite = overwrite != 0;

    let has_cb = !callback.is_null();
    let result = panic::catch_unwind(AssertUnwindSafe(|| {
        let mut last_emit = Instant::now() - Duration::from_secs(1);
        if has_cb {
            let mut cb = |cur: u64, tot: u64, name: &str| -> bool {
                emit_progress_and_check_cancel(&mut env, &callback, &mut last_emit, cur, tot, name)
            };
            archive::extract_all_pro(
                Path::new(&path_str),
                Path::new(&dest_str),
                pw.as_deref(),
                do_heal,
                do_overwrite,
                Some(&mut cb),
            )
        } else {
            archive::extract_all_pro(
                Path::new(&path_str),
                Path::new(&dest_str),
                pw.as_deref(),
                do_heal,
                do_overwrite,
                None,
            )
        }
    }));

    let resp = match result {
        Ok(Ok(outcome)) => ExtractProResponse {
            ok: true,
            cancelled: false,
            extracted_count: Some(outcome.extracted_count),
            extracted_path: Some(dest_str),
            healed: outcome.healed,
            heal_message: outcome.heal_message,
            error: None,
        },
        Ok(Err(e)) => {
            let msg = e.to_string();
            let is_cancelled = msg.contains(CANCELLED_ERR_MARKER);
            ExtractProResponse {
                ok: false,
                cancelled: is_cancelled,
                extracted_count: None,
                extracted_path: None,
                healed: false,
                heal_message: None,
                error: Some(if is_cancelled {
                    "Dibatalkan oleh pengguna".to_string()
                } else {
                    msg
                }),
            }
        }
        Err(_) => ExtractProResponse {
            ok: false,
            cancelled: false,
            extracted_count: None,
            extracted_path: None,
            healed: false,
            heal_message: None,
            error: Some("Terjadi kesalahan internal saat mengekstrak arsip".to_string()),
        },
    };

    to_jstring(&mut env, serde_json::to_string(&resp).unwrap_or_default())
}

#[no_mangle]
pub extern "system" fn Java_com_rustyzip_app_core_NativeEngine_nativeModifyZip(
    mut env: JNIEnv,
    _class: JClass,
    archive_path: JString,
    add_paths_json: JString,
    delete_entries_json: JString,
    rename_map_json: JString,
    password: JString,
) -> jstring {
    let path_str = match jstring_to_string(&mut env, &archive_path) {
        Some(s) if !s.is_empty() => s,
        _ => {
            let resp = ModifyZipResponse {
                ok: false,
                modified_count: None,
                error: Some("Path arsip kosong".to_string()),
            };
            return to_jstring(&mut env, serde_json::to_string(&resp).unwrap_or_default());
        }
    };
    let add_raw = jstring_to_string(&mut env, &add_paths_json).unwrap_or_default();
    let del_raw = jstring_to_string(&mut env, &delete_entries_json).unwrap_or_default();
    let ren_raw = jstring_to_string(&mut env, &rename_map_json).unwrap_or_default();
    let pw = jstring_to_string(&mut env, &password);

    let add_paths: Vec<PathBuf> = if add_raw.trim().is_empty() {
        Vec::new()
    } else {
        match serde_json::from_str::<Vec<String>>(&add_raw) {
            Ok(v) => v.into_iter().map(PathBuf::from).collect(),
            Err(e) => {
                let resp = ModifyZipResponse {
                    ok: false,
                    modified_count: None,
                    error: Some(format!("addPathsJson tidak valid: {}", e)),
                };
                return to_jstring(&mut env, serde_json::to_string(&resp).unwrap_or_default());
            }
        }
    };

    let delete_entries: Vec<String> = if del_raw.trim().is_empty() {
        Vec::new()
    } else {
        match serde_json::from_str(&del_raw) {
            Ok(v) => v,
            Err(e) => {
                let resp = ModifyZipResponse {
                    ok: false,
                    modified_count: None,
                    error: Some(format!("deleteEntriesJson tidak valid: {}", e)),
                };
                return to_jstring(&mut env, serde_json::to_string(&resp).unwrap_or_default());
            }
        }
    };

    let rename_map: HashMap<String, String> = if ren_raw.trim().is_empty() {
        HashMap::new()
    } else {
        match serde_json::from_str(&ren_raw) {
            Ok(v) => v,
            Err(e) => {
                let resp = ModifyZipResponse {
                    ok: false,
                    modified_count: None,
                    error: Some(format!("renameMapJson tidak valid: {}", e)),
                };
                return to_jstring(&mut env, serde_json::to_string(&resp).unwrap_or_default());
            }
        }
    };

    let result = panic::catch_unwind(AssertUnwindSafe(|| {
        archive::modify_archive(
            Path::new(&path_str),
            &add_paths,
            &delete_entries,
            &rename_map,
            pw.as_deref(),
        )
    }));

    let resp = match result {
        Ok(Ok(count)) => ModifyZipResponse {
            ok: true,
            modified_count: Some(count),
            error: None,
        },
        Ok(Err(e)) => ModifyZipResponse {
            ok: false,
            modified_count: None,
            error: Some(e.to_string()),
        },
        Err(_) => ModifyZipResponse {
            ok: false,
            modified_count: None,
            error: Some("Terjadi kesalahan internal saat mengedit arsip".to_string()),
        },
    };

    to_jstring(&mut env, serde_json::to_string(&resp).unwrap_or_default())
}

#[no_mangle]
pub extern "system" fn Java_com_rustyzip_app_core_NativeEngine_nativeReadEntryText(
    mut env: JNIEnv,
    _class: JClass,
    archive_path: JString,
    entry_path: JString,
    password: JString,
    max_bytes: jlong,
) -> jstring {
    let path_str = jstring_to_string(&mut env, &archive_path).unwrap_or_default();
    let entry_str = jstring_to_string(&mut env, &entry_path).unwrap_or_default();
    let pw = jstring_to_string(&mut env, &password);
    let max_len = if max_bytes <= 0 {
        512 * 1024
    } else {
        max_bytes as usize
    };

    let result = panic::catch_unwind(AssertUnwindSafe(|| {
        archive::read_entry_text(Path::new(&path_str), &entry_str, pw.as_deref(), max_len)
    }));

    let resp = match result {
        Ok(Ok((text, truncated))) => ReadEntryTextResponse {
            ok: true,
            text: Some(text),
            truncated,
            error: None,
        },
        Ok(Err(e)) => ReadEntryTextResponse {
            ok: false,
            text: None,
            truncated: false,
            error: Some(e.to_string()),
        },
        Err(_) => ReadEntryTextResponse {
            ok: false,
            text: None,
            truncated: false,
            error: Some("Terjadi kesalahan internal saat membaca teks entri".to_string()),
        },
    };

    to_jstring(&mut env, serde_json::to_string(&resp).unwrap_or_default())
}

#[no_mangle]
pub extern "system" fn Java_com_rustyzip_app_core_NativeEngine_nativeHashFile(
    mut env: JNIEnv,
    _class: JClass,
    file_path: JString,
) -> jstring {
    let path_str = match jstring_to_string(&mut env, &file_path) {
        Some(s) if !s.is_empty() => s,
        _ => {
            let resp = HashFileResponse {
                ok: false,
                hash: None,
                size: None,
                error: Some("Path file kosong".to_string()),
            };
            return to_jstring(&mut env, serde_json::to_string(&resp).unwrap_or_default());
        }
    };

    let result = panic::catch_unwind(AssertUnwindSafe(|| {
        archive::hash_file_fast(Path::new(&path_str))
    }));

    let resp = match result {
        Ok(Ok((hash, size))) => HashFileResponse {
            ok: true,
            hash: Some(hash),
            size: Some(size),
            error: None,
        },
        Ok(Err(e)) => HashFileResponse {
            ok: false,
            hash: None,
            size: None,
            error: Some(e.to_string()),
        },
        Err(_) => HashFileResponse {
            ok: false,
            hash: None,
            size: None,
            error: Some("Terjadi kesalahan internal saat menghitung hash file".to_string()),
        },
    };

    to_jstring(&mut env, serde_json::to_string(&resp).unwrap_or_default())
}

#[no_mangle]
pub extern "system" fn Java_com_rustyzip_app_core_NativeEngine_nativeSearchInArchives(
    mut env: JNIEnv,
    _class: JClass,
    archive_paths_json: JString,
    query: JString,
    max_results: jint,
) -> jstring {
    let paths_raw = jstring_to_string(&mut env, &archive_paths_json).unwrap_or_default();
    let query_str = jstring_to_string(&mut env, &query).unwrap_or_default();
    let limit = if max_results <= 0 {
        200
    } else {
        max_results as usize
    };

    let path_strings: Vec<String> = match serde_json::from_str(&paths_raw) {
        Ok(v) => v,
        Err(e) => {
            let resp = SearchInArchivesResponse {
                ok: false,
                matches: Vec::new(),
                scanned_archives: 0,
                error: Some(format!("Daftar path arsip tidak valid: {}", e)),
            };
            return to_jstring(&mut env, serde_json::to_string(&resp).unwrap_or_default());
        }
    };
    let archive_paths: Vec<PathBuf> = path_strings.into_iter().map(PathBuf::from).collect();

    let result = panic::catch_unwind(AssertUnwindSafe(|| {
        search::search_in_archives(&archive_paths, &query_str, limit)
    }));

    let resp = match result {
        Ok((matches, scanned_archives)) => SearchInArchivesResponse {
            ok: true,
            matches,
            scanned_archives,
            error: None,
        },
        Err(_) => SearchInArchivesResponse {
            ok: false,
            matches: Vec::new(),
            scanned_archives: 0,
            error: Some("Terjadi kesalahan internal saat mencari di dalam arsip".to_string()),
        },
    };

    to_jstring(&mut env, serde_json::to_string(&resp).unwrap_or_default())
}

#[no_mangle]
pub extern "system" fn Java_com_rustyzip_app_core_NativeEngine_nativeShredFiles(
    mut env: JNIEnv,
    _class: JClass,
    paths_json: JString,
) -> jstring {
    let paths_raw = jstring_to_string(&mut env, &paths_json).unwrap_or_default();
    let path_strings: Vec<String> = match serde_json::from_str(&paths_raw) {
        Ok(v) => v,
        Err(e) => {
            let resp = ShredFilesResponse {
                ok: false,
                shredded_count: 0,
                failed_count: 0,
                error: Some(format!("Daftar path file tidak valid: {}", e)),
            };
            return to_jstring(&mut env, serde_json::to_string(&resp).unwrap_or_default());
        }
    };
    let paths: Vec<PathBuf> = path_strings.into_iter().map(PathBuf::from).collect();

    let result = panic::catch_unwind(AssertUnwindSafe(|| shred::shred_paths(&paths)));

    let resp = match result {
        Ok((shredded_count, failed_count)) => ShredFilesResponse {
            ok: failed_count == 0,
            shredded_count,
            failed_count,
            error: if failed_count > 0 {
                Some(format!("{} item gagal dihancurkan secara aman", failed_count))
            } else {
                None
            },
        },
        Err(_) => ShredFilesResponse {
            ok: false,
            shredded_count: 0,
            failed_count: 0,
            error: Some("Terjadi kesalahan internal saat menghancurkan file".to_string()),
        },
    };

    to_jstring(&mut env, serde_json::to_string(&resp).unwrap_or_default())
}

#[no_mangle]
pub extern "system" fn Java_com_rustyzip_app_core_NativeEngine_nativeOptimizeAndStripMedia(
    mut env: JNIEnv,
    _class: JClass,
    input_path: JString,
    output_path: JString,
    strip_exif: jboolean,
    optimize_png: jboolean,
) -> jstring {
    let in_str = match jstring_to_string(&mut env, &input_path) {
        Some(s) if !s.is_empty() => s,
        _ => {
            let resp = OptimizeMediaResponse {
                ok: false,
                original_size: 0,
                optimized_size: 0,
                modified: false,
                error: Some("Path file media input kosong".to_string()),
            };
            return to_jstring(&mut env, serde_json::to_string(&resp).unwrap_or_default());
        }
    };
    let out_str = match jstring_to_string(&mut env, &output_path) {
        Some(s) if !s.is_empty() => s,
        _ => {
            let resp = OptimizeMediaResponse {
                ok: false,
                original_size: 0,
                optimized_size: 0,
                modified: false,
                error: Some("Path file media output kosong".to_string()),
            };
            return to_jstring(&mut env, serde_json::to_string(&resp).unwrap_or_default());
        }
    };
    let do_strip = strip_exif != 0;
    let do_optimize_png = optimize_png != 0;

    let result = panic::catch_unwind(AssertUnwindSafe(|| {
        media_opt::optimize_and_strip_media(
            Path::new(&in_str),
            Path::new(&out_str),
            do_strip,
            do_optimize_png,
        )
    }));

    let resp = match result {
        Ok(Ok((original_size, optimized_size, modified))) => OptimizeMediaResponse {
            ok: true,
            original_size,
            optimized_size,
            modified,
            error: None,
        },
        Ok(Err(e)) => OptimizeMediaResponse {
            ok: false,
            original_size: 0,
            optimized_size: 0,
            modified: false,
            error: Some(e.to_string()),
        },
        Err(_) => OptimizeMediaResponse {
            ok: false,
            original_size: 0,
            optimized_size: 0,
            modified: false,
            error: Some("Terjadi kesalahan internal saat mengoptimasi media".to_string()),
        },
    };

    to_jstring(&mut env, serde_json::to_string(&resp).unwrap_or_default())
}

#[derive(serde::Deserialize)]
#[serde(rename_all = "camelCase")]
struct LinkPairRequest {
    addr: String,
    pin: String,
    #[serde(default)]
    secret_hex: String,
    #[serde(default)]
    my_device_id: String,
    #[serde(default)]
    my_device_name: String,
}

#[derive(serde::Serialize)]
#[serde(rename_all = "camelCase")]
struct LinkPairResponse {
    ok: bool,
    #[serde(skip_serializing_if = "Option::is_none")]
    peer: Option<link::TrustedPeer>,
    #[serde(skip_serializing_if = "Option::is_none")]
    secret_hex: Option<String>,
    #[serde(skip_serializing_if = "Option::is_none")]
    error: Option<String>,
}

fn default_true() -> bool {
    true
}

#[derive(serde::Deserialize)]
#[serde(rename_all = "camelCase")]
struct LinkSendFilesRequest {
    addr: String,
    secret_hex: String,
    #[serde(default)]
    my_device_name: String,
    input_paths: Vec<String>,
    #[serde(default = "default_true")]
    auto_pack_rzx: bool,
    #[serde(default)]
    route: String,
    #[serde(default)]
    dest_dir: Option<String>,
}

#[derive(serde::Serialize)]
#[serde(rename_all = "camelCase")]
struct LinkSendFilesResponse {
    ok: bool,
    cancelled: bool,
    transfers: Vec<link::TransferRecord>,
    #[serde(skip_serializing_if = "Option::is_none")]
    error: Option<String>,
}

#[derive(serde::Serialize)]
#[serde(rename_all = "camelCase")]
struct LinkListArchivesResponse {
    ok: bool,
    archives: Vec<link::RemoteArchiveItem>,
    #[serde(skip_serializing_if = "Option::is_none")]
    error: Option<String>,
}

#[derive(serde::Serialize)]
#[serde(rename_all = "camelCase")]
struct LinkPeekArchiveResponse {
    ok: bool,
    entries: Vec<crate::models::ArchiveEntry>,
    #[serde(skip_serializing_if = "Option::is_none")]
    error: Option<String>,
}

#[derive(serde::Serialize)]
#[serde(rename_all = "camelCase")]
struct LinkPullEntryResponse {
    ok: bool,
    #[serde(skip_serializing_if = "Option::is_none")]
    saved_path: Option<String>,
    #[serde(skip_serializing_if = "Option::is_none")]
    error: Option<String>,
}

#[derive(serde::Serialize)]
#[serde(rename_all = "camelCase")]
struct LinkListDrivesResponse {
    ok: bool,
    drives: Vec<link::RemoteDriveItem>,
    #[serde(skip_serializing_if = "Option::is_none")]
    error: Option<String>,
}

#[derive(serde::Serialize)]
#[serde(rename_all = "camelCase")]
struct LinkListDirResponse {
    ok: bool,
    entries: Vec<link::RemoteFsEntry>,
    #[serde(skip_serializing_if = "Option::is_none")]
    error: Option<String>,
}

#[derive(serde::Deserialize)]
#[serde(rename_all = "camelCase")]
struct LinkDownloadRemoteFileRequest {
    addr: String,
    secret_hex: String,
    remote_path: String,
    dest_dir: String,
}

#[derive(serde::Serialize)]
#[serde(rename_all = "camelCase")]
struct LinkDownloadRemoteFileResponse {
    ok: bool,
    cancelled: bool,
    #[serde(skip_serializing_if = "Option::is_none")]
    saved_path: Option<String>,
    #[serde(skip_serializing_if = "Option::is_none")]
    error: Option<String>,
}

#[derive(serde::Deserialize)]
#[serde(rename_all = "camelCase")]
struct LinkRemoteFsOpRequest {
    addr: String,
    secret_hex: String,
    op: String,
    #[serde(default)]
    path: Option<String>,
    #[serde(default)]
    parent_dir: Option<String>,
    #[serde(default)]
    name: Option<String>,
    #[serde(default)]
    new_name: Option<String>,
    #[serde(default)]
    paths: Option<Vec<String>>,
    #[serde(default)]
    output_path: Option<String>,
    #[serde(default)]
    format: Option<String>,
    #[serde(default)]
    mode: Option<u8>,
    #[serde(default)]
    expires_in_secs: Option<u64>,
    #[serde(default)]
    password: Option<String>,
}

#[derive(serde::Serialize)]
#[serde(rename_all = "camelCase")]
struct LinkRemoteFsOpResponse {
    ok: bool,
    #[serde(skip_serializing_if = "Option::is_none")]
    result_path: Option<String>,
    #[serde(skip_serializing_if = "Option::is_none")]
    message: Option<String>,
    #[serde(skip_serializing_if = "Option::is_none")]
    error: Option<String>,
}

#[derive(serde::Deserialize)]
#[serde(rename_all = "camelCase")]
struct LinkStartServerRequest {
    #[serde(flatten)]
    config: link::LinkConfig,
    #[serde(default)]
    port: Option<u16>,
}

#[derive(serde::Serialize)]
#[serde(rename_all = "camelCase")]
struct LinkServerStatusResponse {
    ok: bool,
    running: bool,
    port: u16,
    #[serde(skip_serializing_if = "Option::is_none")]
    pairing_info: Option<link::PairingInfo>,
    trusted_peers: Vec<link::TrustedPeer>,
    transfers: Vec<link::TransferRecord>,
    #[serde(skip_serializing_if = "Option::is_none")]
    error: Option<String>,
}

#[derive(serde::Serialize)]
#[serde(rename_all = "camelCase")]
struct LinkSimpleResponse {
    ok: bool,
    #[serde(skip_serializing_if = "Option::is_none")]
    error: Option<String>,
}

#[derive(serde::Serialize)]
#[serde(rename_all = "camelCase")]
struct LinkDisplayModeResponse {
    ok: bool,
    #[serde(skip_serializing_if = "Option::is_none")]
    status: Option<display::DisplayModeStatus>,
    #[serde(skip_serializing_if = "Option::is_none")]
    error: Option<String>,
}

#[derive(serde::Deserialize)]
#[serde(rename_all = "camelCase")]
struct LinkSetPhoneDisplayModeRequest {
    addr: String,
    secret_hex: String,
    enabled: bool,
    #[serde(default)]
    width: u32,
    #[serde(default)]
    height: u32,
    #[serde(default)]
    device: Option<touch_profile::TouchDevice>,
}

#[derive(serde::Deserialize)]
#[serde(rename_all = "camelCase")]
struct LinkOpenFileOnPcRequest {
    addr: String,
    secret_hex: String,
    path: String,
}

#[derive(serde::Deserialize)]
#[serde(rename_all = "camelCase")]
struct LinkPowerActionRequest {
    addr: String,
    secret_hex: String,
    action: String,
}

#[derive(serde::Serialize)]
#[serde(rename_all = "camelCase")]
struct LinkPowerActionResponse {
    ok: bool,
    #[serde(skip_serializing_if = "Option::is_none")]
    action: Option<String>,
    #[serde(skip_serializing_if = "Option::is_none")]
    message: Option<String>,
    #[serde(skip_serializing_if = "Option::is_none")]
    error: Option<String>,
}

#[derive(serde::Serialize)]
#[serde(rename_all = "camelCase")]
struct LinkOpenFileOnPcResponse {
    ok: bool,
    #[serde(skip_serializing_if = "Option::is_none")]
    path: Option<String>,
    #[serde(skip_serializing_if = "Option::is_none")]
    message: Option<String>,
    #[serde(skip_serializing_if = "Option::is_none")]
    error: Option<String>,
}

impl From<link::LinkStatusSnapshot> for LinkServerStatusResponse {
    fn from(s: link::LinkStatusSnapshot) -> Self {
        Self {
            ok: true,
            running: s.running,
            port: s.port,
            pairing_info: Some(s.pairing_info),
            trusted_peers: s.trusted_peers,
            transfers: s.transfers,
            error: None,
        }
    }
}

#[no_mangle]
pub extern "system" fn Java_com_rustyzip_app_core_NativeEngine_nativeLinkDiscover(
    mut env: JNIEnv,
    _class: JClass,
    timeout_ms: jlong,
) -> jstring {
    let ms = if timeout_ms <= 0 { 800 } else { timeout_ms as u64 };
    let result = panic::catch_unwind(AssertUnwindSafe(|| link::discover_lan_devices(ms)));
    let json = match result {
        Ok(devices) => serde_json::to_string(&devices).unwrap_or_else(|_| "[]".to_string()),
        Err(_) => "[]".to_string(),
    };
    to_jstring(&mut env, json)
}

#[no_mangle]
pub extern "system" fn Java_com_rustyzip_app_core_NativeEngine_nativeLinkPair(
    mut env: JNIEnv,
    _class: JClass,
    request_json: JString,
) -> jstring {
    let raw = jstring_to_string(&mut env, &request_json).unwrap_or_default();
    let req: LinkPairRequest = match serde_json::from_str(&raw) {
        Ok(r) => r,
        Err(e) => {
            let resp = LinkPairResponse {
                ok: false,
                peer: None,
                secret_hex: None,
                error: Some(format!("Request pair JSON tidak valid: {}", e)),
            };
            return to_jstring(&mut env, serde_json::to_string(&resp).unwrap_or_default());
        }
    };

    let result = panic::catch_unwind(AssertUnwindSafe(|| {
        link::pair_with_peer_with_secret(
            &req.addr,
            &req.pin,
            &req.secret_hex,
            &req.my_device_id,
            &req.my_device_name,
        )
    }));

    let resp = match result {
        Ok(Ok((peer, secret_hex))) => LinkPairResponse {
            ok: true,
            peer: Some(peer),
            secret_hex: Some(secret_hex),
            error: None,
        },
        Ok(Err(e)) => LinkPairResponse {
            ok: false,
            peer: None,
            secret_hex: None,
            error: Some(e.to_string()),
        },
        Err(_) => LinkPairResponse {
            ok: false,
            peer: None,
            secret_hex: None,
            error: Some("Terjadi kesalahan internal saat pairing Link".to_string()),
        },
    };
    to_jstring(&mut env, serde_json::to_string(&resp).unwrap_or_default())
}

#[no_mangle]
pub extern "system" fn Java_com_rustyzip_app_core_NativeEngine_nativeLinkPing(
    mut env: JNIEnv,
    _class: JClass,
    addr: JString,
    secret_hex: JString,
) -> jstring {
    let addr_str = jstring_to_string(&mut env, &addr).unwrap_or_default();
    let secret_str = jstring_to_string(&mut env, &secret_hex).unwrap_or_default();

    let result = panic::catch_unwind(AssertUnwindSafe(|| {
        link::ping_peer(&addr_str, &secret_str)
    }));

    let json = match result {
        Ok(Ok(val)) => serde_json::to_string(&val).unwrap_or_default(),
        Ok(Err(e)) => serde_json::to_string(&LinkSimpleResponse {
            ok: false,
            error: Some(e.to_string()),
        })
        .unwrap_or_default(),
        Err(_) => serde_json::to_string(&LinkSimpleResponse {
            ok: false,
            error: Some("Terjadi kesalahan internal saat ping Link".to_string()),
        })
        .unwrap_or_default(),
    };
    to_jstring(&mut env, json)
}

#[no_mangle]
pub extern "system" fn Java_com_rustyzip_app_core_NativeEngine_nativeLinkSendRemoteInput(
    mut env: JNIEnv,
    _class: JClass,
    addr: JString,
    secret_hex: JString,
    kind: JString,
    dx: jint,
    dy: jint,
    button: JString,
    text: JString,
    key: JString,
) -> jboolean {
    let addr_str = jstring_to_string(&mut env, &addr).unwrap_or_default();
    let secret_str = jstring_to_string(&mut env, &secret_hex).unwrap_or_default();
    let kind_str = jstring_to_string(&mut env, &kind).unwrap_or_default();
    let btn_str = jstring_to_string(&mut env, &button).unwrap_or_default();
    let text_str = jstring_to_string(&mut env, &text).unwrap_or_default();
    let key_str = jstring_to_string(&mut env, &key).unwrap_or_default();

    let ok = panic::catch_unwind(AssertUnwindSafe(|| {
        link::send_remote_input(
            &addr_str,
            &secret_str,
            &kind_str,
            dx,
            dy,
            if btn_str.is_empty() { None } else { Some(btn_str.as_str()) },
            if text_str.is_empty() { None } else { Some(text_str.as_str()) },
            if key_str.is_empty() { None } else { Some(key_str.as_str()) },
        )
        .is_ok()
    }))
    .unwrap_or(false);
    if ok { 1 } else { 0 }
}

#[no_mangle]
pub extern "system" fn Java_com_rustyzip_app_core_NativeEngine_nativeLinkCloseRemoteInput(
    _env: JNIEnv,
    _class: JClass,
) {
    let _ = panic::catch_unwind(link::close_remote_input_session);
}

#[no_mangle]
pub extern "system" fn Java_com_rustyzip_app_core_NativeEngine_nativeLinkGetDisplayMode(
    mut env: JNIEnv,
    _class: JClass,
    addr: JString,
    secret_hex: JString,
) -> jstring {
    let addr_str = jstring_to_string(&mut env, &addr).unwrap_or_default();
    let secret_str = jstring_to_string(&mut env, &secret_hex).unwrap_or_default();

    let result = panic::catch_unwind(AssertUnwindSafe(|| {
        link::get_remote_display_mode(&addr_str, &secret_str)
    }));

    let resp = match result {
        Ok(Ok(status)) => LinkDisplayModeResponse {
            ok: true,
            status: Some(status),
            error: None,
        },
        Ok(Err(e)) => LinkDisplayModeResponse {
            ok: false,
            status: None,
            error: Some(e.to_string()),
        },
        Err(_) => LinkDisplayModeResponse {
            ok: false,
            status: None,
            error: Some("Terjadi kesalahan internal saat membaca mode layar PC".to_string()),
        },
    };
    to_jstring(&mut env, serde_json::to_string(&resp).unwrap_or_default())
}

#[no_mangle]
pub extern "system" fn Java_com_rustyzip_app_core_NativeEngine_nativeLinkSetPhoneDisplayMode(
    mut env: JNIEnv,
    _class: JClass,
    request_json: JString,
) -> jstring {
    let raw = jstring_to_string(&mut env, &request_json).unwrap_or_default();
    let req: LinkSetPhoneDisplayModeRequest = match serde_json::from_str(&raw) {
        Ok(r) => r,
        Err(e) => {
            let resp = LinkDisplayModeResponse {
                ok: false,
                status: None,
                error: Some(format!("Request setPhoneDisplayMode JSON tidak valid: {}", e)),
            };
            return to_jstring(&mut env, serde_json::to_string(&resp).unwrap_or_default());
        }
    };

    let result = panic::catch_unwind(AssertUnwindSafe(|| {
        link::set_remote_phone_display_mode(
            &req.addr,
            &req.secret_hex,
            req.enabled,
            req.width,
            req.height,
            req.device,
        )
    }));

    let resp = match result {
        Ok(Ok(status)) => LinkDisplayModeResponse {
            ok: true,
            status: Some(status),
            error: None,
        },
        Ok(Err(e)) => LinkDisplayModeResponse {
            ok: false,
            status: None,
            error: Some(e.to_string()),
        },
        Err(_) => LinkDisplayModeResponse {
            ok: false,
            status: None,
            error: Some("Terjadi kesalahan internal saat mengubah mode layar PC".to_string()),
        },
    };
    to_jstring(&mut env, serde_json::to_string(&resp).unwrap_or_default())
}

#[no_mangle]
pub extern "system" fn Java_com_rustyzip_app_core_NativeEngine_nativeLinkOpenFileOnPc(
    mut env: JNIEnv,
    _class: JClass,
    request_json: JString,
) -> jstring {
    let raw = jstring_to_string(&mut env, &request_json).unwrap_or_default();
    let req: LinkOpenFileOnPcRequest = match serde_json::from_str(&raw) {
        Ok(r) => r,
        Err(e) => {
            let resp = LinkOpenFileOnPcResponse {
                ok: false,
                path: None,
                message: None,
                error: Some(format!("Request openFileOnPc JSON tidak valid: {}", e)),
            };
            return to_jstring(&mut env, serde_json::to_string(&resp).unwrap_or_default());
        }
    };

    let result = panic::catch_unwind(AssertUnwindSafe(|| {
        link::open_remote_file_on_pc_detailed(&req.addr, &req.secret_hex, &req.path)
    }));

    let resp = match result {
        Ok(Ok((path, message))) => LinkOpenFileOnPcResponse {
            ok: true,
            path: Some(path),
            message: Some(message),
            error: None,
        },
        Ok(Err(e)) => LinkOpenFileOnPcResponse {
            ok: false,
            path: None,
            message: None,
            error: Some(e.to_string()),
        },
        Err(_) => LinkOpenFileOnPcResponse {
            ok: false,
            path: None,
            message: None,
            error: Some("Terjadi kesalahan internal saat membuka file di PC".to_string()),
        },
    };
    to_jstring(&mut env, serde_json::to_string(&resp).unwrap_or_default())
}

#[no_mangle]
pub extern "system" fn Java_com_rustyzip_app_core_NativeEngine_nativeLinkPowerAction(
    mut env: JNIEnv,
    _class: JClass,
    request_json: JString,
) -> jstring {
    let raw = jstring_to_string(&mut env, &request_json).unwrap_or_default();
    let req: LinkPowerActionRequest = match serde_json::from_str(&raw) {
        Ok(r) => r,
        Err(e) => {
            let resp = LinkPowerActionResponse {
                ok: false,
                action: None,
                message: None,
                error: Some(format!("Request powerAction JSON tidak valid: {}", e)),
            };
            return to_jstring(&mut env, serde_json::to_string(&resp).unwrap_or_default());
        }
    };

    let result = panic::catch_unwind(AssertUnwindSafe(|| {
        link::trigger_remote_power_action(&req.addr, &req.secret_hex, &req.action)
    }));

    let resp = match result {
        Ok(Ok(message)) => LinkPowerActionResponse {
            ok: true,
            action: Some(req.action),
            message: Some(message),
            error: None,
        },
        Ok(Err(e)) => LinkPowerActionResponse {
            ok: false,
            action: None,
            message: None,
            error: Some(e.to_string()),
        },
        Err(_) => LinkPowerActionResponse {
            ok: false,
            action: None,
            message: None,
            error: Some("Terjadi kesalahan internal saat aksi power PC".to_string()),
        },
    };
    to_jstring(&mut env, serde_json::to_string(&resp).unwrap_or_default())
}

#[no_mangle]
pub extern "system" fn Java_com_rustyzip_app_core_NativeEngine_nativeLinkSendFiles(
    mut env: JNIEnv,
    _class: JClass,
    request_json: JString,
    listener: JObject,
) -> jstring {
    let raw = jstring_to_string(&mut env, &request_json).unwrap_or_default();
    let req: LinkSendFilesRequest = match serde_json::from_str(&raw) {
        Ok(r) => r,
        Err(e) => {
            let resp = LinkSendFilesResponse {
                ok: false,
                cancelled: false,
                transfers: Vec::new(),
                error: Some(format!("Request sendFiles JSON tidak valid: {}", e)),
            };
            return to_jstring(&mut env, serde_json::to_string(&resp).unwrap_or_default());
        }
    };

    let has_listener = !listener.is_null();
    let cancel_flag = std::sync::atomic::AtomicBool::new(false);
    let result = panic::catch_unwind(AssertUnwindSafe(|| {
        if has_listener {
            let env_cell = std::cell::RefCell::new(&mut env);
            let last_emit = std::cell::Cell::new(Instant::now() - Duration::from_secs(1));
            let cb = |cur: u64, tot: u64, name: &str| {
                let mut env_ref = env_cell.borrow_mut();
                let mut last = last_emit.get();
                let keep_going =
                    emit_progress_and_check_cancel(&mut env_ref, &listener, &mut last, cur, tot, name);
                last_emit.set(last);
                if !keep_going {
                    cancel_flag.store(true, std::sync::atomic::Ordering::Relaxed);
                }
            };
            link::send_files_to_peer_dir(
                &req.addr,
                &req.secret_hex,
                &req.my_device_name,
                &req.input_paths,
                req.auto_pack_rzx,
                &req.route,
                req.dest_dir.as_deref(),
                Some(&cb),
                Some(&cancel_flag),
            )
        } else {
            link::send_files_to_peer_dir(
                &req.addr,
                &req.secret_hex,
                &req.my_device_name,
                &req.input_paths,
                req.auto_pack_rzx,
                &req.route,
                req.dest_dir.as_deref(),
                None,
                Some(&cancel_flag),
            )
        }
    }));

    let resp = match result {
        Ok(Ok(transfers)) => LinkSendFilesResponse {
            ok: true,
            cancelled: false,
            transfers,
            error: None,
        },
        Ok(Err(e)) => {
            let msg = e.to_string();
            let is_cancelled = msg.contains(CANCELLED_ERR_MARKER);
            LinkSendFilesResponse {
                ok: false,
                cancelled: is_cancelled,
                transfers: Vec::new(),
                error: Some(if is_cancelled {
                    "Dibatalkan oleh pengguna".to_string()
                } else {
                    msg
                }),
            }
        }
        Err(_) => LinkSendFilesResponse {
            ok: false,
            cancelled: false,
            transfers: Vec::new(),
            error: Some("Terjadi kesalahan internal saat mengirim file Link".to_string()),
        },
    };
    to_jstring(&mut env, serde_json::to_string(&resp).unwrap_or_default())
}

#[no_mangle]
pub extern "system" fn Java_com_rustyzip_app_core_NativeEngine_nativeLinkListRemoteArchives(
    mut env: JNIEnv,
    _class: JClass,
    addr: JString,
    secret_hex: JString,
) -> jstring {
    let addr_str = jstring_to_string(&mut env, &addr).unwrap_or_default();
    let secret_str = jstring_to_string(&mut env, &secret_hex).unwrap_or_default();

    let result = panic::catch_unwind(AssertUnwindSafe(|| {
        link::list_remote_archives(&addr_str, &secret_str)
    }));

    let resp = match result {
        Ok(Ok(archives)) => LinkListArchivesResponse {
            ok: true,
            archives,
            error: None,
        },
        Ok(Err(e)) => LinkListArchivesResponse {
            ok: false,
            archives: Vec::new(),
            error: Some(e.to_string()),
        },
        Err(_) => LinkListArchivesResponse {
            ok: false,
            archives: Vec::new(),
            error: Some("Terjadi kesalahan internal saat membaca daftar arsip remote".to_string()),
        },
    };
    to_jstring(&mut env, serde_json::to_string(&resp).unwrap_or_default())
}

#[no_mangle]
pub extern "system" fn Java_com_rustyzip_app_core_NativeEngine_nativeLinkPeekRemoteArchive(
    mut env: JNIEnv,
    _class: JClass,
    addr: JString,
    secret_hex: JString,
    archive_path: JString,
    password: JString,
) -> jstring {
    let addr_str = jstring_to_string(&mut env, &addr).unwrap_or_default();
    let secret_str = jstring_to_string(&mut env, &secret_hex).unwrap_or_default();
    let archive_str = jstring_to_string(&mut env, &archive_path).unwrap_or_default();
    let pw = jstring_to_string(&mut env, &password);

    let result = panic::catch_unwind(AssertUnwindSafe(|| {
        link::peek_remote_archive(&addr_str, &secret_str, &archive_str, pw.as_deref())
    }));

    let resp = match result {
        Ok(Ok(entries)) => LinkPeekArchiveResponse {
            ok: true,
            entries,
            error: None,
        },
        Ok(Err(e)) => LinkPeekArchiveResponse {
            ok: false,
            entries: Vec::new(),
            error: Some(e.to_string()),
        },
        Err(_) => LinkPeekArchiveResponse {
            ok: false,
            entries: Vec::new(),
            error: Some("Terjadi kesalahan internal saat mengintip arsip remote".to_string()),
        },
    };
    to_jstring(&mut env, serde_json::to_string(&resp).unwrap_or_default())
}

#[no_mangle]
pub extern "system" fn Java_com_rustyzip_app_core_NativeEngine_nativeLinkPullRemoteEntry(
    mut env: JNIEnv,
    _class: JClass,
    addr: JString,
    secret_hex: JString,
    archive_path: JString,
    entry_path: JString,
    dest_dir: JString,
    password: JString,
) -> jstring {
    let addr_str = jstring_to_string(&mut env, &addr).unwrap_or_default();
    let secret_str = jstring_to_string(&mut env, &secret_hex).unwrap_or_default();
    let archive_str = jstring_to_string(&mut env, &archive_path).unwrap_or_default();
    let entry_str = jstring_to_string(&mut env, &entry_path).unwrap_or_default();
    let dest_str = jstring_to_string(&mut env, &dest_dir).unwrap_or_default();
    let pw = jstring_to_string(&mut env, &password);

    let result = panic::catch_unwind(AssertUnwindSafe(|| {
        link::pull_remote_entry(
            &addr_str,
            &secret_str,
            &archive_str,
            &entry_str,
            &dest_str,
            pw.as_deref(),
        )
    }));

    let resp = match result {
        Ok(Ok(saved_path)) => LinkPullEntryResponse {
            ok: true,
            saved_path: Some(saved_path),
            error: None,
        },
        Ok(Err(e)) => LinkPullEntryResponse {
            ok: false,
            saved_path: None,
            error: Some(e.to_string()),
        },
        Err(_) => LinkPullEntryResponse {
            ok: false,
            saved_path: None,
            error: Some("Terjadi kesalahan internal saat mengunduh entri remote".to_string()),
        },
    };
    to_jstring(&mut env, serde_json::to_string(&resp).unwrap_or_default())
}

#[no_mangle]
pub extern "system" fn Java_com_rustyzip_app_core_NativeEngine_nativeLinkListRemoteDrives(
    mut env: JNIEnv,
    _class: JClass,
    addr: JString,
    secret_hex: JString,
) -> jstring {
    let addr_str = jstring_to_string(&mut env, &addr).unwrap_or_default();
    let secret_str = jstring_to_string(&mut env, &secret_hex).unwrap_or_default();

    let result = panic::catch_unwind(AssertUnwindSafe(|| {
        link::list_remote_drives(&addr_str, &secret_str)
    }));

    let resp = match result {
        Ok(Ok(drives)) => LinkListDrivesResponse {
            ok: true,
            drives,
            error: None,
        },
        Ok(Err(e)) => LinkListDrivesResponse {
            ok: false,
            drives: Vec::new(),
            error: Some(e.to_string()),
        },
        Err(_) => LinkListDrivesResponse {
            ok: false,
            drives: Vec::new(),
            error: Some("Terjadi kesalahan internal saat membaca daftar drive remote".to_string()),
        },
    };
    to_jstring(&mut env, serde_json::to_string(&resp).unwrap_or_default())
}

#[no_mangle]
pub extern "system" fn Java_com_rustyzip_app_core_NativeEngine_nativeLinkListRemoteDir(
    mut env: JNIEnv,
    _class: JClass,
    addr: JString,
    secret_hex: JString,
    path: JString,
) -> jstring {
    let addr_str = jstring_to_string(&mut env, &addr).unwrap_or_default();
    let secret_str = jstring_to_string(&mut env, &secret_hex).unwrap_or_default();
    let path_str = jstring_to_string(&mut env, &path).unwrap_or_default();

    let result = panic::catch_unwind(AssertUnwindSafe(|| {
        link::list_remote_dir(&addr_str, &secret_str, &path_str)
    }));

    let resp = match result {
        Ok(Ok(entries)) => LinkListDirResponse {
            ok: true,
            entries,
            error: None,
        },
        Ok(Err(e)) => LinkListDirResponse {
            ok: false,
            entries: Vec::new(),
            error: Some(e.to_string()),
        },
        Err(_) => LinkListDirResponse {
            ok: false,
            entries: Vec::new(),
            error: Some("Terjadi kesalahan internal saat membaca folder remote".to_string()),
        },
    };
    to_jstring(&mut env, serde_json::to_string(&resp).unwrap_or_default())
}

#[no_mangle]
pub extern "system" fn Java_com_rustyzip_app_core_NativeEngine_nativeLinkDownloadRemoteFile(
    mut env: JNIEnv,
    _class: JClass,
    request_json: JString,
    listener: JObject,
) -> jstring {
    let raw = jstring_to_string(&mut env, &request_json).unwrap_or_default();
    let req: LinkDownloadRemoteFileRequest = match serde_json::from_str(&raw) {
        Ok(r) => r,
        Err(e) => {
            let resp = LinkDownloadRemoteFileResponse {
                ok: false,
                cancelled: false,
                saved_path: None,
                error: Some(format!("Request downloadRemoteFile JSON tidak valid: {}", e)),
            };
            return to_jstring(&mut env, serde_json::to_string(&resp).unwrap_or_default());
        }
    };

    let has_listener = !listener.is_null();
    let cancel_flag = std::sync::atomic::AtomicBool::new(false);
    let result = panic::catch_unwind(AssertUnwindSafe(|| {
        if has_listener {
            let env_cell = std::cell::RefCell::new(&mut env);
            let last_emit = std::cell::Cell::new(Instant::now() - Duration::from_secs(1));
            let cb = |cur: u64, tot: u64, name: &str| {
                let mut env_ref = env_cell.borrow_mut();
                let mut last = last_emit.get();
                let keep_going = emit_progress_and_check_cancel(
                    &mut env_ref,
                    &listener,
                    &mut last,
                    cur,
                    tot,
                    name,
                );
                last_emit.set(last);
                if !keep_going {
                    cancel_flag.store(true, std::sync::atomic::Ordering::Relaxed);
                }
            };
            link::download_remote_file(
                &req.addr,
                &req.secret_hex,
                &req.remote_path,
                &req.dest_dir,
                Some(&cb),
                Some(&cancel_flag),
            )
        } else {
            link::download_remote_file(
                &req.addr,
                &req.secret_hex,
                &req.remote_path,
                &req.dest_dir,
                None,
                Some(&cancel_flag),
            )
        }
    }));

    let resp = match result {
        Ok(Ok(saved_path)) => LinkDownloadRemoteFileResponse {
            ok: true,
            cancelled: false,
            saved_path: Some(saved_path),
            error: None,
        },
        Ok(Err(e)) => {
            let msg = e.to_string();
            let is_cancelled = msg.contains(CANCELLED_ERR_MARKER);
            LinkDownloadRemoteFileResponse {
                ok: false,
                cancelled: is_cancelled,
                saved_path: None,
                error: Some(if is_cancelled {
                    "Dibatalkan oleh pengguna".to_string()
                } else {
                    msg
                }),
            }
        }
        Err(_) => LinkDownloadRemoteFileResponse {
            ok: false,
            cancelled: false,
            saved_path: None,
            error: Some("Terjadi kesalahan internal saat mengunduh file remote".to_string()),
        },
    };
    to_jstring(&mut env, serde_json::to_string(&resp).unwrap_or_default())
}

#[no_mangle]
pub extern "system" fn Java_com_rustyzip_app_core_NativeEngine_nativeLinkRemoteFsOp(
    mut env: JNIEnv,
    _class: JClass,
    request_json: JString,
) -> jstring {
    let raw = jstring_to_string(&mut env, &request_json).unwrap_or_default();
    let req: LinkRemoteFsOpRequest = match serde_json::from_str(&raw) {
        Ok(r) => r,
        Err(e) => {
            let resp = LinkRemoteFsOpResponse {
                ok: false,
                result_path: None,
                message: None,
                error: Some(format!("Request remoteFsOp JSON tidak valid: {}", e)),
            };
            return to_jstring(&mut env, serde_json::to_string(&resp).unwrap_or_default());
        }
    };

    let result = panic::catch_unwind(AssertUnwindSafe(|| match req.op.trim() {
        "mkdir" => {
            let parent_dir = req.parent_dir.as_deref().unwrap_or("").trim();
            let name = req.name.as_deref().unwrap_or("").trim();
            if parent_dir.is_empty() || name.is_empty() {
                Err(anyhow::anyhow!("parentDir dan name wajib diisi untuk mkdir"))
            } else {
                link::remote_mkdir_detailed(&req.addr, &req.secret_hex, parent_dir, name)
            }
        }
        "rename" => {
            let path = req.path.as_deref().unwrap_or("").trim();
            let new_name = req.new_name.as_deref().unwrap_or("").trim();
            if path.is_empty() || new_name.is_empty() {
                Err(anyhow::anyhow!("path dan newName wajib diisi untuk rename"))
            } else {
                link::remote_rename_detailed(&req.addr, &req.secret_hex, path, new_name)
            }
        }
        "delete" => {
            let path = req.path.as_deref().unwrap_or("").trim();
            if path.is_empty() {
                Err(anyhow::anyhow!("path wajib diisi untuk delete"))
            } else {
                link::remote_delete_detailed(&req.addr, &req.secret_hex, path)
            }
        }
        "compress" => {
            let paths = req.paths.as_deref().unwrap_or(&[]);
            let output_path = req.output_path.as_deref().unwrap_or("").trim();
            let format = req
                .format
                .as_deref()
                .map(str::trim)
                .filter(|s| !s.is_empty())
                .unwrap_or("rzx");
            let mode = req.mode.unwrap_or(1);
            if paths.is_empty() || output_path.is_empty() {
                Err(anyhow::anyhow!(
                    "paths dan outputPath wajib diisi untuk compress"
                ))
            } else {
                link::remote_compress_detailed(
                    &req.addr,
                    &req.secret_hex,
                    paths,
                    output_path,
                    format,
                    mode,
                )
            }
        }
        "share" => link::remote_create_share_link(
            &req.addr,
            &req.secret_hex,
            req.paths.as_deref().unwrap_or(&[]),
            req.expires_in_secs.unwrap_or(24 * 3600),
            req.password.as_deref(),
        )
        .map(|url| (url, None)),
        other => Err(anyhow::anyhow!("Operasi remote tidak dikenal: {}", other)),
    }));

    let resp = match result {
        Ok(Ok((result_path, message))) => LinkRemoteFsOpResponse {
            ok: true,
            result_path: Some(result_path),
            message,
            error: None,
        },
        Ok(Err(e)) => LinkRemoteFsOpResponse {
            ok: false,
            result_path: None,
            message: None,
            error: Some(e.to_string()),
        },
        Err(_) => LinkRemoteFsOpResponse {
            ok: false,
            result_path: None,
            message: None,
            error: Some("Terjadi kesalahan internal saat menjalankan operasi file remote".to_string()),
        },
    };
    to_jstring(&mut env, serde_json::to_string(&resp).unwrap_or_default())
}

#[no_mangle]
pub extern "system" fn Java_com_rustyzip_app_core_NativeEngine_nativeLinkStartServer(
    mut env: JNIEnv,
    _class: JClass,
    config_json: JString,
) -> jstring {
    let raw = jstring_to_string(&mut env, &config_json).unwrap_or_default();
    let (config, bind_port) = if raw.trim().is_empty() {
        (link::LinkConfig::default(), link::DEFAULT_LINK_PORT)
    } else {
        match serde_json::from_str::<LinkStartServerRequest>(&raw) {
            Ok(req) => (req.config, req.port.unwrap_or(link::DEFAULT_LINK_PORT)),
            Err(e) => {
                let resp = LinkServerStatusResponse {
                    ok: false,
                    running: false,
                    port: 0,
                    pairing_info: None,
                    trusted_peers: Vec::new(),
                    transfers: Vec::new(),
                    error: Some(format!("Config LinkServer JSON tidak valid: {}", e)),
                };
                return to_jstring(&mut env, serde_json::to_string(&resp).unwrap_or_default());
            }
        }
    };

    let result = panic::catch_unwind(AssertUnwindSafe(|| {
        link::start_global_server(config, bind_port)
    }));

    let resp = match result {
        Ok(Ok(snapshot)) => LinkServerStatusResponse::from(snapshot),
        Ok(Err(e)) => LinkServerStatusResponse {
            ok: false,
            running: false,
            port: 0,
            pairing_info: None,
            trusted_peers: Vec::new(),
            transfers: Vec::new(),
            error: Some(e.to_string()),
        },
        Err(_) => LinkServerStatusResponse {
            ok: false,
            running: false,
            port: 0,
            pairing_info: None,
            trusted_peers: Vec::new(),
            transfers: Vec::new(),
            error: Some("Terjadi kesalahan internal saat memulai LinkServer".to_string()),
        },
    };
    to_jstring(&mut env, serde_json::to_string(&resp).unwrap_or_default())
}

#[no_mangle]
pub extern "system" fn Java_com_rustyzip_app_core_NativeEngine_nativeLinkStopServer(
    mut env: JNIEnv,
    _class: JClass,
) -> jstring {
    let result = panic::catch_unwind(AssertUnwindSafe(link::stop_global_server));
    let resp = match result {
        Ok(()) => LinkSimpleResponse {
            ok: true,
            error: None,
        },
        Err(_) => LinkSimpleResponse {
            ok: false,
            error: Some("Terjadi kesalahan internal saat menghentikan LinkServer".to_string()),
        },
    };
    to_jstring(&mut env, serde_json::to_string(&resp).unwrap_or_default())
}

#[no_mangle]
pub extern "system" fn Java_com_rustyzip_app_core_NativeEngine_nativeLinkResetP2pClient(
    mut env: JNIEnv,
    _class: JClass,
) -> jstring {
    let _ = panic::catch_unwind(AssertUnwindSafe(p2p::reset_p2p_client));
    to_jstring(&mut env, "{\"ok\":true}".to_string())
}

#[no_mangle]
pub extern "system" fn Java_com_rustyzip_app_core_NativeEngine_nativeLinkServerStatus(
    mut env: JNIEnv,
    _class: JClass,
) -> jstring {
    let result = panic::catch_unwind(AssertUnwindSafe(link::global_server_status));
    let resp = match result {
        Ok(snapshot) => LinkServerStatusResponse::from(snapshot),
        Err(_) => LinkServerStatusResponse {
            ok: false,
            running: false,
            port: 0,
            pairing_info: None,
            trusted_peers: Vec::new(),
            transfers: Vec::new(),
            error: Some("Terjadi kesalahan internal saat membaca status LinkServer".to_string()),
        },
    };
    to_jstring(&mut env, serde_json::to_string(&resp).unwrap_or_default())
}

#[derive(serde::Deserialize)]
#[serde(rename_all = "camelCase")]
struct ExtractSelectedRequest {
    archive_path: String,
    entry_paths: Vec<String>,
    dest_dir: String,
    #[serde(default)]
    password: Option<String>,
    #[serde(default = "default_true")]
    overwrite: bool,
}

fn default_rzx_format() -> String {
    "rzx".to_string()
}

fn default_fast_smart_mode() -> i32 {
    1
}

#[derive(serde::Deserialize)]
#[serde(rename_all = "camelCase")]
struct ConvertArchiveRequest {
    src_path: String,
    dest_path: String,
    #[serde(default = "default_rzx_format")]
    target_format: String,
    #[serde(default = "default_fast_smart_mode")]
    mode: i32,
    #[serde(default)]
    src_password: Option<String>,
    #[serde(default)]
    dst_password: Option<String>,
    #[serde(default)]
    recovery_percent: u8,
    #[serde(default)]
    delete_source_after_verify: bool,
}

fn failed_compress_pro_response(cancelled: bool, error: String) -> CompressProResponse {
    CompressProResponse {
        ok: false,
        cancelled,
        output_path: None,
        file_count: None,
        output_size: None,
        split_count: None,
        recovery_path: None,
        recovery_embedded: None,
        dedup_saved_bytes: None,
        verified: false,
        error: Some(error),
    }
}

#[no_mangle]
pub extern "system" fn Java_com_rustyzip_app_core_NativeEngine_nativeExtractSelected(
    mut env: JNIEnv,
    _class: JClass,
    request_json: JString,
) -> jstring {
    let raw = jstring_to_string(&mut env, &request_json).unwrap_or_default();
    let req: ExtractSelectedRequest = match serde_json::from_str(&raw) {
        Ok(r) => r,
        Err(e) => {
            let resp = ExtractSelectedResponse {
                ok: false,
                extracted_paths: Vec::new(),
                count: 0,
                error: Some(format!("Request extractSelected JSON tidak valid: {}", e)),
            };
            return to_jstring(&mut env, serde_json::to_string(&resp).unwrap_or_default());
        }
    };

    if req.archive_path.trim().is_empty() || req.dest_dir.trim().is_empty() {
        let resp = ExtractSelectedResponse {
            ok: false,
            extracted_paths: Vec::new(),
            count: 0,
            error: Some("Path arsip dan folder tujuan wajib diisi".to_string()),
        };
        return to_jstring(&mut env, serde_json::to_string(&resp).unwrap_or_default());
    }

    let result = panic::catch_unwind(AssertUnwindSafe(|| {
        archive::extract_selected_entries(
            Path::new(&req.archive_path),
            &req.entry_paths,
            Path::new(&req.dest_dir),
            req.password.as_deref(),
            req.overwrite,
        )
    }));

    let resp = match result {
        Ok(Ok(paths)) => {
            let count = paths.len();
            ExtractSelectedResponse {
                ok: true,
                extracted_paths: paths,
                count,
                error: None,
            }
        }
        Ok(Err(e)) => ExtractSelectedResponse {
            ok: false,
            extracted_paths: Vec::new(),
            count: 0,
            error: Some(e),
        },
        Err(_) => ExtractSelectedResponse {
            ok: false,
            extracted_paths: Vec::new(),
            count: 0,
            error: Some("Terjadi kesalahan internal saat mengekstrak entri terpilih".to_string()),
        },
    };

    to_jstring(&mut env, serde_json::to_string(&resp).unwrap_or_default())
}

#[no_mangle]
pub extern "system" fn Java_com_rustyzip_app_core_NativeEngine_nativeConvertArchive(
    mut env: JNIEnv,
    _class: JClass,
    request_json: JString,
    listener: JObject,
) -> jstring {
    let raw = jstring_to_string(&mut env, &request_json).unwrap_or_default();
    let req: ConvertArchiveRequest = match serde_json::from_str(&raw) {
        Ok(r) => r,
        Err(e) => {
            let resp = failed_compress_pro_response(
                false,
                format!("Request convertArchive JSON tidak valid: {}", e),
            );
            return to_jstring(&mut env, serde_json::to_string(&resp).unwrap_or_default());
        }
    };

    if req.src_path.trim().is_empty() || req.dest_path.trim().is_empty() {
        let resp = failed_compress_pro_response(
            false,
            "Path arsip sumber dan tujuan wajib diisi".to_string(),
        );
        return to_jstring(&mut env, serde_json::to_string(&resp).unwrap_or_default());
    }

    let comp_mode = CompressionMode::from(req.mode);
    let has_listener = !listener.is_null();
    let cancel_flag = std::sync::atomic::AtomicBool::new(false);

    let result = panic::catch_unwind(AssertUnwindSafe(|| {
        if has_listener {
            let env_cell = std::cell::RefCell::new(&mut env);
            let last_emit = std::cell::Cell::new(Instant::now() - Duration::from_secs(1));
            let cb = |cur: u64, tot: u64, name: &str| {
                let mut env_ref = env_cell.borrow_mut();
                let mut last = last_emit.get();
                let keep_going =
                    emit_progress_and_check_cancel(&mut env_ref, &listener, &mut last, cur, tot, name);
                last_emit.set(last);
                if !keep_going {
                    cancel_flag.store(true, std::sync::atomic::Ordering::Relaxed);
                }
            };
            archive::convert_archive(
                Path::new(&req.src_path),
                Path::new(&req.dest_path),
                &req.target_format,
                comp_mode,
                req.src_password.as_deref(),
                req.dst_password.as_deref(),
                req.recovery_percent,
                req.delete_source_after_verify,
                Some(&cb),
                Some(&cancel_flag),
            )
        } else {
            archive::convert_archive(
                Path::new(&req.src_path),
                Path::new(&req.dest_path),
                &req.target_format,
                comp_mode,
                req.src_password.as_deref(),
                req.dst_password.as_deref(),
                req.recovery_percent,
                req.delete_source_after_verify,
                None,
                Some(&cancel_flag),
            )
        }
    }));

    let resp = match result {
        Ok(Ok(r)) => r,
        Ok(Err(e)) => {
            let is_cancelled = e.contains(CANCELLED_ERR_MARKER);
            failed_compress_pro_response(
                is_cancelled,
                if is_cancelled {
                    "Dibatalkan oleh pengguna".to_string()
                } else {
                    e
                },
            )
        }
        Err(_) => failed_compress_pro_response(
            false,
            "Terjadi kesalahan internal saat mengonversi arsip".to_string(),
        ),
    };

    to_jstring(&mut env, serde_json::to_string(&resp).unwrap_or_default())
}

#[no_mangle]
pub extern "system" fn Java_com_rustyzip_app_core_NativeEngine_nativeParseDocument(
    mut env: JNIEnv,
    _class: JClass,
    path: JString,
) -> jstring {
    let path_str = match jstring_to_string(&mut env, &path) {
        Some(s) if !s.trim().is_empty() => s,
        _ => {
            let resp = doc_reader::DocumentContent::error("Path dokumen kosong");
            return to_jstring(&mut env, serde_json::to_string(&resp).unwrap_or_default());
        }
    };

    let result = panic::catch_unwind(AssertUnwindSafe(|| {
        doc_reader::parse_document_file(Path::new(&path_str))
    }));

    let resp = match result {
        Ok(Ok(doc)) => doc,
        Ok(Err(e)) => doc_reader::DocumentContent::error(e),
        Err(_) => doc_reader::DocumentContent::error(
            "Terjadi kesalahan internal saat membaca dokumen",
        ),
    };

    to_jstring(&mut env, serde_json::to_string(&resp).unwrap_or_default())
}

#[no_mangle]
pub extern "system" fn Java_com_rustyzip_app_core_NativeEngine_nativeParseArchiveDocument(
    mut env: JNIEnv,
    _class: JClass,
    archive_path: JString,
    entry_path: JString,
    password: JString,
) -> jstring {
    let archive_str = match jstring_to_string(&mut env, &archive_path) {
        Some(s) if !s.trim().is_empty() => s,
        _ => {
            let resp = doc_reader::DocumentContent::error("Path arsip kosong");
            return to_jstring(&mut env, serde_json::to_string(&resp).unwrap_or_default());
        }
    };
    let entry_str = match jstring_to_string(&mut env, &entry_path) {
        Some(s) if !s.trim().is_empty() => s,
        _ => {
            let resp = doc_reader::DocumentContent::error("Path entri dokumen kosong");
            return to_jstring(&mut env, serde_json::to_string(&resp).unwrap_or_default());
        }
    };
    let pw = jstring_to_string(&mut env, &password);

    let result = panic::catch_unwind(AssertUnwindSafe(|| {
        doc_reader::parse_document_in_archive(
            Path::new(&archive_str),
            &entry_str,
            pw.as_deref(),
        )
    }));

    let resp = match result {
        Ok(Ok(doc)) => doc,
        Ok(Err(e)) => doc_reader::DocumentContent::error(e),
        Err(_) => doc_reader::DocumentContent::error(
            "Terjadi kesalahan internal saat membaca dokumen dari arsip",
        ),
    };

    to_jstring(&mut env, serde_json::to_string(&resp).unwrap_or_default())
}
