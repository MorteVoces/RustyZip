use std::collections::HashMap;
use std::fs::{self, File, OpenOptions};
use std::io::{BufReader, BufWriter, Read, Seek, SeekFrom, Write};
use std::path::{Path, PathBuf};
use std::sync::atomic::AtomicBool;
use std::sync::{Arc, Mutex};
use std::time::Instant;

use rpr_core::archive::{
    compress_files, compress_pro, convert_archive, extract_all, extract_all_pro,
    extract_selected_entries, extract_single_entry, hash_file_fast, list_archive, modify_archive,
    modify_zip, read_entry_text, repair_archive, test_archive, CANCELLED_ERR_MARKER,
};
use rpr_core::display::{
    clear_backup, load_backup, save_backup_atomic, select_best_mode, DisplayModeSpec,
};
use rpr_core::doc_reader::{is_supported_document, parse_document_file, parse_document_in_archive};
use rpr_core::format::ArchiveFormat;
use rpr_core::link::{
    download_remote_file, format_p2p_addr, get_local_lan_ips, get_remote_display_mode,
    is_p2p_addr, list_remote_archives, list_remote_dir, list_remote_drives,
    open_remote_file_on_pc, pair_with_peer, pair_with_peer_with_secret, peek_remote_archive,
    ping_peer, pull_remote_entry, remote_compress, remote_delete, remote_mkdir, remote_rename,
    reset_p2p_client, resolve_best_route, send_files_to_peer, send_files_to_peer_dir, LinkConfig,
    LinkEvent, LinkServer,
};
use rpr_core::media_opt::optimize_and_strip_media;
use rpr_core::models::CompressionMode;
use rpr_core::rzx::{
    create_rzx, extract_rzx_all, extract_rzx_single, list_rzx, modify_rzx, read_rzx_entry_text,
    test_rzx,
};
use rpr_core::search::search_in_archives;
use rpr_core::shred::shred_paths;
use sha2::{Digest, Sha256};

struct TempWorkspace(PathBuf);

impl TempWorkspace {
    fn new(name: &str) -> Self {
        let dir = std::env::temp_dir().join(format!(
            "rpr_test_{}_{}",
            name,
            std::process::id()
        ));
        let _ = fs::remove_dir_all(&dir);
        fs::create_dir_all(&dir).expect("create temp test workspace");
        Self(dir)
    }

    fn path(&self) -> &Path {
        &self.0
    }
}

impl Drop for TempWorkspace {
    fn drop(&mut self) {
        let _ = fs::remove_dir_all(&self.0);
    }
}

fn sha256_file(path: &Path) -> String {
    let mut hasher = Sha256::new();
    let mut reader = BufReader::with_capacity(256 * 1024, File::open(path).unwrap());
    let mut buf = vec![0u8; 256 * 1024];
    loop {
        let n = reader.read(&mut buf).unwrap();
        if n == 0 {
            break;
        }
        hasher.update(&buf[..n]);
    }
    format!("{:x}", hasher.finalize())
}

/// Deterministic fast pseudo-random bytes (incompressible, simulates JPG/MP4 media).
fn write_incompressible_file(path: &Path, size_bytes: usize, seed: u64) {
    if let Some(p) = path.parent() {
        fs::create_dir_all(p).unwrap();
    }
    let mut w = BufWriter::with_capacity(256 * 1024, File::create(path).unwrap());
    let mut state = seed.wrapping_add(0x9E3779B97F4A7C15);
    let mut chunk = vec![0u8; 256 * 1024];
    let mut remaining = size_bytes;
    while remaining > 0 {
        let n = remaining.min(chunk.len());
        for b in chunk[..n].chunks_exact_mut(8) {
            state ^= state << 13;
            state ^= state >> 7;
            state ^= state << 17;
            b.copy_from_slice(&state.to_le_bytes());
        }
        w.write_all(&chunk[..n]).unwrap();
        remaining -= n;
    }
    w.flush().unwrap();
}

/// Compressible text/JSON data (simulates documents, logs, source code).
fn write_compressible_file(path: &Path, size_bytes: usize) {
    if let Some(p) = path.parent() {
        fs::create_dir_all(p).unwrap();
    }
    let mut w = BufWriter::with_capacity(256 * 1024, File::create(path).unwrap());
    let pattern = b"{\"app\":\"RustyZip\",\"engine\":\"Rust\",\"lossless\":true,\"status\":\"verified\"}\n";
    let mut remaining = size_bytes;
    while remaining > 0 {
        let n = remaining.min(pattern.len());
        w.write_all(&pattern[..n]).unwrap();
        remaining -= n;
    }
    w.flush().unwrap();
}

#[test]
fn scenario_1_small_files_under_5mb_all_formats_sha256() {
    let ws = TempWorkspace::new("small_5mb");
    let src = ws.path().join("src");
    let doc = src.join("report.json");
    let photo = src.join("photo.jpg");
    let nested = src.join("sub/notes.txt");

    write_compressible_file(&doc, 2 * 1024 * 1024); // 2 MB JSON
    write_incompressible_file(&photo, 1_500_000, 42); // 1.5 MB JPG
    write_compressible_file(&nested, 512 * 1024); // 512 KB text

    let h_doc = sha256_file(&doc);
    let h_photo = sha256_file(&photo);
    let h_nested = sha256_file(&nested);

    for (fmt, mode) in [
        ("zip", CompressionMode::FastSmart),
        ("zip", CompressionMode::Max),
        ("7z", CompressionMode::Balanced),
        ("tar.gz", CompressionMode::Balanced),
    ] {
        let ext = if fmt == "tar.gz" { "tar.gz" } else { fmt };
        let archive_path = ws.path().join(format!("small_{:?}.{}", mode, ext));
        let t0 = Instant::now();
        let (count, out_size) = compress_files(
            &[src.clone()],
            &archive_path,
            fmt,
            mode,
            None,
            None,
        )
        .expect("compress small");
        let comp_ms = t0.elapsed().as_millis();
        assert_eq!(count, 3);
        assert!(out_size > 0);

        let tested = test_archive(&archive_path, None).expect("test integrity");
        assert_eq!(tested, 3);

        let out_dir = ws.path().join(format!("out_{}_{:?}", fmt.replace('.', "_"), mode));
        let t1 = Instant::now();
        let extracted = extract_all(&archive_path, &out_dir, None, None).expect("extract small");
        let ext_ms = t1.elapsed().as_millis();
        assert_eq!(extracted, 3);

        assert_eq!(sha256_file(&out_dir.join("src/report.json")), h_doc);
        assert_eq!(sha256_file(&out_dir.join("src/photo.jpg")), h_photo);
        assert_eq!(sha256_file(&out_dir.join("src/sub/notes.txt")), h_nested);

        println!(
            "[Scenario 1 <5MB] format={} mode={:?} -> size={} KB | compress={}ms | extract={}ms | SHA-256 OK",
            fmt,
            mode,
            out_size / 1024,
            comp_ms,
            ext_ms
        );
    }
}

#[test]
fn scenario_2_media_60mb_smart_lossless_and_single_entry() {
    let ws = TempWorkspace::new("media_60mb");
    let src = ws.path().join("gallery");
    let vid = src.join("clip.mp4");
    let img = src.join("camera.jpg");
    let doc = src.join("backup.json");

    write_incompressible_file(&vid, 40 * 1024 * 1024, 101); // 40 MB MP4
    write_incompressible_file(&img, 10 * 1024 * 1024, 202); // 10 MB JPG
    write_compressible_file(&doc, 10 * 1024 * 1024); // 10 MB JSON

    let h_vid = sha256_file(&vid);
    let h_img = sha256_file(&img);
    let h_doc = sha256_file(&doc);

    let zip_path = ws.path().join("gallery_smart.zip");
    let t0 = Instant::now();
    let (count, out_size) = compress_files(
        &[src.clone()],
        &zip_path,
        "zip",
        CompressionMode::FastSmart,
        None,
        None,
    )
    .expect("compress 60MB smart");
    let comp_sec = t0.elapsed().as_secs_f64();
    assert_eq!(count, 3);
    // 10 MB JSON compresses to ~50 KB, while 50 MB media is Stored instantly -> ~50 MB total
    assert!(out_size < 52 * 1024 * 1024, "Expected smart lossless to compress JSON well, got {}", out_size);

    // Single-entry extract (Open With preview)
    let single_dir = ws.path().join("preview_single");
    let extracted_img = extract_single_entry(&zip_path, "gallery/camera.jpg", &single_dir, None)
        .expect("single entry extract");
    assert_eq!(sha256_file(&extracted_img), h_img);

    let out_dir = ws.path().join("out_60mb");
    let t1 = Instant::now();
    extract_all(&zip_path, &out_dir, None, None).expect("extract 60MB");
    let ext_sec = t1.elapsed().as_secs_f64();

    assert_eq!(sha256_file(&out_dir.join("gallery/clip.mp4")), h_vid);
    assert_eq!(sha256_file(&out_dir.join("gallery/camera.jpg")), h_img);
    assert_eq!(sha256_file(&out_dir.join("gallery/backup.json")), h_doc);

    println!(
        "[Scenario 2 60MB Media Smart] 60 MB -> {:.1} MB | compress={:.2}s ({:.1} MB/s) | extract={:.2}s ({:.1} MB/s) | SHA-256 OK",
        out_size as f64 / (1024.0 * 1024.0),
        comp_sec,
        60.0 / comp_sec.max(0.001),
        ext_sec,
        60.0 / ext_sec.max(0.001),
    );
}

#[test]
fn scenario_3_thousand_small_files_parallel_zip() {
    let ws = TempWorkspace::new("1000_files");
    let src = ws.path().join("many");
    fs::create_dir_all(&src).unwrap();

    for i in 0..1000 {
        let f = src.join(format!("dir_{}/file_{:04}.txt", i % 10, i));
        write_compressible_file(&f, 4 * 1024); // 4 KB each (~4 MB total)
    }
    let sample_hash = sha256_file(&src.join("dir_5/file_0555.txt"));

    let zip_path = ws.path().join("many_1000.zip");
    let t0 = Instant::now();
    let (count, _) = compress_files(
        &[src.clone()],
        &zip_path,
        "zip",
        CompressionMode::FastSmart,
        None,
        None,
    )
    .expect("compress 1000 files");
    let comp_ms = t0.elapsed().as_millis();
    assert_eq!(count, 1000);

    let out_dir = ws.path().join("out_1000");
    let t1 = Instant::now();
    let extracted = extract_all(&zip_path, &out_dir, None, None).expect("parallel extract 1000 files");
    let ext_ms = t1.elapsed().as_millis();
    assert_eq!(extracted, 1000);
    assert_eq!(sha256_file(&out_dir.join("many/dir_5/file_0555.txt")), sample_hash);

    println!(
        "[Scenario 3 1000 Files Parallel] compress={}ms | parallel_extract={}ms | SHA-256 OK",
        comp_ms, ext_ms
    );
}

#[test]
fn scenario_4_large_1gb_streaming_sha256_and_cancel_cleanup() {
    let ws = TempWorkspace::new("large_1gb");
    let big_file = ws.path().join("movie_1gb.mp4");
    let one_gb: usize = 1024 * 1024 * 1024; // 1 GiB

    let t_gen = Instant::now();
    write_incompressible_file(&big_file, one_gb, 777);
    let h_orig = sha256_file(&big_file);
    println!("[Scenario 4 1GB] generated + hashed 1 GiB in {:.2}s", t_gen.elapsed().as_secs_f64());

    // 4a. Test mid-stream cancellation + atomic .rprtmp cleanup
    let cancel_zip = ws.path().join("cancelled_1gb.zip");
    let mut calls = 0u32;
    let mut cancel_cb = |_cur: u64, _tot: u64, _name: &str| -> bool {
        calls += 1;
        calls < 20 // cancel early (~5 MB into the 1 GiB file)
    };
    let cancel_res = compress_files(
        &[big_file.clone()],
        &cancel_zip,
        "zip",
        CompressionMode::FastSmart,
        None,
        Some(&mut cancel_cb),
    );
    assert!(cancel_res.is_err());
    assert!(cancel_res.unwrap_err().to_string().contains(CANCELLED_ERR_MARKER));
    assert!(!cancel_zip.exists(), "Final archive must NOT exist after cancel");
    assert!(
        !ws.path().join("cancelled_1gb.zip.rprtmp").exists(),
        "Temp .rprtmp must be cleaned up after cancel"
    );

    // 4b. Full 1 GiB Smart Lossless ZIP compress + extract + SHA-256 verification
    let zip_path = ws.path().join("movie_1gb.zip");
    let t0 = Instant::now();
    let (count, out_size) = compress_files(
        &[big_file.clone()],
        &zip_path,
        "zip",
        CompressionMode::FastSmart,
        None,
        None,
    )
    .expect("compress 1GB");
    let comp_sec = t0.elapsed().as_secs_f64();
    assert_eq!(count, 1);
    assert!(out_size >= one_gb as u64);

    let out_dir = ws.path().join("out_1gb");
    let t_list = Instant::now();
    let (mmap_info, _) = list_archive(&zip_path, None).expect("mmap list 1GB");
    let list_ms = t_list.elapsed().as_millis();
    assert_eq!(mmap_info.file_count, 1);

    let t1 = Instant::now();
    let extracted = extract_all(&zip_path, &out_dir, None, None).expect("extract 1GB");
    let ext_sec = t1.elapsed().as_secs_f64();
    assert_eq!(extracted, 1);
    assert_eq!(sha256_file(&out_dir.join("movie_1gb.mp4")), h_orig);

    println!(
        "[Scenario 4 1GB Full] compress={:.2}s ({:.1} MB/s) | mmap_list={}ms | extract={:.2}s ({:.1} MB/s) | Cancel & Atomic OK | SHA-256 OK",
        comp_sec,
        1024.0 / comp_sec.max(0.001),
        list_ms,
        ext_sec,
        1024.0 / ext_sec.max(0.001),
    );
}

#[test]
fn scenario_5_password_aes256_and_corrupt_crc_detection() {
    let ws = TempWorkspace::new("security_crc");
    let secret = ws.path().join("secret.txt");
    write_compressible_file(&secret, 512 * 1024);
    let h_orig = sha256_file(&secret);

    // 5a. AES-256 encrypted ZIP: wrong password fails, right password succeeds
    let enc_zip = ws.path().join("encrypted.zip");
    compress_files(
        &[secret.clone()],
        &enc_zip,
        "zip",
        CompressionMode::Balanced,
        Some("RprSecret123!"),
        None,
    )
    .expect("compress encrypted zip");

    let (info, _) = list_archive(&enc_zip, None).expect("list encrypted");
    assert!(info.encrypted);

    assert!(test_archive(&enc_zip, Some("WrongPass")).is_err());
    assert!(test_archive(&enc_zip, Some("RprSecret123!")).is_ok());

    let out_enc = ws.path().join("out_enc");
    extract_all(&enc_zip, &out_enc, Some("RprSecret123!"), None).expect("extract encrypted");
    assert_eq!(sha256_file(&out_enc.join("secret.txt")), h_orig);

    // 5b. Deliberately corrupt 1 byte in the middle of an archive -> must fail & leave NO partial file
    let plain_zip = ws.path().join("plain.zip");
    compress_files(
        &[secret.clone()],
        &plain_zip,
        "zip",
        CompressionMode::Balanced,
        None,
        None,
    )
    .expect("compress plain zip");

    let mut bytes = fs::read(&plain_zip).unwrap();
    let mid = bytes.len() / 2;
    bytes[mid] ^= 0xFF;
    fs::write(&plain_zip, &bytes).unwrap();

    assert!(test_archive(&plain_zip, None).is_err(), "Corrupt ZIP must fail integrity test");
    let out_corrupt = ws.path().join("out_corrupt");
    assert!(extract_all(&plain_zip, &out_corrupt, None, None).is_err(), "Corrupt ZIP must fail extract");
    assert!(!out_corrupt.join("secret.txt").exists(), "Corrupt extract must NOT leave partial file");
    assert!(!out_corrupt.join("secret.txt.rprtmp").exists(), "Corrupt extract must clean .rprtmp");

    println!("[Scenario 5 Security & Corrupt CRC] AES-256 OK | Corrupt CRC rejected & zero partial files left OK");
}

#[test]
fn scenario_6_split_volume_single_pass_compress_and_extract() {
    let ws = TempWorkspace::new("split_volumes");
    let src = ws.path().join("bundle");
    let media_a = src.join("video_a.mp4");
    let media_b = src.join("sub/clip_b.mp4");
    let notes = src.join("notes.json");

    // ~2.8 MB incompressible + 512 KB JSON -> split at 700 KB => >= 4 volumes (.001 .. .004)
    write_incompressible_file(&media_a, 1_800_000, 314);
    write_incompressible_file(&media_b, 1_000_000, 271);
    write_compressible_file(&notes, 512 * 1024);

    let h_a = sha256_file(&media_a);
    let h_b = sha256_file(&media_b);
    let h_notes = sha256_file(&notes);

    let target_base = ws.path().join("split_arc.zip");
    let t0 = Instant::now();
    let outcome = compress_pro(
        &[src.clone()],
        &target_base,
        "zip",
        CompressionMode::FastSmart,
        None,
        700 * 1024, // 700 KB per volume
        0,
        true,
        None,
    )
    .expect("split compress pro");
    let comp_ms = t0.elapsed().as_millis();

    assert!(outcome.verified);
    assert!(outcome.split_count >= 3, "Expected >=3 split volumes, got {}", outcome.split_count);
    assert!(outcome.output_path.to_string_lossy().ends_with(".001"));
    assert!(ws.path().join("split_arc.zip.001").exists());
    assert!(ws.path().join("split_arc.zip.002").exists());
    assert!(ws.path().join("split_arc.zip.003").exists());
    // Ensure zero temp monolith or .rprtmp leftovers
    assert!(!target_base.exists(), "Single-pass SplittingWriter must not write unsplit base file");
    assert!(!ws.path().join("split_arc.zip.001.rprtmp").exists());

    let (info, entries) = list_archive(&outcome.output_path, None).expect("list split zip");
    assert_eq!(info.file_count, 3);
    assert_eq!(entries.iter().filter(|e| !e.is_dir).count(), 3);

    let out_dir = ws.path().join("out_split");
    let t1 = Instant::now();
    let ext = extract_all_pro(&outcome.output_path, &out_dir, None, false, true, None)
        .expect("extract split zip");
    let ext_ms = t1.elapsed().as_millis();
    assert_eq!(ext.extracted_count, 3);
    assert!(!ext.healed);

    assert_eq!(sha256_file(&out_dir.join("bundle/video_a.mp4")), h_a);
    assert_eq!(sha256_file(&out_dir.join("bundle/sub/clip_b.mp4")), h_b);
    assert_eq!(sha256_file(&out_dir.join("bundle/notes.json")), h_notes);

    // Also test split cancellation cleans all .001.rprtmp / .002.rprtmp parts
    let cancel_base = ws.path().join("cancel_split.zip");
    let mut calls = 0u32;
    let mut cancel_cb = |_c: u64, _t: u64, _n: &str| -> bool {
        calls += 1;
        calls < 5
    };
    let cancel_res = compress_pro(
        &[src],
        &cancel_base,
        "zip",
        CompressionMode::FastSmart,
        None,
        512 * 1024,
        0,
        false,
        Some(&mut cancel_cb),
    );
    assert!(cancel_res.is_err());
    assert!(!ws.path().join("cancel_split.zip.001").exists());
    assert!(!ws.path().join("cancel_split.zip.001.rprtmp").exists());
    assert!(!ws.path().join("cancel_split.zip.002.rprtmp").exists());

    println!(
        "[Scenario 6 Split Volumes] parts={} total={} KB | compress={}ms | extract={}ms | SHA-256 100% OK",
        outcome.split_count,
        outcome.output_size / 1024,
        comp_ms,
        ext_ms
    );
}

#[test]
fn scenario_7_striped_reed_solomon_recovery_and_auto_heal() {
    let ws = TempWorkspace::new("reed_solomon_heal");
    let src = ws.path().join("important");
    let payload = src.join("dataset.bin");
    let doc = src.join("readme.txt");

    write_incompressible_file(&payload, 4 * 1024 * 1024, 9001); // 4 MB
    write_compressible_file(&doc, 256 * 1024);

    let h_payload = sha256_file(&payload);
    let h_doc = sha256_file(&doc);

    let arc_path = ws.path().join("protected.zip");
    let outcome = compress_pro(
        &[src],
        &arc_path,
        "zip",
        CompressionMode::FastSmart,
        None,
        0,
        5, // 5% Reed-Solomon parity
        true,
        None,
    )
    .expect("compress with recovery record");

    assert!(outcome.verified);
    let rec_path = outcome.recovery_path.expect("recovery path created");
    assert!(rec_path.exists());
    let rec_size = fs::metadata(&rec_path).unwrap().len();

    // Deliberately corrupt multiple regions of the archive (header/middle + near end, within 5% budget)
    let arc_len = fs::metadata(&arc_path).unwrap().len();
    {
        let mut f = OpenOptions::new().read(true).write(true).open(&arc_path).unwrap();
        // Corrupt 16 KB near 25% offset and 16 KB near 75% offset
        let mut garbage = vec![0xAAu8; 16 * 1024];
        for (i, b) in garbage.iter_mut().enumerate() {
            *b = (i as u8).wrapping_mul(73).wrapping_add(0x5A);
        }
        f.seek(SeekFrom::Start(arc_len / 4)).unwrap();
        f.write_all(&garbage).unwrap();
        f.seek(SeekFrom::Start((arc_len * 3) / 4)).unwrap();
        f.write_all(&garbage).unwrap();
        f.sync_all().unwrap();
    }

    // Confirm normal unhealed test & extract fail!
    assert!(test_archive(&arc_path, None).is_err(), "Corrupted archive must fail test_archive");
    let out_no_heal = ws.path().join("out_no_heal");
    assert!(
        extract_all_pro(&arc_path, &out_no_heal, None, false, true, None).is_err(),
        "auto_heal=false must fail on damaged archive"
    );

    // Run Auto-Heal!
    let out_healed = ws.path().join("out_healed");
    let t_heal = Instant::now();
    let healed_res = extract_all_pro(&arc_path, &out_healed, None, true, true, None)
        .expect("auto_heal with Reed-Solomon must succeed");
    let heal_ms = t_heal.elapsed().as_millis();

    assert!(healed_res.healed);
    assert!(healed_res
        .heal_message
        .as_deref()
        .unwrap_or("")
        .contains("Reed-Solomon"));
    assert_eq!(healed_res.extracted_count, 2);
    assert_eq!(sha256_file(&out_healed.join("important/dataset.bin")), h_payload);
    assert_eq!(sha256_file(&out_healed.join("important/readme.txt")), h_doc);
    // Repaired archive itself now passes full integrity test again
    assert_eq!(test_archive(&arc_path, None).unwrap(), 2);

    println!(
        "[Scenario 7 Reed-Solomon Auto-Heal] archive={} KB | .rprrec={} KB | 32 KB corrupted -> 100% SHA-256 restored in {}ms",
        arc_len / 1024,
        rec_size / 1024,
        heal_ms
    );
}

#[test]
fn scenario_8_zip_central_directory_salvage() {
    let ws = TempWorkspace::new("zip_salvage");
    let f1 = ws.path().join("alpha.txt");
    let f2 = ws.path().join("beta.bin");
    let f3 = ws.path().join("gamma.bin");

    write_compressible_file(&f1, 64 * 1024);
    write_incompressible_file(&f2, 200 * 1024, 11);
    write_incompressible_file(&f3, 400 * 1024, 22);

    let h1 = sha256_file(&f1);
    let h2 = sha256_file(&f2);

    let zip_path = ws.path().join("truncated.zip");
    compress_files(
        &[f1, f2, f3],
        &zip_path,
        "zip",
        CompressionMode::Balanced,
        None,
        None,
    )
    .expect("create zip");

    // Truncate the last 200 KB of the ZIP: destroys Central Directory AND partially cuts gamma.bin
    let orig_len = fs::metadata(&zip_path).unwrap().len();
    let f = OpenOptions::new().write(true).open(&zip_path).unwrap();
    f.set_len(orig_len - 200 * 1024).unwrap();
    drop(f);

    // Normal list/extract must fail because Central Directory is gone
    assert!(list_archive(&zip_path, None).is_err());
    assert!(extract_all_pro(&zip_path, &ws.path().join("no_heal"), None, false, true, None).is_err());

    // Auto-Heal without .rprrec triggers ZIP Local Header Salvage -> rescues alpha.txt & beta.bin!
    let salvage_dir = ws.path().join("salvaged");
    let res = extract_all_pro(&zip_path, &salvage_dir, None, true, true, None)
        .expect("zip salvage must rescue intact entries");
    assert!(res.healed);
    assert_eq!(res.extracted_count, 2);
    assert_eq!(sha256_file(&salvage_dir.join("alpha.txt")), h1);
    assert_eq!(sha256_file(&salvage_dir.join("beta.bin")), h2);
    assert!(!salvage_dir.join("gamma.bin").exists(), "Truncated entry must NOT be left behind");

    println!(
        "[Scenario 8 ZIP Salvage] Central Dir + tail truncated -> rescued {}/3 intact entries | SHA-256 OK",
        res.extracted_count
    );
}

#[test]
fn scenario_9_zstandard_tar_zst_and_raw_zst() {
    let ws = TempWorkspace::new("zstd_formats");
    let src = ws.path().join("docs");
    let f1 = src.join("app.log");
    let f2 = src.join("sub/blob.bin");
    write_compressible_file(&f1, 1024 * 1024); // 1 MB compressible
    write_incompressible_file(&f2, 512 * 1024, 555);
    let h1 = sha256_file(&f1);
    let h2 = sha256_file(&f2);

    // 9a. .tar.zst compress & extract
    let tar_zst = ws.path().join("archive.tar.zst");
    let t0 = Instant::now();
    let out_tar = compress_pro(
        &[src],
        &tar_zst,
        "tar.zst",
        CompressionMode::Balanced,
        None,
        0,
        0,
        true,
        None,
    )
    .expect("compress tar.zst");
    let comp_ms = t0.elapsed().as_millis();
    assert_eq!(out_tar.file_count, 2);
    assert!(out_tar.verified);
    assert!(out_tar.output_size < 700 * 1024, "Expected high compression on 1MB JSON log");

    let (info, entries) = list_archive(&tar_zst, None).expect("list tar.zst");
    assert_eq!(info.format, "TAR.ZST");
    assert_eq!(entries.iter().filter(|e| !e.is_dir).count(), 2);

    let out_dir = ws.path().join("out_tar_zst");
    let t1 = Instant::now();
    let ext = extract_all_pro(&tar_zst, &out_dir, None, false, true, None).expect("extract tar.zst");
    let ext_ms = t1.elapsed().as_millis();
    assert_eq!(ext.extracted_count, 2);
    assert_eq!(sha256_file(&out_dir.join("docs/app.log")), h1);
    assert_eq!(sha256_file(&out_dir.join("docs/sub/blob.bin")), h2);

    // 9b. Single-file .zst compress & extract
    let raw_zst = ws.path().join("app.log.zst");
    let out_zst = compress_pro(
        &[f1.clone()],
        &raw_zst,
        "zst",
        CompressionMode::FastSmart,
        None,
        0,
        0,
        true,
        None,
    )
    .expect("compress .zst");
    assert_eq!(out_zst.file_count, 1);
    assert!(out_zst.verified);

    let out_zst_dir = ws.path().join("out_raw_zst");
    let ext_zst = extract_all_pro(&raw_zst, &out_zst_dir, None, false, true, None).expect("extract .zst");
    assert_eq!(ext_zst.extracted_count, 1);
    assert_eq!(sha256_file(&out_zst_dir.join("app.log")), h1);

    // Check APK/XAPK/APKS/ISO format detection
    assert_eq!(ArchiveFormat::detect(Path::new("app.apk")), Some(ArchiveFormat::Zip));
    assert_eq!(ArchiveFormat::detect(Path::new("game.xapk")), Some(ArchiveFormat::Zip));
    assert_eq!(ArchiveFormat::detect(Path::new("bundle.apks")), Some(ArchiveFormat::Zip));
    assert_eq!(ArchiveFormat::detect(Path::new("os.iso")), Some(ArchiveFormat::Iso));
    assert_eq!(ArchiveFormat::detect(Path::new("pkg.tar.zst")), Some(ArchiveFormat::TarZst));
    assert_eq!(ArchiveFormat::detect(Path::new("file.zst")), Some(ArchiveFormat::Zst));

    println!(
        "[Scenario 9 Zstd & Formats] .tar.zst 1.5MB -> {} KB | compress={}ms | extract={}ms | .zst & APK/ISO detection OK",
        out_tar.output_size / 1024,
        comp_ms,
        ext_ms
    );
}

#[test]
fn scenario_10_modify_zip_text_reader_blake3_hash_and_iso() {
    let ws = TempWorkspace::new("pilar_2_3_4_iso");

    // 10a. Modify ZIP (add, rename, delete) + raw copy untouched entry
    let f_keep = ws.path().join("keep.txt");
    let f_del = ws.path().join("delete_me.txt");
    let f_ren = ws.path().join("old_name.json");
    let f_add = ws.path().join("added.rs");
    fs::write(&f_keep, b"Untouched entry payload\n").unwrap();
    fs::write(&f_del, b"Will be deleted\n").unwrap();
    fs::write(&f_ren, b"{\"status\":\"renamed\"}\n").unwrap();
    let long_rust = "fn main() {\n    println!(\"Hello RustyZip!\");\n}\n".repeat(40);
    fs::write(&f_add, long_rust.as_bytes()).unwrap();

    let zip_path = ws.path().join("editable.zip");
    compress_files(
        &[f_keep.clone(), f_del, f_ren],
        &zip_path,
        "zip",
        CompressionMode::Balanced,
        None,
        None,
    )
    .expect("create editable zip");

    let mut rename_map = HashMap::new();
    rename_map.insert("old_name.json".to_string(), "folder/new_name.json".to_string());
    let modified = modify_zip(
        &zip_path,
        &[f_add.clone()],
        &["delete_me.txt".to_string()],
        &rename_map,
        None,
    )
    .expect("modify_zip");
    assert_eq!(modified, 3); // 1 deleted + 1 renamed + 1 added

    let (info, entries) = list_archive(&zip_path, None).expect("list modified zip");
    assert_eq!(info.file_count, 3);
    let names: Vec<&str> = entries.iter().map(|e| e.path.as_str()).collect();
    assert!(names.contains(&"keep.txt"));
    assert!(names.contains(&"folder/new_name.json"));
    assert!(names.contains(&"added.rs"));
    assert!(!names.contains(&"delete_me.txt"));
    assert!(!names.contains(&"old_name.json"));

    // 10b. Fast built-in text reader (truncated + full) without temp files
    let (full_txt, trunc_false) =
        read_entry_text(&zip_path, "folder/new_name.json", None, 4096).expect("read text");
    assert!(!trunc_false);
    assert_eq!(full_txt, "{\"status\":\"renamed\"}\n");

    let (part_txt, trunc_true) =
        read_entry_text(&zip_path, "added.rs", None, 64).expect("read truncated text");
    assert!(trunc_true);
    assert!(part_txt.len() <= 64);
    assert!(part_txt.starts_with("fn main()"));

    // Also test overwrite=false on extract_all_pro
    let out_ovr = ws.path().join("out_overwrite");
    fs::create_dir_all(&out_ovr).unwrap();
    fs::write(out_ovr.join("keep.txt"), b"EXISTING_DO_NOT_OVERWRITE").unwrap();
    let ext_no_ovr = extract_all_pro(&zip_path, &out_ovr, None, false, false, None)
        .expect("extract overwrite=false");
    assert_eq!(ext_no_ovr.extracted_count, 2); // skipped keep.txt, extracted folder/new_name.json & added.rs
    assert_eq!(
        fs::read(out_ovr.join("keep.txt")).unwrap(),
        b"EXISTING_DO_NOT_OVERWRITE"
    );

    // 10c. Fast BLAKE3 duplicate file hasher
    let dup_copy = ws.path().join("added_copy.rs");
    fs::copy(&f_add, &dup_copy).unwrap();
    let (h1, s1) = hash_file_fast(&f_add).expect("hash original");
    let (h2, s2) = hash_file_fast(&dup_copy).expect("hash duplicate");
    let (h3, _) = hash_file_fast(&f_keep).expect("hash different");
    assert_eq!(h1, h2);
    assert_eq!(s1, s2);
    assert_eq!(s1, long_rust.len() as u64);
    assert_ne!(h1, h3);

    // 10d. Pure-Rust ISO-9660 reader/extractor sanity check
    let iso_path = ws.path().join("test.iso");
    build_minimal_iso(&iso_path, "HELLO.TXT;1", b"ISO9660 pure rust works!");
    let (iso_info, iso_entries) = list_archive(&iso_path, None).expect("list iso");
    assert_eq!(iso_info.format, "ISO");
    assert_eq!(iso_entries.len(), 1);
    assert_eq!(iso_entries[0].path, "HELLO.TXT");
    assert_eq!(test_archive(&iso_path, None).unwrap(), 1);
    let (iso_text, iso_trunc) = read_entry_text(&iso_path, "HELLO.TXT", None, 1024).unwrap();
    assert!(!iso_trunc);
    assert_eq!(iso_text, "ISO9660 pure rust works!");
    let out_iso = ws.path().join("out_iso");
    extract_all_pro(&iso_path, &out_iso, None, false, true, None).expect("extract iso");
    assert_eq!(fs::read(out_iso.join("HELLO.TXT")).unwrap(), b"ISO9660 pure rust works!");

    println!("[Scenario 10 Edit/Text/Hash/ISO] modify_zip OK | read_entry_text OK | blake3 duplicate OK | ISO-9660 OK");
}

/// Build a valid minimal single-file ISO-9660 image on disk (PVD at sector 16, root dir at 18, file at 19).
fn build_minimal_iso(path: &Path, iso_name: &str, content: &[u8]) {
    let mut img = vec![0u8; 20 * 2048];
    // Sector 16: Primary Volume Descriptor
    let pvd = &mut img[16 * 2048..17 * 2048];
    pvd[0] = 1;
    pvd[1..6].copy_from_slice(b"CD001");
    pvd[6] = 1;
    pvd[128..130].copy_from_slice(&2048u16.to_le_bytes());
    // Root directory record at offset 156 (34 bytes) -> LBA 18, len 2048
    pvd[156] = 34;
    pvd[158..162].copy_from_slice(&18u32.to_le_bytes());
    pvd[166..170].copy_from_slice(&2048u32.to_le_bytes());
    pvd[156 + 25] = 0x02;
    pvd[156 + 32] = 1;
    pvd[156 + 33] = 0x00;

    // Sector 17: Volume Descriptor Set Terminator
    let term = &mut img[17 * 2048..18 * 2048];
    term[0] = 255;
    term[1..6].copy_from_slice(b"CD001");
    term[6] = 1;

    // Sector 18: Root directory containing '.' , '..' , and our file at LBA 19
    let dir = &mut img[18 * 2048..19 * 2048];
    let mut off = 0usize;
    // '.' entry
    dir[off] = 34;
    dir[off + 2..off + 6].copy_from_slice(&18u32.to_le_bytes());
    dir[off + 10..off + 14].copy_from_slice(&2048u32.to_le_bytes());
    dir[off + 25] = 0x02;
    dir[off + 32] = 1;
    dir[off + 33] = 0x00;
    off += 34;
    // '..' entry
    dir[off] = 34;
    dir[off + 2..off + 6].copy_from_slice(&18u32.to_le_bytes());
    dir[off + 10..off + 14].copy_from_slice(&2048u32.to_le_bytes());
    dir[off + 25] = 0x02;
    dir[off + 32] = 1;
    dir[off + 33] = 0x01;
    off += 34;
    // File entry
    let name_bytes = iso_name.as_bytes();
    let rec_len = 33 + name_bytes.len() + if name_bytes.len() % 2 == 0 { 1 } else { 0 };
    dir[off] = rec_len as u8;
    dir[off + 2..off + 6].copy_from_slice(&19u32.to_le_bytes());
    dir[off + 10..off + 14].copy_from_slice(&(content.len() as u32).to_le_bytes());
    dir[off + 25] = 0x00;
    dir[off + 32] = name_bytes.len() as u8;
    dir[off + 33..off + 33 + name_bytes.len()].copy_from_slice(name_bytes);

    // Sector 19: File payload
    img[19 * 2048..19 * 2048 + content.len()].copy_from_slice(content);
    fs::write(path, &img).unwrap();
}

fn push_jpeg_segment(buf: &mut Vec<u8>, marker: u8, payload: &[u8]) {
    buf.push(0xFF);
    buf.push(marker);
    let len = (payload.len() + 2) as u16;
    buf.extend_from_slice(&len.to_be_bytes());
    buf.extend_from_slice(payload);
}

fn push_png_chunk(buf: &mut Vec<u8>, chunk_type: &[u8; 4], data: &[u8]) {
    buf.extend_from_slice(&(data.len() as u32).to_be_bytes());
    buf.extend_from_slice(chunk_type);
    buf.extend_from_slice(data);
    let mut hasher = crc32fast::Hasher::new();
    hasher.update(chunk_type);
    hasher.update(data);
    buf.extend_from_slice(&hasher.finalize().to_be_bytes());
}

fn contains_subslice(haystack: &[u8], needle: &[u8]) -> bool {
    !needle.is_empty() && haystack.windows(needle.len()).any(|w| w == needle)
}

#[test]
fn scenario_11_global_parallel_archive_search() {
    let ws = TempWorkspace::new("parallel_search");

    // Archive 1: ZIP with nested invoice
    let src_zip = ws.path().join("src_zip");
    let inv_zip = src_zip.join("nested/invoices/Invoice_2026_March.pdf");
    let doc_zip = src_zip.join("docs/readme.md");
    write_compressible_file(&inv_zip, 8 * 1024);
    write_compressible_file(&doc_zip, 4 * 1024);
    let arc_zip = ws.path().join("alpha.zip");
    compress_files(&[src_zip], &arc_zip, "zip", CompressionMode::FastSmart, None, None)
        .expect("create alpha.zip");

    // Archive 2: 7Z with nested invoice
    let src_7z = ws.path().join("src_7z");
    let inv_7z = src_7z.join("photos/vacation/INVOICE_scan.png");
    let code_7z = src_7z.join("src/main.rs");
    write_compressible_file(&inv_7z, 6 * 1024);
    write_compressible_file(&code_7z, 4 * 1024);
    let arc_7z = ws.path().join("beta.7z");
    compress_files(&[src_7z], &arc_7z, "7z", CompressionMode::Balanced, None, None)
        .expect("create beta.7z");

    // Archive 3: TAR.ZST with nested invoice
    let src_zst = ws.path().join("src_zst");
    let inv_zst = src_zst.join("backups/2026/invoice_archive.json");
    let log_zst = src_zst.join("logs/app.log");
    write_compressible_file(&inv_zst, 12 * 1024);
    write_compressible_file(&log_zst, 4 * 1024);
    let arc_zst = ws.path().join("gamma.tar.zst");
    compress_files(&[src_zst], &arc_zst, "tar.zst", CompressionMode::Balanced, None, None)
        .expect("create gamma.tar.zst");

    // Corrupt ZIP + missing path to verify graceful skipping
    let corrupt_zip = ws.path().join("corrupt.zip");
    fs::write(&corrupt_zip, b"NOT_A_VALID_ZIP_HEADER_12345").unwrap();
    let missing_arc = ws.path().join("does_not_exist.zip");

    let all_archives = vec![
        arc_zip.clone(),
        arc_7z.clone(),
        arc_zst.clone(),
        corrupt_zip,
        missing_arc,
    ];

    let t0 = Instant::now();
    let (matches, scanned) = search_in_archives(&all_archives, "iNvOiCe", 200);
    let search_ms = t0.elapsed().as_millis();

    assert_eq!(scanned, 3, "Expected 3 valid archives scanned, skipping corrupt/missing");
    let file_matches: Vec<_> = matches.iter().filter(|m| !m.is_dir).collect();
    assert_eq!(
        file_matches.len(),
        3,
        "Expected 3 invoice file matches across zip/7z/tar.zst, got {:?}",
        matches
    );
    assert!(
        matches.iter().any(|m| m.is_dir && m.entry_name == "invoices"),
        "Expected directory match for nested/invoices/, got {:?}",
        matches
    );

    let archive_names: Vec<&str> = file_matches.iter().map(|m| m.archive_name.as_str()).collect();
    assert!(archive_names.contains(&"alpha.zip"));
    assert!(archive_names.contains(&"beta.7z"));
    assert!(archive_names.contains(&"gamma.tar.zst"));
    assert!(file_matches.iter().any(|m| m.entry_name == "Invoice_2026_March.pdf" && m.size == 8 * 1024));
    assert!(file_matches.iter().any(|m| m.entry_name == "INVOICE_scan.png" && m.size == 6 * 1024));
    assert!(file_matches.iter().any(|m| m.entry_name == "invoice_archive.json" && m.size == 12 * 1024));

    // Verify max_results cap stops collection accurately
    let (capped, _) = search_in_archives(&all_archives, "iNvOiCe", 2);
    assert_eq!(capped.len(), 2);

    // Verify folder-segment match
    let (folder_matches, _) = search_in_archives(&all_archives, "VACATION", 50);
    assert!(folder_matches
        .iter()
        .any(|m| !m.is_dir && m.entry_path == "src_7z/photos/vacation/INVOICE_scan.png"));

    println!(
        "[Scenario 11 Parallel Search] scanned={} archives (corrupt skipped) | matches={} | time={}ms | OK",
        scanned,
        matches.len(),
        search_ms
    );
}

#[test]
fn scenario_12_lossless_media_privacy_strip_and_oxipng() {
    let ws = TempWorkspace::new("media_opt");

    // 12a. Synthetic valid JPEG with APP0 (JFIF), APP1 (EXIF/GPS), APP13 (IPTC), COM, DQT, SOF0, DHT, SOS + entropy data + EOI
    let mut jpg = Vec::new();
    jpg.extend_from_slice(&[0xFF, 0xD8]); // SOI
    push_jpeg_segment(&mut jpg, 0xE0, b"JFIF\0\x01\x01\x00\x00\x01\x00\x01\x00\x00"); // APP0
    push_jpeg_segment(
        &mut jpg,
        0xE1,
        b"Exif\0\0GPS_LAT=37.7749_LON=-122.4194_DEVICE_SERIAL_998877",
    ); // APP1
    push_jpeg_segment(&mut jpg, 0xED, b"Photoshop 3.0\0IPTC_AUTHOR_SECRET"); // APP13
    push_jpeg_segment(&mut jpg, 0xFE, b"Sensitive camera comment"); // COM
    let dqt_payload = [0x00u8; 65];
    push_jpeg_segment(&mut jpg, 0xDB, &dqt_payload); // DQT
    let sof0_payload = [8, 0, 16, 0, 16, 1, 1, 0x11, 0];
    push_jpeg_segment(&mut jpg, 0xC0, &sof0_payload); // SOF0
    let dht_payload = [0x00, 0x01, 0x00, 0x00, 0x00, 0x00];
    push_jpeg_segment(&mut jpg, 0xC4, &dht_payload); // DHT
    let sos_header = [1, 1, 0x00, 0, 63, 0];
    push_jpeg_segment(&mut jpg, 0xDA, &sos_header); // SOS
    // Raw entropy-coded scan stream including 0xFF 0x00 byte stuffing and 0xFF 0xD0 restart marker
    let entropy_stream: Vec<u8> = vec![
        0x12, 0x34, 0xFF, 0x00, 0x56, 0x78, 0xFF, 0xD0, 0x9A, 0xBC, 0xFF, 0x00, 0xDE, 0xF0,
    ];
    jpg.extend_from_slice(&entropy_stream);
    jpg.extend_from_slice(&[0xFF, 0xD9]); // EOI

    let jpg_in = ws.path().join("camera_gps.jpg");
    let jpg_out = ws.path().join("camera_clean.jpg");
    fs::write(&jpg_in, &jpg).unwrap();

    let (jpg_orig, jpg_stripped_sz, jpg_mod) =
        optimize_and_strip_media(&jpg_in, &jpg_out, true, false).expect("strip jpeg exif");
    assert!(jpg_mod);
    assert!(jpg_stripped_sz < jpg_orig);

    let clean_jpg = fs::read(&jpg_out).unwrap();
    assert!(clean_jpg.starts_with(&[0xFF, 0xD8]), "JPEG SOI must be intact");
    assert!(clean_jpg.ends_with(&[0xFF, 0xD9]), "JPEG EOI must be intact");
    assert!(contains_subslice(&clean_jpg, b"JFIF"), "APP0 JFIF must remain untouched");
    assert!(contains_subslice(&clean_jpg, &entropy_stream), "Entropy scan data must be 100% bit-for-bit untouched");
    assert!(!contains_subslice(&clean_jpg, b"GPS_LAT"), "APP1 EXIF/GPS must be stripped");
    assert!(!contains_subslice(&clean_jpg, b"IPTC_AUTHOR_SECRET"), "APP13 IPTC must be stripped");
    assert!(!contains_subslice(&clean_jpg, b"Sensitive camera comment"), "COM comment must be stripped");
    assert!(!contains_subslice(&clean_jpg, &[0xFF, 0xE1]), "APP1 marker must be removed");
    assert!(!contains_subslice(&clean_jpg, &[0xFF, 0xED]), "APP13 marker must be removed");
    assert!(!contains_subslice(&clean_jpg, &[0xFF, 0xFE]), "COM marker must be removed");

    // Re-running on already clean JPEG reports modified=false
    let (_, _, jpg_mod_again) =
        optimize_and_strip_media(&jpg_out, &jpg_out, true, false).expect("re-strip clean jpeg");
    assert!(!jpg_mod_again);

    // 12b. Valid 64x64 RGB PNG with uncompressed zlib IDAT + eXIf + tEXt + iTXt + sRGB
    let width = 64u32;
    let height = 64u32;
    let mut raw_scanlines = Vec::with_capacity((1 + width as usize * 3) * height as usize);
    for y in 0..height {
        raw_scanlines.push(0u8); // filter None
        for x in 0..width {
            raw_scanlines.push(((x * 4) & 0xFF) as u8);
            raw_scanlines.push(((y * 4) & 0xFF) as u8);
            raw_scanlines.push(128);
        }
    }
    let mut zlib_enc = flate2::write::ZlibEncoder::new(Vec::new(), flate2::Compression::none());
    zlib_enc.write_all(&raw_scanlines).unwrap();
    let idat_data = zlib_enc.finish().unwrap();

    let mut png = Vec::new();
    png.extend_from_slice(b"\x89PNG\r\n\x1a\n");
    let mut ihdr = Vec::with_capacity(13);
    ihdr.extend_from_slice(&width.to_be_bytes());
    ihdr.extend_from_slice(&height.to_be_bytes());
    ihdr.extend_from_slice(&[8, 2, 0, 0, 0]); // 8-bit RGB, non-interlaced
    push_png_chunk(&mut png, b"IHDR", &ihdr);
    push_png_chunk(&mut png, b"sRGB", &[0]);
    push_png_chunk(&mut png, b"eXIf", b"II*\0GPS_SECRET_PNG_EXIF");
    push_png_chunk(&mut png, b"tEXt", b"Author\0ConfidentialUser");
    push_png_chunk(&mut png, b"iTXt", b"Comment\0\0\0\0PrivateNotes");
    push_png_chunk(&mut png, b"IDAT", &idat_data);
    push_png_chunk(&mut png, b"IEND", &[]);

    let png_in = ws.path().join("raw_photo.png");
    let png_stripped = ws.path().join("stripped_only.png");
    let png_opt = ws.path().join("optimized.png");
    fs::write(&png_in, &png).unwrap();

    // Pure-Rust chunk strip without oxipng recompression
    let (p_orig, p_strip_sz, p_strip_mod) =
        optimize_and_strip_media(&png_in, &png_stripped, true, false).expect("pure-rust strip png");
    assert!(p_strip_mod);
    assert!(p_strip_sz < p_orig);
    let stripped_bytes = fs::read(&png_stripped).unwrap();
    assert!(stripped_bytes.starts_with(b"\x89PNG\r\n\x1a\n"));
    assert!(contains_subslice(&stripped_bytes, b"sRGB"));
    assert!(!contains_subslice(&stripped_bytes, b"eXIf"));
    assert!(!contains_subslice(&stripped_bytes, b"tEXt"));
    assert!(!contains_subslice(&stripped_bytes, b"iTXt"));

    // Oxipng preset-2 lossless optimization + Safe strip
    let t_png = Instant::now();
    let (_, p_opt_sz, p_opt_mod) =
        optimize_and_strip_media(&png_in, &png_opt, true, true).expect("oxipng optimize");
    let png_ms = t_png.elapsed().as_millis();
    assert!(p_opt_mod);
    assert!(p_opt_sz < p_strip_sz, "oxipng should shrink uncompressed IDAT ({} < {})", p_opt_sz, p_strip_sz);
    let opt_bytes = fs::read(&png_opt).unwrap();
    assert!(opt_bytes.starts_with(b"\x89PNG\r\n\x1a\n"));
    assert!(contains_subslice(&opt_bytes, b"IHDR"));
    assert!(contains_subslice(&opt_bytes, b"IEND"));
    assert!(!contains_subslice(&opt_bytes, b"GPS_SECRET_PNG_EXIF"));
    assert!(!contains_subslice(&opt_bytes, b"ConfidentialUser"));

    println!(
        "[Scenario 12 Media Opt] JPEG {}B -> {}B (EXIF/GPS/IPTC/COM stripped) | PNG {}B -> strip={}B -> oxipng={}B in {}ms | OK",
        jpg_orig, jpg_stripped_sz, p_orig, p_strip_sz, p_opt_sz, png_ms
    );
}

#[test]
fn scenario_13_secure_file_shredder() {
    let ws = TempWorkspace::new("secure_shred");

    // Multi-chunk file (> 2 * 256 KB) + nested directories + empty file
    let big_secret = ws.path().join("secret_master.key");
    write_incompressible_file(&big_secret, 650 * 1024, 1337);

    let vault = ws.path().join("vault");
    let sub1 = vault.join("layer1/layer2/key_a.dat");
    let sub2 = vault.join("layer1/key_b.bin");
    let empty_f = vault.join("layer1/layer2/empty.txt");
    write_compressible_file(&sub1, 128 * 1024);
    write_incompressible_file(&sub2, 300 * 1024, 4242);
    fs::write(&empty_f, b"").unwrap();

    assert!(big_secret.exists());
    assert!(sub1.exists());
    assert!(sub2.exists());
    assert!(empty_f.exists());

    let t0 = Instant::now();
    let (shredded, failed) = shred_paths(&[big_secret.clone(), vault.clone()]);
    let shred_ms = t0.elapsed().as_millis();

    assert_eq!(failed, 0, "Expected 0 shred failures");
    assert_eq!(shredded, 4, "Expected 4 files shredded");
    assert!(!big_secret.exists(), "Target file must be permanently removed");
    assert!(!vault.exists(), "Nested directory must be removed");

    // Ensure no leftover .rprshred_* temporary names remain
    let leftovers: Vec<_> = fs::read_dir(ws.path())
        .unwrap()
        .filter_map(|e| e.ok())
        .collect();
    assert!(leftovers.is_empty(), "No temp files should remain after shredding: {:?}", leftovers);

    // Partial failure test: 1 valid file + 1 missing path
    let extra = ws.path().join("extra.tmp");
    fs::write(&extra, b"ephemeral secret").unwrap();
    let missing = ws.path().join("nonexistent.dat");
    let (s2, f2) = shred_paths(&[extra.clone(), missing]);
    assert_eq!(s2, 1);
    assert_eq!(f2, 1);
    assert!(!extra.exists());

    println!(
        "[Scenario 13 Secure Shredder] shredded={} files + nested dirs in {}ms | partial error count OK",
        shredded, shred_ms
    );
}

#[test]
fn scenario_14_rzx_fastcdc_dedup_and_benchmark() {
    let ws = TempWorkspace::new("rzx_dedup_bench");
    let src = ws.path().join("repo_versions");
    let empty_dir = src.join("empty_folder");
    fs::create_dir_all(&empty_dir).unwrap();

    // Create deterministic 2 MB incompressible binary + two slightly edited copies (simulates VM/APK/model versions)
    let bin_v1 = src.join("v1_model.bin");
    let bin_v2 = src.join("v2_model.bin");
    let bin_v3 = src.join("sub/v3_model.bin");
    write_incompressible_file(&bin_v1, 2 * 1024 * 1024, 2026);
    let mut v2_bytes = fs::read(&bin_v1).unwrap();
    // Edit 256 bytes near 1 MB mark (FastCDC localizes change to ~1 chunk)
    for b in &mut v2_bytes[1024 * 1024..1024 * 1024 + 256] {
        *b ^= 0xA5;
    }
    fs::write(&bin_v2, &v2_bytes).unwrap();

    fs::create_dir_all(bin_v3.parent().unwrap()).unwrap();
    let mut v3_bytes = v2_bytes.clone();
    // Prepend 4 KB header + tweak tail
    let mut v3_full = vec![0x5Au8; 4096];
    v3_full.append(&mut v3_bytes);
    fs::write(&bin_v3, &v3_full).unwrap();

    // Repeated & slightly edited compressible documents + empty file
    let doc_v1 = src.join("doc_v1.json");
    let doc_v2 = src.join("doc_v2.json");
    let empty_f = src.join("empty.txt");
    write_compressible_file(&doc_v1, 512 * 1024);
    let mut doc2_bytes = fs::read(&doc_v1).unwrap();
    let mid_doc = doc2_bytes.len() / 2;
    doc2_bytes[mid_doc..mid_doc + 16].copy_from_slice(b"EDITED_REVISION!");
    fs::write(&doc_v2, &doc2_bytes).unwrap();
    fs::write(&empty_f, b"").unwrap();

    let raw_total: u64 = [&bin_v1, &bin_v2, &bin_v3, &doc_v1, &doc_v2, &empty_f]
        .iter()
        .map(|p| fs::metadata(p).unwrap().len())
        .sum();

    let h_v1 = sha256_file(&bin_v1);
    let h_v2 = sha256_file(&bin_v2);
    let h_v3 = sha256_file(&bin_v3);
    let h_d1 = sha256_file(&doc_v1);
    let h_d2 = sha256_file(&doc_v2);
    let h_empty = sha256_file(&empty_f);

    // 14a. Compress to .rzx, .zip, and .7z
    let rzx_path = ws.path().join("dedup_bench.rzx");
    let zip_path = ws.path().join("dedup_bench.zip");
    let sz_path = ws.path().join("dedup_bench.7z");

    let t_rzx = Instant::now();
    let rzx_outcome = compress_pro(
        &[src.clone()],
        &rzx_path,
        "rzx",
        CompressionMode::Balanced,
        None,
        0,
        0,
        true,
        None,
    )
    .expect("compress rzx");
    let rzx_ms = t_rzx.elapsed().as_millis();

    let t_zip = Instant::now();
    let (_, zip_size) = compress_files(
        &[src.clone()],
        &zip_path,
        "zip",
        CompressionMode::Balanced,
        None,
        None,
    )
    .expect("compress zip");
    let zip_ms = t_zip.elapsed().as_millis();

    let t_7z = Instant::now();
    let (_, sz_size) = compress_files(
        &[src],
        &sz_path,
        "7z",
        CompressionMode::Balanced,
        None,
        None,
    )
    .expect("compress 7z");
    let sz_ms = t_7z.elapsed().as_millis();

    assert!(rzx_outcome.verified);
    assert!(rzx_outcome.recovery_path.is_none());
    assert_eq!(rzx_outcome.file_count, 6);
    let saved = rzx_outcome
        .dedup_saved_bytes
        .expect("dedupSavedBytes present for rzx");
    assert!(
        saved > 2 * 1024 * 1024,
        "Expected > 2 MB dedup savings across versions, got {}",
        saved
    );
    assert!(
        rzx_outcome.output_size < zip_size / 2,
        "Expected .rzx ({} B) to be < 50% of .zip ({} B)",
        rzx_outcome.output_size,
        zip_size
    );

    // Magic-byte format detection even without .rzx extension
    let magic_copy = ws.path().join("magic_only_archive");
    fs::copy(&rzx_path, &magic_copy).unwrap();
    assert_eq!(ArchiveFormat::detect(&rzx_path), Some(ArchiveFormat::Rzx));
    assert_eq!(ArchiveFormat::detect(&magic_copy), Some(ArchiveFormat::Rzx));

    // 14b. Fast listing via list_rzx & list_archive
    let t_list = Instant::now();
    let rzx_entries = list_rzx(&rzx_path, None).expect("list_rzx");
    let list_ms = t_list.elapsed().as_millis();
    assert_eq!(rzx_entries.iter().filter(|e| !e.is_dir).count(), 6);
    assert!(rzx_entries.iter().any(|e| e.is_dir && e.path.ends_with("empty_folder")));

    let (info, _) = list_archive(&rzx_path, None).expect("list_archive rzx");
    assert_eq!(info.format, "RZX");
    assert_eq!(info.file_count, 6);

    // 14c. Random-access single-file extraction & text preview
    let single_dir = ws.path().join("single_rzx");
    let single_v2 = extract_rzx_single(&rzx_path, "repo_versions/v2_model.bin", &single_dir, None)
        .expect("extract_rzx_single");
    assert_eq!(sha256_file(&single_v2), h_v2);

    let preview = read_rzx_entry_text(&rzx_path, "repo_versions/doc_v2.json", None, 128)
        .expect("read_rzx_entry_text");
    assert_eq!(preview.len(), 128);
    assert!(preview.starts_with("{\"app\":\"RustyZip\""));

    let (search_hits, scanned) = search_in_archives(&[rzx_path.clone()], "v3_model", 50);
    assert_eq!(scanned, 1);
    assert_eq!(search_hits.len(), 1);
    assert_eq!(search_hits[0].entry_path, "repo_versions/sub/v3_model.bin");

    // 14d. Full extraction with 100% SHA-256 verification
    let out_dir = ws.path().join("out_rzx");
    let t_ext = Instant::now();
    let ext = extract_rzx_all(&rzx_path, &out_dir, None, false, true, None, None)
        .expect("extract_rzx_all");
    let ext_ms = t_ext.elapsed().as_millis();
    assert_eq!(ext.extracted_count, 6);
    assert!(!ext.healed);
    assert!(out_dir.join("repo_versions/empty_folder").is_dir());

    assert_eq!(sha256_file(&out_dir.join("repo_versions/v1_model.bin")), h_v1);
    assert_eq!(sha256_file(&out_dir.join("repo_versions/v2_model.bin")), h_v2);
    assert_eq!(sha256_file(&out_dir.join("repo_versions/sub/v3_model.bin")), h_v3);
    assert_eq!(sha256_file(&out_dir.join("repo_versions/doc_v1.json")), h_d1);
    assert_eq!(sha256_file(&out_dir.join("repo_versions/doc_v2.json")), h_d2);
    assert_eq!(sha256_file(&out_dir.join("repo_versions/empty.txt")), h_empty);

    println!(
        "[Scenario 14 RZX Dedup Benchmark] raw={} KB | .rzx={} KB ({}ms, dedup_saved={} KB) vs .zip={} KB ({}ms) vs .7z={} KB ({}ms) | list={}ms | extract={}ms | SHA-256 100% OK",
        raw_total / 1024,
        rzx_outcome.output_size / 1024,
        rzx_ms,
        saved / 1024,
        zip_size / 1024,
        zip_ms,
        sz_size / 1024,
        sz_ms,
        list_ms,
        ext_ms
    );
}

#[test]
fn scenario_15_rzx_aead_zero_metadata_leak_and_self_healing() {
    let ws = TempWorkspace::new("rzx_aead_heal");
    let src = ws.path().join("vault_rzx");
    let secret_txt = src.join("top_secret_launch_codes.txt");
    let secret_json = src.join("confidential_roadmap_2026.json");
    let secret_bin = src.join("private_key_backup.bin");

    write_compressible_file(&secret_txt, 128 * 1024);
    write_compressible_file(&secret_json, 256 * 1024);
    write_incompressible_file(&secret_bin, 1024 * 1024, 9911); // 1 MB

    let h_txt = sha256_file(&secret_txt);
    let h_json = sha256_file(&secret_json);
    let h_bin = sha256_file(&secret_bin);

    let pw = "UltraSecretRzx!2026";
    let rzx_path = ws.path().join("encrypted_healed.rzx");

    // 15a. Cancel flag test: must abort cleanly and delete .rprtmp
    let cancel_path = ws.path().join("cancelled.rzx");
    let cancel_flag = AtomicBool::new(true);
    let cancel_res = create_rzx(
        &[src.clone()],
        &cancel_path,
        CompressionMode::Balanced,
        Some(pw),
        10,
        None,
        Some(&cancel_flag),
    );
    assert!(cancel_res
        .unwrap_err()
        .to_string()
        .contains(CANCELLED_ERR_MARKER));
    assert!(!cancel_path.exists());
    assert!(!ws.path().join("cancelled.rzx.rprtmp").exists());

    // 15b. Compress with Argon2id + XChaCha20Poly1305 + 10% embedded Reed-Solomon
    let outcome = compress_pro(
        &[src],
        &rzx_path,
        "rzx",
        CompressionMode::Balanced,
        Some(pw),
        0,
        10,
        true,
        None,
    )
    .expect("compress encrypted rzx with recovery");
    assert!(outcome.verified);
    assert!(outcome.recovery_path.is_none());
    assert_eq!(outcome.recovery_embedded, Some(true));
    assert_eq!(outcome.file_count, 3);

    // 15c. Zero-Metadata-Leak verification: no plaintext filename or folder name in raw bytes
    let raw_bytes = fs::read(&rzx_path).unwrap();
    assert!(raw_bytes.starts_with(b"RZX\0"));
    assert!(raw_bytes.ends_with(b"RZXE"));
    for leak in [
        b"top_secret_launch_codes".as_slice(),
        b"confidential_roadmap_2026".as_slice(),
        b"private_key_backup".as_slice(),
        b"vault_rzx".as_slice(),
        b"RustyZip".as_slice(),
    ] {
        assert!(
            !contains_subslice(&raw_bytes, leak),
            "Metadata/plaintext leak detected for {:?}",
            String::from_utf8_lossy(leak)
        );
    }

    // 15d. Missing/wrong password rejected with standard password error & skipped in search
    let err_none = list_rzx(&rzx_path, None)
        .expect_err("list without password must fail")
        .to_string();
    assert!(
        err_none.to_lowercase().contains("password"),
        "Expected password prompt trigger error, got: {}",
        err_none
    );

    let err_wrong = list_rzx(&rzx_path, Some("wrong_password"))
        .expect_err("list with wrong password must fail")
        .to_string();
    assert!(
        err_wrong.to_lowercase().contains("password")
            || err_wrong.to_lowercase().contains("dekripsi"),
        "Expected password/decrypt error, got: {}",
        err_wrong
    );

    let (enc_hits, enc_scanned) = search_in_archives(&[rzx_path.clone()], "top_secret", 50);
    assert_eq!(enc_scanned, 0);
    assert!(enc_hits.is_empty());

    // Wrong password with auto_heal=true must NOT report healed and must fail with password error
    let out_wrong = ws.path().join("out_wrong");
    assert!(extract_rzx_all(&rzx_path, &out_wrong, Some("wrong_password"), true, true, None, None).is_err());

    // Correct password lists all 3 encrypted entries cleanly
    let entries_ok = list_rzx(&rzx_path, Some(pw)).expect("list with right password");
    assert_eq!(entries_ok.iter().filter(|e| !e.is_dir).count(), 3);
    assert!(entries_ok.iter().all(|e| e.encrypted));

    // 15e. Deliberately corrupt 8 KB inside the solid block payload!
    {
        let mut f = OpenOptions::new().read(true).write(true).open(&rzx_path).unwrap();
        let corrupt_offset = 64 + 9 + 128; // inside Solid Block 0 payload
        let mut garbage = vec![0u8; 8 * 1024];
        for (i, b) in garbage.iter_mut().enumerate() {
            *b = (i as u8).wrapping_mul(131).wrapping_add(0x3C);
        }
        f.seek(SeekFrom::Start(corrupt_offset)).unwrap();
        f.write_all(&garbage).unwrap();
        f.sync_all().unwrap();
    }

    assert!(test_rzx(&rzx_path, Some(pw)).is_err(), "Corrupted solid block must fail test_rzx");
    let no_heal_dir = ws.path().join("out_no_heal");
    assert!(
        extract_rzx_all(&rzx_path, &no_heal_dir, Some(pw), false, true, None, None).is_err(),
        "auto_heal=false must fail on damaged solid block"
    );

    // 15f. Run extract_rzx_all with auto_heal=true and correct password -> self-heals in-place & restores 100% SHA-256!
    let healed_dir = ws.path().join("out_healed");
    let t_heal = Instant::now();
    let healed_res = extract_rzx_all(&rzx_path, &healed_dir, Some(pw), true, true, None, None)
        .expect("auto_heal=true must repair and extract");
    let heal_ms = t_heal.elapsed().as_millis();

    assert!(healed_res.healed);
    assert_eq!(healed_res.extracted_count, 3);
    assert_eq!(sha256_file(&healed_dir.join("vault_rzx/top_secret_launch_codes.txt")), h_txt);
    assert_eq!(sha256_file(&healed_dir.join("vault_rzx/confidential_roadmap_2026.json")), h_json);
    assert_eq!(sha256_file(&healed_dir.join("vault_rzx/private_key_backup.bin")), h_bin);
    assert_eq!(test_rzx(&rzx_path, Some(pw)).unwrap(), 3);

    // 15g. Corrupt the 64-byte header AND RZXE tail magic -> verify repair_archive backwards RZXR scan heals both!
    {
        let mut f = OpenOptions::new().read(true).write(true).open(&rzx_path).unwrap();
        f.seek(SeekFrom::Start(0)).unwrap();
        f.write_all(&[0xFFu8; 64]).unwrap();
        let flen = f.metadata().unwrap().len();
        f.seek(SeekFrom::Start(flen - 4)).unwrap();
        f.write_all(b"DEAD").unwrap();
        f.sync_all().unwrap();
    }
    let rep = repair_archive(&rzx_path).expect("repair_archive fallback backwards RZXR scan");
    assert!(rep.repaired_shards > 0);
    assert_eq!(test_archive(&rzx_path, Some(pw)).unwrap(), 3);

    println!(
        "[Scenario 15 RZX AEAD + Zero-Leak + Self-Heal] size={} KB | 8KB payload + header/tail healed in {}ms | SHA-256 100% OK",
        outcome.output_size / 1024,
        heal_ms
    );
}

#[test]
fn scenario_16_encrypted_pc_phone_link_protocol_and_security() {
    let ws = TempWorkspace::new("link_protocol");
    let shared_dir = ws.path().join("shared_archives");
    let save_dir = ws.path().join("received_files");
    let client_files = ws.path().join("client_files");
    let outside_dir = ws.path().join("outside_secret");
    let pull_dest = ws.path().join("pulled_from_pc");

    fs::create_dir_all(&shared_dir).unwrap();
    fs::create_dir_all(&save_dir).unwrap();
    fs::create_dir_all(&client_files).unwrap();
    fs::create_dir_all(&outside_dir).unwrap();
    fs::create_dir_all(&pull_dest).unwrap();

    // Prepare a shared .rzx archive on the server side + an outside .rzx archive that MUST NOT be accessible
    let shared_src = ws.path().join("shared_src");
    let shared_doc = shared_src.join("notes/project_plan.txt");
    let shared_bin = shared_src.join("assets/firmware.bin");
    write_compressible_file(&shared_doc, 128 * 1024);
    write_incompressible_file(&shared_bin, 512 * 1024, 2027);
    let h_shared_doc = sha256_file(&shared_doc);
    let h_shared_bin = sha256_file(&shared_bin);

    let shared_rzx = shared_dir.join("pc_backup.rzx");
    create_rzx(
        &[shared_src],
        &shared_rzx,
        CompressionMode::FastSmart,
        None,
        0,
        None,
        None,
    )
    .expect("create shared rzx");

    let outside_src = ws.path().join("outside_src/private.txt");
    write_compressible_file(&outside_src, 16 * 1024);
    let outside_rzx = outside_dir.join("private_outside.rzx");
    create_rzx(
        &[outside_src],
        &outside_rzx,
        CompressionMode::Balanced,
        None,
        0,
        None,
        None,
    )
    .expect("create outside rzx");

    // 16a. Start real LinkServer on loopback with ephemeral port 0
    let events: Arc<Mutex<Vec<LinkEvent>>> = Arc::new(Mutex::new(Vec::new()));
    let events_cb = Arc::clone(&events);
    let config = LinkConfig {
        device_name: "TestPC-Desktop".to_string(),
        save_dir: save_dir.to_string_lossy().to_string(),
        shared_archive_dirs: vec![shared_dir.to_string_lossy().to_string()],
        auto_accept: true,
        auto_pack_rzx: true,
        allow_lan: true,
        allow_usb: true,
        allow_p2p: false,
        allow_full_browse: false,
        allow_remote_delete: false,
        pin: "482913".to_string(),
        secret_hex: String::new(), // auto-generate 32-byte secret
    };

    let server = LinkServer::start(
        config,
        0,
        Some(Arc::new(move |ev| {
            events_cb.lock().unwrap().push(ev);
        })),
    )
    .expect("start LinkServer");

    let port = server.local_port();
    assert!(port > 0);
    let info = server.pairing_info();
    assert_eq!(info.version, 1);
    assert_eq!(info.pin, "482913");
    assert_eq!(info.secret_hex.len(), 64);
    assert_eq!(
        info.usb_addr,
        format!("127.0.0.1:{}", rpr_core::link::DEFAULT_USB_REVERSE_PORT)
    );

    let _lan_ips = get_local_lan_ips();
    let addr = format!("127.0.0.1:{}", port);

    // Resolve route prefers USB over unreachable LAN IP
    let best = resolve_best_route(
        &["192.0.2.254:47821".to_string()],
        Some(&addr),
        true,
        true,
    )
    .expect("resolve_best_route should find loopback usb");
    assert_eq!(best.0, addr);
    assert_eq!(best.1, "usb");

    // 16b. Wrong PIN fails, valid PIN succeeds (and wrong secret fails)
    assert!(
        pair_with_peer(&addr, "000000", &info.secret_hex, "phone-1", "Pixel Test").is_err(),
        "Wrong PIN must be rejected"
    );
    let wrong_secret = "00".repeat(32);
    assert!(
        pair_with_peer(&addr, "482913", &wrong_secret, "phone-1", "Pixel Test").is_err(),
        "Wrong secret_hex must fail AEAD authentication"
    );

    let paired_peer = pair_with_peer(&addr, "482913", &info.secret_hex, "phone-1", "Pixel Test")
        .expect("valid PIN pairing must succeed");
    assert_eq!(paired_peer.device_id, info.device_id);
    assert_eq!(paired_peer.device_name, "TestPC-Desktop");

    // Verify Ping
    let ping = ping_peer(&addr, &info.secret_hex).expect("ping_peer");
    assert_eq!(ping["ok"], serde_json::json!(true));
    assert_eq!(ping["deviceName"], serde_json::json!("TestPC-Desktop"));
    assert_eq!(ping["sharedArchiveCount"], serde_json::json!(1));

    // 16c. Send single file AND verify collision avoidance + 100% SHA-256
    let single_file = client_files.join("camera_shot.bin");
    write_incompressible_file(&single_file, 320 * 1024, 5150);
    let h_single = sha256_file(&single_file);

    let single_progress_hits = std::sync::atomic::AtomicUsize::new(0);
    let progress_cb = |_cur: u64, _tot: u64, _name: &str| {
        single_progress_hits.fetch_add(1, std::sync::atomic::Ordering::Relaxed);
    };

    let t_send = Instant::now();
    let tx_single = send_files_to_peer(
        &addr,
        &info.secret_hex,
        "Pixel Test",
        &[single_file.to_string_lossy().to_string()],
        false,
        "usb",
        Some(&progress_cb),
        None,
    )
    .expect("send single file");
    assert_eq!(tx_single.len(), 1);
    assert_eq!(tx_single[0].status, "completed");
    assert!(single_progress_hits.load(std::sync::atomic::Ordering::Relaxed) >= 1);

    let recv_single = save_dir.join("camera_shot.bin");
    assert!(recv_single.exists());
    assert_eq!(sha256_file(&recv_single), h_single);

    // Send same file again -> collision avoidance creates "camera_shot (1).bin"
    let _ = send_files_to_peer(
        &addr,
        &info.secret_hex,
        "Pixel Test",
        &[single_file.to_string_lossy().to_string()],
        false,
        "usb",
        None,
        None,
    )
    .expect("send duplicate filename");
    let recv_dup = save_dir.join("camera_shot (1).bin");
    assert!(recv_dup.exists(), "Duplicate filename should use (1) suffix");
    assert_eq!(sha256_file(&recv_dup), h_single);

    // 16d. Multi-file send with auto_pack_rzx = true -> verify received .rzx unpacks 100% SHA-256
    let multi_a = client_files.join("notes.txt");
    let multi_b = client_files.join("clip.mp4");
    write_compressible_file(&multi_a, 96 * 1024);
    write_incompressible_file(&multi_b, 256 * 1024, 8080);
    let h_multi_a = sha256_file(&multi_a);
    let h_multi_b = sha256_file(&multi_b);

    let tx_multi = send_files_to_peer(
        &addr,
        &info.secret_hex,
        "Pixel Test",
        &[
            multi_a.to_string_lossy().to_string(),
            multi_b.to_string_lossy().to_string(),
        ],
        true,
        "lan",
        None,
        None,
    )
    .expect("send multi-file auto-packed rzx");
    let send_ms = t_send.elapsed().as_millis();

    assert_eq!(tx_multi.len(), 1);
    assert!(tx_multi[0].file_name.ends_with(".rzx"));
    let received_rzx_path = PathBuf::from(tx_multi[0].saved_path.as_ref().expect("saved path"));
    assert!(received_rzx_path.exists());

    let unpacked_multi_dir = ws.path().join("unpacked_multi");
    extract_rzx_all(&received_rzx_path, &unpacked_multi_dir, None, false, true, None, None)
        .expect("extract received auto-packed rzx");
    assert_eq!(sha256_file(&unpacked_multi_dir.join("notes.txt")), h_multi_a);
    assert_eq!(sha256_file(&unpacked_multi_dir.join("clip.mp4")), h_multi_b);

    // 16e. list_remote_archives, peek_remote_archive, and pull_remote_entry
    let remote_archives = list_remote_archives(&addr, &info.secret_hex).expect("list_remote_archives");
    assert_eq!(remote_archives.len(), 1);
    assert_eq!(remote_archives[0].name, "pc_backup.rzx");
    assert_eq!(remote_archives[0].format, "RZX");

    let entries = peek_remote_archive(&addr, &info.secret_hex, &remote_archives[0].path, None)
        .expect("peek_remote_archive");
    assert_eq!(entries.iter().filter(|e| !e.is_dir).count(), 2);
    assert!(entries.iter().any(|e| e.path == "shared_src/assets/firmware.bin"));
    assert!(entries.iter().any(|e| e.path == "shared_src/notes/project_plan.txt"));

    let pulled_bin = pull_remote_entry(
        &addr,
        &info.secret_hex,
        &remote_archives[0].path,
        "shared_src/assets/firmware.bin",
        &pull_dest.to_string_lossy(),
        None,
    )
    .expect("pull_remote_entry firmware.bin");
    assert_eq!(sha256_file(Path::new(&pulled_bin)), h_shared_bin);

    let pulled_doc = pull_remote_entry(
        &addr,
        &info.secret_hex,
        &remote_archives[0].path,
        "shared_src/notes/project_plan.txt",
        &pull_dest.to_string_lossy(),
        None,
    )
    .expect("pull_remote_entry project_plan.txt");
    assert_eq!(sha256_file(Path::new(&pulled_doc)), h_shared_doc);

    // 16f. Path security: peek & pull outside shared_archive_dirs MUST be rejected!
    assert!(
        peek_remote_archive(&addr, &info.secret_hex, &outside_rzx.to_string_lossy(), None).is_err(),
        "peek_remote_archive outside shared_archive_dirs MUST be rejected"
    );
    let traversal_path = shared_dir
        .join("..")
        .join("outside_secret")
        .join("private_outside.rzx");
    assert!(
        peek_remote_archive(&addr, &info.secret_hex, &traversal_path.to_string_lossy(), None).is_err(),
        "peek_remote_archive with .. path traversal MUST be rejected"
    );
    assert!(
        pull_remote_entry(
            &addr,
            &info.secret_hex,
            &outside_rzx.to_string_lossy(),
            "outside_src/private.txt",
            &pull_dest.to_string_lossy(),
            None,
        )
        .is_err(),
        "pull_remote_entry outside shared_archive_dirs MUST be rejected"
    );

    // 16f2. Restricted mode (allow_full_browse = false): drives return shared_archive_dirs only, outside dir & delete blocked
    let restricted_drives = list_remote_drives(&addr, &info.secret_hex)
        .expect("list_remote_drives restricted");
    assert_eq!(restricted_drives.len(), 1);
    assert_eq!(restricted_drives[0].kind, "shortcut");

    let shared_entries = list_remote_dir(&addr, &info.secret_hex, &shared_dir.to_string_lossy())
        .expect("list_remote_dir inside shared_dir");
    assert!(shared_entries
        .iter()
        .any(|e| e.name == "pc_backup.rzx" && e.is_archive && !e.is_dir));
    assert!(
        list_remote_dir(&addr, &info.secret_hex, &outside_dir.to_string_lossy()).is_err(),
        "list_remote_dir outside shared_archive_dirs MUST be rejected when allow_full_browse = false"
    );
    assert!(
        send_files_to_peer_dir(
            &addr,
            &info.secret_hex,
            "Pixel Test",
            &[single_file.to_string_lossy().to_string()],
            false,
            "usb",
            Some(&outside_dir.to_string_lossy()),
            None,
            None,
        )
        .is_err(),
        "upload to dest_dir outside shared_archive_dirs MUST be rejected when allow_full_browse = false"
    );

    // 16f3. Full browse mode (allow_full_browse = true, allow_remote_delete = false)
    let mut full_cfg = LinkConfig {
        device_name: "TestPC-Desktop".to_string(),
        save_dir: save_dir.to_string_lossy().to_string(),
        shared_archive_dirs: vec![shared_dir.to_string_lossy().to_string()],
        auto_accept: true,
        auto_pack_rzx: true,
        allow_lan: true,
        allow_usb: true,
        allow_p2p: false,
        allow_full_browse: true,
        allow_remote_delete: false,
        pin: "482913".to_string(),
        secret_hex: info.secret_hex.clone(),
    };
    server.update_config(full_cfg.clone());

    let full_drives = list_remote_drives(&addr, &info.secret_hex)
        .expect("list_remote_drives full browse");
    assert!(
        full_drives.iter().any(|d| d.kind == "drive"),
        "Expected at least one drive in full browse mode, got {:?}",
        full_drives
    );

    // list_remote_dir sorts directories first then case-insensitive alphabetical, marks archives
    let ws_entries = list_remote_dir(&addr, &info.secret_hex, &ws.path().to_string_lossy())
        .expect("list_remote_dir workspace");
    let first_file_idx = ws_entries
        .iter()
        .position(|e| !e.is_dir)
        .unwrap_or(ws_entries.len());
    assert!(
        ws_entries[..first_file_idx].iter().all(|e| e.is_dir),
        "Directories must be sorted before files"
    );
    assert!(
        ws_entries[first_file_idx..].iter().all(|e| !e.is_dir),
        "Files must appear after directories"
    );

    // Peek outside archive now succeeds when allow_full_browse = true
    let outside_entries = peek_remote_archive(&addr, &info.secret_hex, &outside_rzx.to_string_lossy(), None)
        .expect("peek_remote_archive should succeed when allow_full_browse = true");
    assert_eq!(outside_entries.iter().filter(|e| !e.is_dir).count(), 1);

    // download_remote_file with progress & 100% SHA-256 verification
    let dl_src = outside_dir.join("large_download.bin");
    write_incompressible_file(&dl_src, 1200 * 1024, 9090); // > 2 x 512KB chunks
    let h_dl_src = sha256_file(&dl_src);
    let dl_progress_hits = std::sync::atomic::AtomicUsize::new(0);
    let dl_cb = |_cur: u64, _tot: u64, _name: &str| {
        dl_progress_hits.fetch_add(1, std::sync::atomic::Ordering::Relaxed);
    };
    let downloaded_path = download_remote_file(
        &addr,
        &info.secret_hex,
        &dl_src.to_string_lossy(),
        &pull_dest.to_string_lossy(),
        Some(&dl_cb),
        None,
    )
    .expect("download_remote_file");
    assert!(dl_progress_hits.load(std::sync::atomic::Ordering::Relaxed) >= 2);
    assert_eq!(sha256_file(Path::new(&downloaded_path)), h_dl_src);

    // Upload directly into a browsed custom dest_dir
    let custom_dest = ws.path().join("custom_upload_dir");
    fs::create_dir_all(&custom_dest).unwrap();
    let tx_custom = send_files_to_peer_dir(
        &addr,
        &info.secret_hex,
        "Pixel Test",
        &[single_file.to_string_lossy().to_string()],
        false,
        "usb",
        Some(&custom_dest.to_string_lossy()),
        None,
        None,
    )
    .expect("upload to specific dest_dir");
    assert_eq!(tx_custom.len(), 1);
    let custom_uploaded = custom_dest.join("camera_shot.bin");
    assert!(custom_uploaded.exists());
    assert_eq!(sha256_file(&custom_uploaded), h_single);

    // remote_mkdir + clean name validation
    assert!(remote_mkdir(&addr, &info.secret_hex, &custom_dest.to_string_lossy(), "../bad").is_err());
    assert!(remote_mkdir(&addr, &info.secret_hex, &custom_dest.to_string_lossy(), "a/b").is_err());
    let created_dir_str = remote_mkdir(
        &addr,
        &info.secret_hex,
        &custom_dest.to_string_lossy(),
        "new_folder",
    )
    .expect("remote_mkdir");
    assert!(Path::new(&created_dir_str).is_dir());

    // remote_rename + clean name validation
    assert!(remote_rename(&addr, &info.secret_hex, &created_dir_str, "bad\\name").is_err());
    let renamed_dir_str = remote_rename(&addr, &info.secret_hex, &created_dir_str, "renamed_folder")
        .expect("remote_rename");
    assert!(!Path::new(&created_dir_str).exists());
    assert!(Path::new(&renamed_dir_str).is_dir());

    // remote_compress (.rzx) with auto_verify = true on PC
    let compressed_out = custom_dest.join("pc_made.rzx");
    let compressed_res = remote_compress(
        &addr,
        &info.secret_hex,
        &[custom_uploaded.to_string_lossy().to_string()],
        &compressed_out.to_string_lossy(),
        "rzx",
        1,
    )
    .expect("remote_compress rzx");
    assert!(Path::new(&compressed_res).is_file());
    assert_eq!(test_rzx(Path::new(&compressed_res), None).expect("test remote compressed rzx"), 1);

    // remote_delete MUST be rejected when allow_remote_delete = false
    assert!(
        remote_delete(&addr, &info.secret_hex, &compressed_res).is_err(),
        "remote_delete MUST fail when allow_remote_delete = false"
    );
    assert!(Path::new(&compressed_res).exists());

    // Enable allow_remote_delete = true: root drive ALWAYS rejected, normal file & folder succeed
    full_cfg.allow_remote_delete = true;
    server.update_config(full_cfg);

    let root_path = if cfg!(windows) { r"C:\" } else { "/" };
    assert!(
        remote_delete(&addr, &info.secret_hex, root_path).is_err(),
        "remote_delete on root drive MUST ALWAYS be rejected"
    );
    let _ = remote_delete(&addr, &info.secret_hex, &compressed_res)
        .expect("remote_delete file when allow_remote_delete = true");
    assert!(!Path::new(&compressed_res).exists());
    let _ = remote_delete(&addr, &info.secret_hex, &renamed_dir_str)
        .expect("remote_delete folder when allow_remote_delete = true");
    assert!(!Path::new(&renamed_dir_str).exists());

    // Verify cancel flag aborts download_remote_file immediately
    let dl_cancel = AtomicBool::new(true);
    let dl_cancel_err = download_remote_file(
        &addr,
        &info.secret_hex,
        &dl_src.to_string_lossy(),
        &pull_dest.to_string_lossy(),
        None,
        Some(&dl_cancel),
    )
    .expect_err("cancelled download must fail");
    assert!(dl_cancel_err.to_string().contains(CANCELLED_ERR_MARKER));

    // Verify LinkServer status snapshot & LinkEvent::TransferCompleted
    let snap = server.status();
    assert!(snap.running);
    assert_eq!(snap.trusted_peers.len(), 1);
    assert!(snap.transfers.iter().filter(|t| t.status == "completed").count() >= 3);

    {
        let evs = events.lock().unwrap();
        let completed_cnt = evs
            .iter()
            .filter(|e| matches!(e, LinkEvent::TransferCompleted(_)))
            .count();
        assert!(completed_cnt >= 3, "Expected LinkEvent::TransferCompleted events");
    }

    // 16g. Stop server cleanly
    server.stop();
    let snap_after = server.status();
    assert!(!snap_after.running);
    assert!(
        ping_peer(&addr, &info.secret_hex).is_err(),
        "Stopped server must reject new connections"
    );

    println!(
        "[Scenario 16 Link Protocol] port={} | single+dup+autoRZX+peek+pull SHA-256 100% OK | path security & clean stop OK ({}ms)",
        port, send_ms
    );
}

#[test]
fn scenario_17_rzx_edit_selective_extract_and_convert() {
    let ws = TempWorkspace::new("rzx_edit_sel_convert");

    // 17a. modify_rzx: create encrypted .rzx with recovery -> add, rename, delete file + folder
    let rzx_src = ws.path().join("rzx_bundle");
    let f_keep = rzx_src.join("keep.txt");
    let f_rename = rzx_src.join("old_config.json");
    let f_del_file = rzx_src.join("remove_me.bin");
    let f_del_dir_a = rzx_src.join("stale_dir/a.txt");
    let f_del_dir_b = rzx_src.join("stale_dir/sub/b.bin");

    write_compressible_file(&f_keep, 128 * 1024);
    write_compressible_file(&f_rename, 64 * 1024);
    write_incompressible_file(&f_del_file, 96 * 1024, 1701);
    write_compressible_file(&f_del_dir_a, 32 * 1024);
    write_incompressible_file(&f_del_dir_b, 48 * 1024, 1702);

    let f_add_file = ws.path().join("new_payload.dat");
    let f_add_dir_file = ws.path().join("extra_dir/notes.md");
    write_incompressible_file(&f_add_file, 160 * 1024, 1703);
    write_compressible_file(&f_add_dir_file, 24 * 1024);

    let h_keep = sha256_file(&f_keep);
    let h_rename = sha256_file(&f_rename);
    let h_add_file = sha256_file(&f_add_file);
    let h_add_dir_file = sha256_file(&f_add_dir_file);

    let rzx_pw = "RzxEditSecret!17";
    let editable_rzx = ws.path().join("editable.rzx");
    let orig_rzx = compress_pro(
        &[rzx_src],
        &editable_rzx,
        "rzx",
        CompressionMode::Balanced,
        Some(rzx_pw),
        0,
        5,
        true,
        None,
    )
    .expect("create editable rzx");
    assert_eq!(orig_rzx.file_count, 5);
    assert_eq!(orig_rzx.recovery_embedded, Some(true));

    // Wrong password must fail without modifying archive
    assert!(modify_rzx(
        &editable_rzx,
        &[f_add_file.to_string_lossy().to_string()],
        &[],
        &[],
        Some("WrongPass"),
        None,
    )
    .is_err());

    let summary = modify_rzx(
        &editable_rzx,
        &[
            f_add_file.to_string_lossy().to_string(),
            ws.path().join("extra_dir").to_string_lossy().to_string(),
        ],
        &[
            "rzx_bundle/remove_me.bin".to_string(),
            "rzx_bundle/stale_dir/".to_string(),
        ],
        &[(
            "rzx_bundle/old_config.json".to_string(),
            "rzx_bundle/renamed/config.json".to_string(),
        )],
        Some(rzx_pw),
        None,
    )
    .expect("modify_rzx");
    assert!(
        summary.contains("4 files"),
        "Expected summary to report 4 files, got: {}",
        summary
    );

    assert_eq!(test_rzx(&editable_rzx, Some(rzx_pw)).expect("test modified rzx"), 4);
    let (info, entries) = list_archive(&editable_rzx, Some(rzx_pw)).expect("list modified rzx");
    assert!(info.encrypted);
    assert_eq!(info.file_count, 4);
    let entry_paths: Vec<&str> = entries.iter().map(|e| e.path.as_str()).collect();
    assert!(entry_paths.contains(&"rzx_bundle/keep.txt"));
    assert!(entry_paths.contains(&"rzx_bundle/renamed/config.json"));
    assert!(entry_paths.contains(&"new_payload.dat"));
    assert!(entry_paths.contains(&"extra_dir/notes.md"));
    assert!(!entry_paths.contains(&"rzx_bundle/old_config.json"));
    assert!(!entry_paths.contains(&"rzx_bundle/remove_me.bin"));
    assert!(!entry_paths.iter().any(|p| p.contains("stale_dir")));

    // Embedded recovery trailer must still be intact after modify_rzx
    let rep_stats = repair_archive(&editable_rzx).expect("check preserved RZXR recovery");
    assert_eq!(rep_stats.repaired_shards, 0);
    assert!(rep_stats.total_stripes >= 1);

    let out_mod_rzx = ws.path().join("out_mod_rzx");
    let ext_mod = extract_rzx_all(&editable_rzx, &out_mod_rzx, Some(rzx_pw), false, true, None, None)
        .expect("extract modified rzx");
    assert_eq!(ext_mod.extracted_count, 4);
    assert_eq!(sha256_file(&out_mod_rzx.join("rzx_bundle/keep.txt")), h_keep);
    assert_eq!(
        sha256_file(&out_mod_rzx.join("rzx_bundle/renamed/config.json")),
        h_rename
    );
    assert_eq!(sha256_file(&out_mod_rzx.join("new_payload.dat")), h_add_file);
    assert_eq!(
        sha256_file(&out_mod_rzx.join("extra_dir/notes.md")),
        h_add_dir_file
    );

    // Unified modify_archive also works on .rzx
    let mut rzx_rename_map = HashMap::new();
    rzx_rename_map.insert("new_payload.dat".to_string(), "moved_payload.dat".to_string());
    let mod_cnt = modify_archive(&editable_rzx, &[], &[], &rzx_rename_map, Some(rzx_pw))
        .expect("modify_archive on rzx");
    assert_eq!(mod_cnt, 1);

    // 17b. extract_selected_entries: extract 2 specific entries -> verify only those 2 exist with exact SHA-256
    let sel_dir = ws.path().join("selected_only");
    let extracted_sel = extract_selected_entries(
        &editable_rzx,
        &[
            "rzx_bundle/keep.txt".to_string(),
            "moved_payload.dat".to_string(),
        ],
        &sel_dir,
        Some(rzx_pw),
        true,
    )
    .expect("extract_selected_entries");
    assert_eq!(extracted_sel.len(), 2);
    assert_eq!(sha256_file(&sel_dir.join("rzx_bundle/keep.txt")), h_keep);
    assert_eq!(sha256_file(&sel_dir.join("moved_payload.dat")), h_add_file);
    assert!(!sel_dir.join("rzx_bundle/renamed/config.json").exists());
    assert!(!sel_dir.join("extra_dir/notes.md").exists());

    // overwrite=false skips existing selected file
    fs::write(sel_dir.join("moved_payload.dat"), b"DO_NOT_TOUCH").unwrap();
    let sel_no_ovr = extract_selected_entries(
        &editable_rzx,
        &["moved_payload.dat".to_string()],
        &sel_dir,
        Some(rzx_pw),
        false,
    )
    .expect("extract_selected_entries overwrite=false");
    assert!(sel_no_ovr.is_empty());
    assert_eq!(
        fs::read(sel_dir.join("moved_payload.dat")).unwrap(),
        b"DO_NOT_TOUCH"
    );

    // Folder prefix selective extraction from ZIP
    let sel_zip_src = ws.path().join("sel_zip_src");
    let zf1 = sel_zip_src.join("docs/one.txt");
    let zf2 = sel_zip_src.join("docs/sub/two.txt");
    let zf3 = sel_zip_src.join("other/three.bin");
    write_compressible_file(&zf1, 16 * 1024);
    write_compressible_file(&zf2, 16 * 1024);
    write_incompressible_file(&zf3, 32 * 1024, 1704);
    let h_zf1 = sha256_file(&zf1);
    let h_zf2 = sha256_file(&zf2);
    let h_zf3 = sha256_file(&zf3);

    let src_zip = ws.path().join("convert_start.zip");
    compress_files(
        &[sel_zip_src],
        &src_zip,
        "zip",
        CompressionMode::FastSmart,
        None,
        None,
    )
    .expect("create convert_start.zip");

    let sel_zip_dir = ws.path().join("selected_zip_folder");
    let sel_zip_res = extract_selected_entries(
        &src_zip,
        &["sel_zip_src/docs/".to_string()],
        &sel_zip_dir,
        None,
        true,
    )
    .expect("extract_selected_entries folder prefix from zip");
    assert_eq!(sel_zip_res.len(), 2);
    assert_eq!(sha256_file(&sel_zip_dir.join("sel_zip_src/docs/one.txt")), h_zf1);
    assert_eq!(
        sha256_file(&sel_zip_dir.join("sel_zip_src/docs/sub/two.txt")),
        h_zf2
    );
    assert!(!sel_zip_dir.join("sel_zip_src/other/three.bin").exists());

    // 17c. convert_archive: .zip -> .rzx -> .7z -> .zip (with delete_source_after_verify=true on a copy)
    let conv_rzx = ws.path().join("converted.rzx");
    let conv_7z = ws.path().join("converted.7z");
    let conv_7z_copy = ws.path().join("converted_copy.7z");
    let conv_zip = ws.path().join("converted_final.zip");

    let progress_hits = std::sync::atomic::AtomicUsize::new(0);
    let conv_cb = |_cur: u64, _tot: u64, _name: &str| {
        progress_hits.fetch_add(1, std::sync::atomic::Ordering::Relaxed);
    };

    let t_conv = Instant::now();
    let r_zip_to_rzx = convert_archive(
        &src_zip,
        &conv_rzx,
        "rzx",
        CompressionMode::Balanced,
        None,
        Some("Step1Pass"),
        5,
        false,
        Some(&conv_cb),
        None,
    )
    .expect("convert .zip -> .rzx");
    assert!(r_zip_to_rzx.ok && !r_zip_to_rzx.cancelled && r_zip_to_rzx.verified);
    assert_eq!(r_zip_to_rzx.file_count, Some(3));
    assert_eq!(r_zip_to_rzx.recovery_embedded, Some(true));
    assert!(src_zip.exists(), "Source must remain when delete_source_after_verify=false");
    assert!(progress_hits.load(std::sync::atomic::Ordering::Relaxed) >= 2);

    let r_rzx_to_7z = convert_archive(
        &conv_rzx,
        &conv_7z,
        "7z",
        CompressionMode::Balanced,
        Some("Step1Pass"),
        Some("Step2Pass"),
        0,
        false,
        None,
        None,
    )
    .expect("convert .rzx -> .7z");
    assert!(r_rzx_to_7z.ok && !r_rzx_to_7z.cancelled && r_rzx_to_7z.verified);
    assert_eq!(r_rzx_to_7z.file_count, Some(3));

    fs::copy(&conv_7z, &conv_7z_copy).unwrap();
    assert!(conv_7z_copy.exists());
    let r_7z_to_zip = convert_archive(
        &conv_7z_copy,
        &conv_zip,
        "zip",
        CompressionMode::FastSmart,
        Some("Step2Pass"),
        None,
        0,
        true,
        None,
        None,
    )
    .expect("convert .7z -> .zip with delete_source_after_verify=true");
    let conv_ms = t_conv.elapsed().as_millis();
    assert!(r_7z_to_zip.ok && !r_7z_to_zip.cancelled && r_7z_to_zip.verified);
    assert_eq!(r_7z_to_zip.file_count, Some(3));
    assert!(
        !conv_7z_copy.exists(),
        "Source copy must be deleted after verified conversion"
    );

    let final_out = ws.path().join("final_converted_out");
    extract_all(&conv_zip, &final_out, None, None).expect("extract final converted zip");
    assert_eq!(sha256_file(&final_out.join("sel_zip_src/docs/one.txt")), h_zf1);
    assert_eq!(sha256_file(&final_out.join("sel_zip_src/docs/sub/two.txt")), h_zf2);
    assert_eq!(sha256_file(&final_out.join("sel_zip_src/other/three.bin")), h_zf3);

    // Cancelled conversion leaves source untouched and creates no output
    let cancel_dest = ws.path().join("cancelled_conv.rzx");
    let cancel_flag = AtomicBool::new(true);
    let r_cancel = convert_archive(
        &conv_zip,
        &cancel_dest,
        "rzx",
        CompressionMode::FastSmart,
        None,
        None,
        0,
        true,
        None,
        Some(&cancel_flag),
    )
    .expect("cancelled convert returns cancelled response");
    assert!(!r_cancel.ok && r_cancel.cancelled);
    assert!(!cancel_dest.exists());
    assert!(conv_zip.exists(), "Cancelled conversion must NOT delete source");

    println!(
        "[Scenario 17 Edit/Select/Convert] modify_rzx + extract_selected + zip->rzx->7z->zip SHA-256 100% OK ({}ms)",
        conv_ms
    );
}

#[test]
fn scenario_18_universal_document_reader() {
    let ws = TempWorkspace::new("doc_reader");

    // 18a. Build minimal valid .docx with headings, bullets, paragraph, entities, and table
    let docx_path = ws.path().join("report.docx");
    {
        let file = File::create(&docx_path).expect("create docx");
        let mut zw = zip::ZipWriter::new(file);
        let opts = zip::write::SimpleFileOptions::default();

        zw.start_file("[Content_Types].xml", opts).unwrap();
        zw.write_all(
            br#"<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
  <Default Extension="xml" ContentType="application/xml"/>
</Types>"#,
        )
        .unwrap();

        zw.start_file("word/document.xml", opts).unwrap();
        zw.write_all(
            br#"<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
  <w:body>
    <w:p>
      <w:pPr><w:pStyle w:val="Heading1"/></w:pPr>
      <w:r><w:t>RustyZip Q4 Report &amp; Plan</w:t></w:r>
    </w:p>
    <w:p>
      <w:pPr><w:pStyle w:val="Heading2"/></w:pPr>
      <w:r><w:t>Highlights</w:t></w:r>
    </w:p>
    <w:p>
      <w:r><w:t>Zero C dependencies &lt;fast&gt; &#x2713;</w:t></w:r>
    </w:p>
    <w:p>
      <w:pPr><w:numPr><w:ilvl w:val="0"/><w:numId w:val="1"/></w:numPr></w:pPr>
      <w:r><w:t>Pure-Rust DOCX parser</w:t></w:r>
    </w:p>
    <w:tbl>
      <w:tr>
        <w:tc><w:p><w:r><w:t>Metric</w:t></w:r></w:p></w:tc>
        <w:tc><w:p><w:r><w:t>Value</w:t></w:r></w:p></w:tc>
      </w:tr>
      <w:tr>
        <w:tc><w:p><w:r><w:t>Throughput</w:t></w:r></w:p></w:tc>
        <w:tc><w:p><w:r><w:t>450 MB/s</w:t></w:r></w:p></w:tc>
      </w:tr>
    </w:tbl>
    <w:p>
      <w:pPr><w:pStyle w:val="Heading3"/></w:pPr>
      <w:r><w:t>Appendix</w:t></w:r>
    </w:p>
  </w:body>
</w:document>"#,
        )
        .unwrap();
        zw.finish().unwrap();
    }

    // 18b. Build minimal valid .pptx with slides out of lexical order (slide1, slide2, slide10)
    let pptx_path = ws.path().join("deck.pptx");
    {
        let file = File::create(&pptx_path).expect("create pptx");
        let mut zw = zip::ZipWriter::new(file);
        let opts = zip::write::SimpleFileOptions::default();

        zw.start_file("ppt/slides/slide10.xml", opts).unwrap();
        zw.write_all(
            br#"<?xml version="1.0" encoding="UTF-8"?>
<p:sld xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main"
       xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main">
  <p:cSld><p:spTree><p:sp><p:txBody>
    <a:p><a:r><a:t>Summary Slide</a:t></a:r></a:p>
    <a:p><a:r><a:t>Sorted numerically after slide 2</a:t></a:r></a:p>
  </p:txBody></p:sp></p:spTree></p:cSld>
</p:sld>"#,
        )
        .unwrap();

        zw.start_file("ppt/slides/slide1.xml", opts).unwrap();
        zw.write_all(
            br#"<?xml version="1.0" encoding="UTF-8"?>
<p:sld xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main"
       xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main">
  <p:cSld><p:spTree><p:sp><p:txBody>
    <a:p><a:r><a:t>Welcome &amp; Vision</a:t></a:r></a:p>
    <a:p><a:r><a:t>Built with </a:t></a:r><a:r><a:t>Rust</a:t></a:r></a:p>
    <a:p><a:r><a:t>Cross-platform core</a:t></a:r></a:p>
  </p:txBody></p:sp></p:spTree></p:cSld>
</p:sld>"#,
        )
        .unwrap();

        zw.start_file("ppt/slides/slide2.xml", opts).unwrap();
        zw.write_all(
            br#"<?xml version="1.0" encoding="UTF-8"?>
<p:sld xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main"
       xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main">
  <p:cSld><p:spTree><p:sp><p:txBody>
    <a:p><a:r><a:t>Architecture</a:t></a:r></a:p>
    <a:p><a:r><a:t>RZX + Calamine</a:t></a:r></a:p>
  </p:txBody></p:sp></p:spTree></p:cSld>
</p:sld>"#,
        )
        .unwrap();
        zw.finish().unwrap();
    }

    // 18c. Build RFC-4180 CSV with UTF-8 BOM, quoted commas, escaped quotes, and multiline cell
    let csv_path = ws.path().join("metrics.csv");
    fs::write(
        &csv_path,
        "\u{feff}Name,Notes,Score\r\n\"Alpha, Inc.\",\"Says \"\"hi\"\"\nline2\",99\r\nBeta,Plain,42\r\n\r\n",
    )
    .expect("create csv");

    // 18d. Markdown + text sanity check
    let md_path = ws.path().join("notes.md");
    fs::write(&md_path, "# Hello\n\nBody text\n").expect("create md");

    assert!(is_supported_document(&docx_path));
    assert!(is_supported_document(&pptx_path));
    assert!(is_supported_document(&csv_path));
    assert!(is_supported_document(&md_path));
    assert!(is_supported_document(Path::new("book.xlsx")));
    assert!(!is_supported_document(Path::new("photo.png")));

    let verify_docx = |doc: &rpr_core::doc_reader::DocumentContent| {
        assert!(doc.ok);
        assert_eq!(doc.kind, "docx");
        assert_eq!(doc.title, "RustyZip Q4 Report & Plan");
        assert_eq!(doc.blocks.len(), 6);
        assert_eq!(doc.blocks[0].kind, "h1");
        assert_eq!(doc.blocks[0].text.as_deref(), Some("RustyZip Q4 Report & Plan"));
        assert_eq!(doc.blocks[1].kind, "h2");
        assert_eq!(doc.blocks[2].kind, "p");
        assert_eq!(
            doc.blocks[2].text.as_deref(),
            Some("Zero C dependencies <fast> ✓")
        );
        assert_eq!(doc.blocks[3].kind, "bullet");
        assert_eq!(doc.blocks[3].text.as_deref(), Some("Pure-Rust DOCX parser"));
        assert_eq!(doc.blocks[4].kind, "table");
        assert_eq!(
            doc.blocks[4].rows.as_ref().unwrap(),
            &vec![
                vec!["Metric".to_string(), "Value".to_string()],
                vec!["Throughput".to_string(), "450 MB/s".to_string()],
            ]
        );
        assert_eq!(doc.blocks[5].kind, "h3");
        assert_eq!(doc.blocks[5].text.as_deref(), Some("Appendix"));
    };

    let verify_pptx = |doc: &rpr_core::doc_reader::DocumentContent| {
        assert!(doc.ok);
        assert_eq!(doc.kind, "pptx");
        assert_eq!(doc.slides.len(), 3);
        assert_eq!(doc.slides[0].number, 1);
        assert_eq!(doc.slides[0].title, "Welcome & Vision");
        assert_eq!(
            doc.slides[0].lines,
            vec!["Built with Rust".to_string(), "Cross-platform core".to_string()]
        );
        assert_eq!(doc.slides[1].number, 2);
        assert_eq!(doc.slides[1].title, "Architecture");
        assert_eq!(doc.slides[2].number, 10);
        assert_eq!(doc.slides[2].title, "Summary Slide");
    };

    let verify_csv = |doc: &rpr_core::doc_reader::DocumentContent| {
        assert!(doc.ok);
        assert_eq!(doc.kind, "spreadsheet");
        assert_eq!(doc.sheets.len(), 1);
        let sheet = &doc.sheets[0];
        assert_eq!(sheet.name, "metrics");
        assert_eq!(sheet.total_rows, 3);
        assert!(!sheet.truncated);
        assert_eq!(
            sheet.rows,
            vec![
                vec!["Name".to_string(), "Notes".to_string(), "Score".to_string()],
                vec![
                    "Alpha, Inc.".to_string(),
                    "Says \"hi\"\nline2".to_string(),
                    "99".to_string(),
                ],
                vec!["Beta".to_string(), "Plain".to_string(), "42".to_string()],
            ]
        );
    };

    // Direct file parsing
    let docx_doc = parse_document_file(&docx_path).expect("parse docx file");
    verify_docx(&docx_doc);

    let pptx_doc = parse_document_file(&pptx_path).expect("parse pptx file");
    verify_pptx(&pptx_doc);

    let csv_doc = parse_document_file(&csv_path).expect("parse csv file");
    verify_csv(&csv_doc);

    let md_doc = parse_document_file(&md_path).expect("parse md file");
    assert!(md_doc.ok);
    assert_eq!(md_doc.kind, "markdown");
    assert_eq!(md_doc.text.as_deref(), Some("# Hello\n\nBody text\n"));

    // Pack all documents into an encrypted .rzx archive and read them straight from inside!
    let rzx_path = ws.path().join("docs_bundle.rzx");
    let pw = "DocSecret2026!";
    create_rzx(
        &[docx_path, pptx_path, csv_path, md_path],
        &rzx_path,
        CompressionMode::Balanced,
        Some(pw),
        0,
        None,
        None,
    )
    .expect("pack docs into rzx");

    let arch_docx =
        parse_document_in_archive(&rzx_path, "report.docx", Some(pw)).expect("docx from rzx");
    verify_docx(&arch_docx);

    let arch_pptx =
        parse_document_in_archive(&rzx_path, "deck.pptx", Some(pw)).expect("pptx from rzx");
    verify_pptx(&arch_pptx);

    let arch_csv =
        parse_document_in_archive(&rzx_path, "metrics.csv", Some(pw)).expect("csv from rzx");
    verify_csv(&arch_csv);

    let arch_md =
        parse_document_in_archive(&rzx_path, "notes.md", Some(pw)).expect("md from rzx");
    assert_eq!(arch_md.kind, "markdown");
    assert_eq!(arch_md.text.as_deref(), Some("# Hello\n\nBody text\n"));

    // Ensure no temp extraction dirs were leaked next to the archive
    let leaked: Vec<_> = fs::read_dir(ws.path())
        .unwrap()
        .filter_map(|e| e.ok())
        .filter(|e| e.file_name().to_string_lossy().starts_with(".rpr_doc_"))
        .collect();
    assert!(leaked.is_empty(), "Temp doc dir leaked: {:?}", leaked);

    println!(
        "[Scenario 18 Universal Doc Reader] DOCX/PPTX/CSV/MD direct + from encrypted .rzx OK | zero leaked temp dirs"
    );
}

#[test]
fn scenario_17_p2p_iroh_e2e() {
    let ws = TempWorkspace::new("p2p_iroh_e2e");
    let save_dir = ws.path().join("received");
    let shared_dir = ws.path().join("shared");
    let src_dir = ws.path().join("client_src");
    fs::create_dir_all(&save_dir).unwrap();
    fs::create_dir_all(&shared_dir).unwrap();
    fs::create_dir_all(&src_dir).unwrap();

    // Default config must now enable P2P.
    assert!(
        LinkConfig::default().allow_p2p,
        "LinkConfig::default().allow_p2p must be true"
    );

    let secret_a = "ab".repeat(32);
    let secret_b = "cd".repeat(32);

    let make_cfg = |secret_hex: &str, allow_p2p: bool| LinkConfig {
        device_name: "P2P-Test-PC".to_string(),
        save_dir: save_dir.to_string_lossy().to_string(),
        shared_archive_dirs: vec![shared_dir.to_string_lossy().to_string()],
        auto_accept: true,
        auto_pack_rzx: false,
        allow_lan: false,
        allow_usb: false,
        allow_p2p,
        allow_full_browse: false,
        allow_remote_delete: false,
        pin: "731946".to_string(),
        secret_hex: secret_hex.to_string(),
    };

    // 1. Determinism across server restart & rotation when secret_hex changes.
    let srv_1 = LinkServer::start(make_cfg(&secret_a, true), 0, None).expect("start p2p server 1");
    let info_1 = srv_1.pairing_info();
    assert!(info_1.p2p_enabled);
    assert_eq!(info_1.p2p_node_id.len(), 64);
    assert!(info_1.p2p_node_id.chars().all(|c| c.is_ascii_hexdigit() && !c.is_ascii_uppercase()));
    let info_json = serde_json::to_value(&info_1).expect("serialize PairingInfo");
    assert!(info_json.get("p2pNodeId").is_some(), "missing p2pNodeId JSON field");
    assert!(info_json.get("p2pRelayUrl").is_some(), "missing p2pRelayUrl JSON field");
    let node_id_1 = info_1.p2p_node_id.clone();
    srv_1.stop();

    let server = LinkServer::start(make_cfg(&secret_a, true), 0, None).expect("start p2p server 2");
    let info_2 = server.pairing_info();
    assert_eq!(
        info_2.p2p_node_id, node_id_1,
        "p2p_node_id must be deterministic for the same secret_hex"
    );

    // Rotation check when secret_hex changes via update_config, then restore secret_a.
    server.update_config(make_cfg(&secret_b, true));
    let rotated_id = server.pairing_info().p2p_node_id;
    assert_eq!(rotated_id.len(), 64);
    assert_ne!(rotated_id, node_id_1, "p2p_node_id must rotate when secret_hex changes");

    // Toggle allow_p2p OFF clears p2p_node_id, then restore ON with secret_a.
    server.update_config(make_cfg(&secret_a, false));
    assert!(server.pairing_info().p2p_node_id.is_empty());
    server.update_config(make_cfg(&secret_a, true));
    assert_eq!(server.pairing_info().p2p_node_id, node_id_1);

    // Address helpers check.
    let bare = format_p2p_addr(&node_id_1, None);
    assert_eq!(bare, format!("p2p://{}", node_id_1));
    assert!(is_p2p_addr(&bare));
    assert!(!is_p2p_addr("127.0.0.1:47821"));

    // Wait briefly (up to 6s) for a home relay URL to appear (works over real internet relay).
    let relay_wait_start = Instant::now();
    let mut relay_url = String::new();
    while relay_wait_start.elapsed() < std::time::Duration::from_secs(6) {
        relay_url = server.pairing_info().p2p_relay_url;
        if !relay_url.is_empty() {
            break;
        }
        std::thread::sleep(std::time::Duration::from_millis(200));
    }

    let direct_addrs = server.p2p_direct_addrs();
    let p2p_addr = if !relay_url.is_empty() {
        format_p2p_addr(&node_id_1, Some(&relay_url))
    } else if !direct_addrs.is_empty() {
        let mut s = format!("p2p://{}", node_id_1);
        for (idx, a) in direct_addrs.iter().enumerate() {
            s.push(if idx == 0 { '?' } else { '&' });
            s.push_str("addr=");
            s.push_str(a);
        }
        s
    } else {
        bare.clone()
    };
    assert!(is_p2p_addr(&p2p_addr));

    // Also include loopback direct hint if relay-only takes longer or in offline CI.
    let dial_addr = if relay_url.is_empty() {
        p2p_addr.clone()
    } else {
        let mut s = p2p_addr.clone();
        for a in &direct_addrs {
            s.push_str("&addr=");
            s.push_str(a);
        }
        s
    };

    // 2. Pair via PIN bootstrap (empty secret_hex), verify route == "p2p" and returned secret matches.
    let (paired, returned_secret) =
        pair_with_peer_with_secret(&dial_addr, "731946", "", "phone-p2p-1", "Pixel P2P")
            .expect("pair_with_peer_with_secret over p2p://");
    assert_eq!(paired.device_id, info_2.device_id);
    assert_eq!(paired.device_name, "P2P-Test-PC");
    assert_eq!(paired.last_route, "p2p");
    assert_eq!(returned_secret, secret_a);

    // 3. Ping over P2P (measure warm multiplexed 0-RTT stream reuse latencies).
    let ping = ping_peer(&dial_addr, &secret_a).expect("ping_peer over p2p://");
    assert_eq!(ping["ok"], serde_json::json!(true));
    assert_eq!(ping["deviceName"], serde_json::json!("P2P-Test-PC"));

    let t_ping2 = Instant::now();
    let ping2 = ping_peer(&dial_addr, &secret_a).expect("2nd warm ping_peer over p2p://");
    let ping2_ms = t_ping2.elapsed().as_secs_f64() * 1000.0;
    assert_eq!(ping2["ok"], serde_json::json!(true));

    let t_ping3 = Instant::now();
    let ping3 = ping_peer(&dial_addr, &secret_a).expect("3rd warm ping_peer over p2p://");
    let ping3_ms = t_ping3.elapsed().as_secs_f64() * 1000.0;
    assert_eq!(ping3["ok"], serde_json::json!(true));
    println!(
        "[Scenario 17 P2P Warm Multiplex] ping2={:.2}ms | ping3={:.2}ms",
        ping2_ms, ping3_ms
    );

    // 4. list_remote_drives over P2P (restricted mode returns shared_dir shortcut).
    let drives = list_remote_drives(&dial_addr, &secret_a).expect("list_remote_drives over p2p://");
    assert_eq!(drives.len(), 1);
    assert_eq!(drives[0].kind, "shortcut");

    // 5. send_files_to_peer over P2P with 100% SHA-256 verification.
    let payload = src_dir.join("p2p_payload.bin");
    write_incompressible_file(&payload, 768 * 1024, 3030);
    let expected_sha = sha256_file(&payload);

    let t_tx = Instant::now();
    let recs = send_files_to_peer(
        &dial_addr,
        &secret_a,
        "Pixel P2P",
        &[payload.to_string_lossy().to_string()],
        false,
        "",
        None,
        None,
    )
    .expect("send_files_to_peer over p2p://");
    let tx_ms = t_tx.elapsed().as_millis();
    assert_eq!(recs.len(), 1);
    assert_eq!(recs[0].status, "completed");
    assert_eq!(recs[0].route, "p2p");
    let saved_path = PathBuf::from(recs[0].saved_path.as_ref().expect("saved path"));
    assert!(saved_path.exists());
    assert_eq!(sha256_file(&saved_path), expected_sha);

    // 6. reset_p2p_client() drops pooled connections + endpoint; next call auto-reconnects cleanly.
    reset_p2p_client();
    let ping_after_reset =
        ping_peer(&dial_addr, &secret_a).expect("ping_peer after reset_p2p_client");
    assert_eq!(ping_after_reset["ok"], serde_json::json!(true));

    // 7. Stop server cleanly and verify subsequent P2P ping fails.
    server.stop();
    assert!(!server.status().running);
    assert!(
        ping_peer(&dial_addr, &secret_a).is_err(),
        "Stopped server must reject P2P connections"
    );

    println!(
        "[Scenario 17 P2P iroh E2E] node_id={}.. | relay={} | direct_addrs={} | warm_ping=({:.2}ms, {:.2}ms) | 768KB SHA-256 OK in {}ms | reset+stop OK",
        &node_id_1[..12],
        if relay_url.is_empty() { "<offline>" } else { &relay_url },
        direct_addrs.len(),
        ping2_ms,
        ping3_ms,
        tx_ms
    );
}

#[test]
fn scenario_18_display_mode_and_open_on_pc() {
    let ws = TempWorkspace::new("display_and_open_pc");
    let save_dir = ws.path().join("received");
    fs::create_dir_all(&save_dir).unwrap();

    // 1. Pure mode selection: 1280x720 picks 32bpp @ 100Hz over 32bpp @ 60Hz and 16bpp @ 144Hz.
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
            refresh_hz: 144,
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
            refresh_hz: 165,
            bits_per_pel: 32,
        },
    ];
    let best = select_best_mode(&modes, 1280, 720, 32).expect("must pick 1280x720 mode");
    assert_eq!(best.width, 1280);
    assert_eq!(best.height, 720);
    assert_eq!(best.bits_per_pel, 32);
    assert_eq!(best.refresh_hz, 100);
    assert!(select_best_mode(&modes, 640, 480, 32).is_none());

    // 2. Atomic backup round-trip in isolated temp dir (never touches real %APPDATA% or host monitor).
    let backup_path = ws.path().join("nested").join("display_mode_backup.json");
    assert!(load_backup(&backup_path).is_none());
    let original_spec = DisplayModeSpec {
        width: 2560,
        height: 1440,
        refresh_hz: 144,
        bits_per_pel: 32,
    };
    save_backup_atomic(&backup_path, &original_spec).expect("save backup atomically");
    assert_eq!(load_backup(&backup_path), Some(original_spec.clone()));
    // Overwrite atomically with a new spec and ensure no .tmp file remains.
    let updated_spec = DisplayModeSpec {
        width: 1920,
        height: 1080,
        refresh_hz: 60,
        bits_per_pel: 32,
    };
    save_backup_atomic(&backup_path, &updated_spec).expect("overwrite backup atomically");
    assert_eq!(load_backup(&backup_path), Some(updated_spec));
    assert!(!ws.path().join("nested").join("display_mode_backup.json.tmp").exists());
    clear_backup(&backup_path);
    assert!(load_backup(&backup_path).is_none());
    clear_backup(&backup_path); // idempotent

    // 3. Live LinkServer read-only GetDisplayMode check (never switches host resolution).
    let secret_hex = "5a".repeat(32);
    let make_cfg = |allow_full_browse: bool| LinkConfig {
        device_name: "Display-Test-PC".to_string(),
        save_dir: save_dir.to_string_lossy().to_string(),
        shared_archive_dirs: Vec::new(),
        auto_accept: true,
        auto_pack_rzx: false,
        allow_lan: false,
        allow_usb: true,
        allow_p2p: false,
        allow_full_browse,
        allow_remote_delete: false,
        pin: "246810".to_string(),
        secret_hex: secret_hex.clone(),
    };

    let server = LinkServer::start(make_cfg(true), 0, None).expect("start display test server");
    let addr = format!("127.0.0.1:{}", server.status().port);

    let status = get_remote_display_mode(&addr, &secret_hex).expect("get_remote_display_mode");
    assert!(status.preset_width > 0 && status.preset_height > 0);
    if cfg!(windows) {
        assert!(status.supported);
        let cur = status.current.as_ref().expect("Windows current display mode");
        assert!(cur.width > 0 && cur.height > 0);
    }
    let json = serde_json::to_value(&status).expect("serialize DisplayModeStatus");
    assert!(json.get("phoneMode").is_some(), "missing camelCase phoneMode");
    assert!(json.get("presetWidth").is_some(), "missing camelCase presetWidth");
    assert!(json.get("presetHeight").is_some(), "missing camelCase presetHeight");

    // 4. open_remote_file_on_pc rejects non-existent path (allow_full_browse=true).
    let missing_path = ws.path().join("definitely_missing_file (1) & test.pdf");
    let err_missing = open_remote_file_on_pc(&addr, &secret_hex, &missing_path.to_string_lossy())
        .expect_err("non-existent path must fail");
    assert!(
        !err_missing.to_string().is_empty(),
        "expected non-empty error for missing file"
    );

    // 5. open_remote_file_on_pc rejects when allow_full_browse=false (even if file exists).
    let existing_file = ws.path().join("sample & (note) #1.txt");
    fs::write(&existing_file, b"hello pc").unwrap();
    server.update_config(make_cfg(false));
    let err_denied = open_remote_file_on_pc(&addr, &secret_hex, &existing_file.to_string_lossy())
        .expect_err("must reject when allow_full_browse=false");
    assert!(
        err_denied
            .to_string()
            .contains("Akses Browse PC sedang dimatikan di RustyZip Desktop"),
        "unexpected error: {}",
        err_denied
    );

    server.stop();
    println!(
        "[Scenario 18 Display Mode & Open on PC] select_best_mode OK | atomic backup OK | live GetDisplayMode supported={} | open_remote_file_on_pc guards OK",
        status.supported
    );
}

#[test]
fn scenario_19_same_named_inputs_from_different_folders_all_survive() {
    let ws = TempWorkspace::new("same_names");
    let mut inputs = Vec::new();
    for (dir, body) in [("a", "one"), ("b", "two"), ("c", "three")] {
        let d = ws.path().join(dir);
        fs::create_dir_all(&d).unwrap();
        fs::write(d.join("report.pdf"), body).unwrap();
        inputs.push(d.join("report.pdf"));
    }

    for ext in ["zip", "rzx"] {
        let archive = ws.path().join(format!("all.{ext}"));
        compress_pro(
            &inputs,
            &archive,
            ext,
            CompressionMode::Balanced,
            None,
            0,
            0,
            true,
            None,
        )
        .expect("compress same-named files");
        let (_, entries) = list_archive(&archive, None).expect("list");
        let mut names: Vec<_> = entries.iter().map(|e| e.name.as_str()).collect();
        names.sort();
        assert_eq!(
            names,
            ["report (2).pdf", "report (3).pdf", "report.pdf"],
            "{ext}"
        );
    }
}
