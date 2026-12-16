mod archive;
mod format;
mod models;

use std::panic::{self, AssertUnwindSafe};
use std::path::{Path, PathBuf};

use jni::objects::{JClass, JObject, JString, JValue};
use jni::sys::{jint, jstring};
use jni::JNIEnv;

use crate::archive::CANCELLED_ERR_MARKER;
use crate::models::{
    CompressResponse, CompressionMode, ExtractResponse, ListResponse, TestResponse,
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

/// Emits progress to Java/Kotlin `ProgressCallback` and checks `isCancelled(): Boolean`.
/// Returns `true` to continue, `false` if the user cancelled.
fn emit_progress_and_check_cancel(
    env: &mut JNIEnv,
    callback: &JObject,
    current: u64,
    total: u64,
    name: &str,
) -> bool {
    if callback.is_null() {
        return true;
    }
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
    match env.call_method(callback, "isCancelled", "()Z", &[]) {
        Ok(val) => !val.z().unwrap_or(false),
        Err(_) => {
            let _ = env.exception_clear();
            true
        }
    }
}

#[no_mangle]
pub extern "system" fn Java_com_rpr_rustyphonerar_core_NativeEngine_nativeListArchive(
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
pub extern "system" fn Java_com_rpr_rustyphonerar_core_NativeEngine_nativeExtractAll(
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
        if has_cb {
            let mut cb = |cur: u64, tot: u64, name: &str| -> bool {
                emit_progress_and_check_cancel(&mut env, &callback, cur, tot, name)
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
pub extern "system" fn Java_com_rpr_rustyphonerar_core_NativeEngine_nativeExtractEntry(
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
pub extern "system" fn Java_com_rpr_rustyphonerar_core_NativeEngine_nativeCompress(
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
        if has_cb {
            let mut cb = |cur: u64, tot: u64, name: &str| -> bool {
                emit_progress_and_check_cancel(&mut env, &callback, cur, tot, name)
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
pub extern "system" fn Java_com_rpr_rustyphonerar_core_NativeEngine_nativeTestArchive(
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
