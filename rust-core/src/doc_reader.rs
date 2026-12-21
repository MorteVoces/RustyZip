use std::fs::{self, File};
use std::io::{BufRead, BufReader, Read};
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicU64, Ordering};

use calamine::{open_workbook_auto, Data, Reader};
use serde::{Deserialize, Serialize};
use zip::ZipArchive;

use crate::archive;

const MAX_SHEET_ROWS: usize = 2000;
const MAX_SHEET_COLS: usize = 50;
const MAX_TEXT_BYTES: u64 = 2 * 1024 * 1024;
const MAX_XML_BYTES: u64 = 64 * 1024 * 1024;
const MAX_SLIDE_XML_BYTES: u64 = 16 * 1024 * 1024;
const MAX_CSV_SCAN_BYTES: u64 = 32 * 1024 * 1024;

static DOC_TMP_SEQ: AtomicU64 = AtomicU64::new(1);

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct DocBlock {
    pub kind: String,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub text: Option<String>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub rows: Option<Vec<Vec<String>>>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct DocSheet {
    pub name: String,
    pub rows: Vec<Vec<String>>,
    pub total_rows: usize,
    pub truncated: bool,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct DocSlide {
    pub number: usize,
    pub title: String,
    pub lines: Vec<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct DocumentContent {
    pub ok: bool,
    pub kind: String,
    pub title: String,
    pub blocks: Vec<DocBlock>,
    pub sheets: Vec<DocSheet>,
    pub slides: Vec<DocSlide>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub text: Option<String>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub error: Option<String>,
}

impl DocumentContent {
    pub fn error(message: impl Into<String>) -> Self {
        Self {
            ok: false,
            kind: "text".to_string(),
            title: String::new(),
            blocks: Vec::new(),
            sheets: Vec::new(),
            slides: Vec::new(),
            text: None,
            error: Some(message.into()),
        }
    }
}

struct TempDirGuard(Option<PathBuf>);

impl Drop for TempDirGuard {
    fn drop(&mut self) {
        if let Some(dir) = self.0.take() {
            let _ = fs::remove_dir_all(dir);
        }
    }
}

fn create_doc_temp_dir(archive_path: &Path) -> Result<(PathBuf, TempDirGuard), String> {
    let seq = DOC_TMP_SEQ.fetch_add(1, Ordering::Relaxed);
    let name = format!(".rpr_doc_{}_{}", std::process::id(), seq);

    let mut candidates = Vec::with_capacity(2);
    if let Some(parent) = archive_path.parent().filter(|p| !p.as_os_str().is_empty()) {
        candidates.push(parent.to_path_buf());
    }
    candidates.push(std::env::temp_dir());

    let mut last_err = String::new();
    for base in candidates {
        let dir = base.join(&name);
        if dir.exists() {
            let _ = fs::remove_dir_all(&dir);
        }
        match fs::create_dir_all(&dir) {
            Ok(()) => return Ok((dir.clone(), TempDirGuard(Some(dir)))),
            Err(e) => last_err = e.to_string(),
        }
    }

    Err(format!("Gagal membuat folder sementara dokumen: {}", last_err))
}

fn extension_lower(path: &Path) -> String {
    path.extension()
        .and_then(|e| e.to_str())
        .map(|e| e.to_ascii_lowercase())
        .unwrap_or_default()
}

fn file_title(path: &Path) -> String {
    path.file_name()
        .and_then(|n| n.to_str())
        .unwrap_or("Document")
        .to_string()
}

pub fn is_supported_document(path: &Path) -> bool {
    matches!(
        extension_lower(path).as_str(),
        "docx"
            | "xlsx"
            | "xls"
            | "xlsm"
            | "xlsb"
            | "ods"
            | "csv"
            | "tsv"
            | "pptx"
            | "md"
            | "markdown"
            | "txt"
            | "json"
            | "xml"
            | "log"
    )
}

pub fn parse_document_file(path: &Path) -> Result<DocumentContent, String> {
    if !path.exists() {
        return Err(format!("File dokumen tidak ditemukan: {}", path.display()));
    }

    match extension_lower(path).as_str() {
        "docx" => parse_docx(path),
        "xlsx" | "xls" | "xlsm" | "xlsb" | "ods" => parse_spreadsheet(path),
        "csv" => parse_delimited(path, b','),
        "tsv" => parse_delimited(path, b'\t'),
        "pptx" => parse_pptx(path),
        "md" | "markdown" => parse_text_file(path, "markdown"),
        "txt" | "json" | "xml" | "log" => parse_text_file(path, "text"),
        ext => Err(format!("Format dokumen tidak didukung: .{}", ext)),
    }
}

pub fn parse_document_in_archive(
    archive_path: &Path,
    entry_path: &str,
    password: Option<&str>,
) -> Result<DocumentContent, String> {
    if !is_supported_document(Path::new(entry_path)) {
        return Err(format!("Format dokumen tidak didukung: {}", entry_path));
    }

    let (tmp_dir, _guard) = create_doc_temp_dir(archive_path)?;
    let extracted = archive::extract_single_entry(archive_path, entry_path, &tmp_dir, password)
        .map_err(|e| format!("Gagal mengekstrak dokumen dari arsip: {}", e))?;

    parse_document_file(&extracted)
}

// ---------------------------------------------------------------------------
// Lightweight pure-Rust XML reader (zero extra deps)
// ---------------------------------------------------------------------------

enum XmlEvent<'a> {
    Start {
        name: &'a str,
        attrs: &'a str,
        self_closing: bool,
    },
    End(&'a str),
    Text(&'a str),
}

fn local_name(name: &str) -> &str {
    name.rsplit(':').next().unwrap_or(name)
}

fn extract_attr(attrs: &str, target_local: &str) -> Option<String> {
    let bytes = attrs.as_bytes();
    let mut i = 0usize;

    while i < bytes.len() {
        while i < bytes.len() && bytes[i].is_ascii_whitespace() {
            i += 1;
        }
        if i >= bytes.len() {
            break;
        }

        let name_start = i;
        while i < bytes.len() && !bytes[i].is_ascii_whitespace() && bytes[i] != b'=' {
            i += 1;
        }
        let raw_name = &attrs[name_start..i];

        while i < bytes.len() && bytes[i].is_ascii_whitespace() {
            i += 1;
        }
        if i >= bytes.len() || bytes[i] != b'=' {
            continue;
        }
        i += 1; // skip '='

        while i < bytes.len() && bytes[i].is_ascii_whitespace() {
            i += 1;
        }
        if i >= bytes.len() {
            break;
        }

        let val_raw = if bytes[i] == b'"' || bytes[i] == b'\'' {
            let quote = bytes[i];
            i += 1;
            let start = i;
            while i < bytes.len() && bytes[i] != quote {
                i += 1;
            }
            let slice = &attrs[start..i];
            if i < bytes.len() {
                i += 1;
            }
            slice
        } else {
            let start = i;
            while i < bytes.len() && !bytes[i].is_ascii_whitespace() {
                i += 1;
            }
            &attrs[start..i]
        };

        if local_name(raw_name) == target_local {
            return Some(unescape_xml(val_raw));
        }
    }

    None
}

fn unescape_xml(input: &str) -> String {
    if !input.contains('&') {
        return input.to_string();
    }

    let mut out = String::with_capacity(input.len());
    let mut rest = input;

    while let Some(amp) = rest.find('&') {
        out.push_str(&rest[..amp]);
        let after_amp = &rest[amp + 1..];

        if let Some(semi) = after_amp.find(';') {
            let entity = &after_amp[..semi];
            let decoded = match entity {
                "amp" => Some('&'),
                "lt" => Some('<'),
                "gt" => Some('>'),
                "quot" => Some('"'),
                "apos" => Some('\''),
                _ if entity.starts_with("#x") || entity.starts_with("#X") => {
                    u32::from_str_radix(&entity[2..], 16)
                        .ok()
                        .and_then(char::from_u32)
                }
                _ if entity.starts_with('#') => {
                    entity[1..].parse::<u32>().ok().and_then(char::from_u32)
                }
                _ => None,
            };

            if let Some(ch) = decoded {
                out.push(ch);
                rest = &after_amp[semi + 1..];
                continue;
            }
        }

        out.push('&');
        rest = after_amp;
    }

    out.push_str(rest);
    out
}

fn find_tag_end(xml: &str, start: usize) -> Option<usize> {
    let bytes = xml.as_bytes();
    let mut i = start;
    let mut quote: Option<u8> = None;

    while i < bytes.len() {
        let b = bytes[i];
        match quote {
            Some(q) if b == q => quote = None,
            Some(_) => {}
            None if b == b'"' || b == b'\'' => quote = Some(b),
            None if b == b'>' => return Some(i),
            None => {}
        }
        i += 1;
    }

    None
}

fn for_each_xml_event<'a, F: FnMut(XmlEvent<'a>)>(xml: &'a str, mut on_event: F) {
    let mut pos = 0usize;
    let len = xml.len();

    while pos < len {
        let Some(rel_lt) = xml[pos..].find('<') else {
            let tail = &xml[pos..];
            if !tail.is_empty() {
                on_event(XmlEvent::Text(tail));
            }
            break;
        };

        let lt = pos + rel_lt;
        if lt > pos {
            on_event(XmlEvent::Text(&xml[pos..lt]));
        }

        let after_lt = &xml[lt + 1..];
        if after_lt.starts_with("!--") {
            if let Some(end) = after_lt.find("-->") {
                pos = lt + 1 + end + 3;
                continue;
            }
            break;
        }
        if after_lt.starts_with("![CDATA[") {
            let cdata_start = lt + 1 + 8;
            if let Some(end) = xml[cdata_start..].find("]]>") {
                let cdata = &xml[cdata_start..cdata_start + end];
                if !cdata.is_empty() {
                    on_event(XmlEvent::Text(cdata));
                }
                pos = cdata_start + end + 3;
                continue;
            }
            break;
        }
        if after_lt.starts_with('?') {
            if let Some(end) = after_lt.find("?>") {
                pos = lt + 1 + end + 2;
                continue;
            }
            break;
        }

        let Some(gt) = find_tag_end(xml, lt + 1) else {
            break;
        };

        let inner = xml[lt + 1..gt].trim();
        pos = gt + 1;

        if inner.is_empty() || inner.starts_with('!') {
            continue;
        }

        if let Some(end_name) = inner.strip_prefix('/') {
            let name = end_name
                .split(|c: char| c.is_ascii_whitespace())
                .next()
                .unwrap_or("")
                .trim();
            if !name.is_empty() {
                on_event(XmlEvent::End(name));
            }
            continue;
        }

        let (body, self_closing) = match inner.strip_suffix('/') {
            Some(stripped) => (stripped.trim_end(), true),
            None => (inner, false),
        };

        let name_end = body
            .find(|c: char| c.is_ascii_whitespace())
            .unwrap_or(body.len());
        let name = &body[..name_end];
        let attrs = &body[name_end..];

        if !name.is_empty() {
            on_event(XmlEvent::Start {
                name,
                attrs,
                self_closing,
            });
        }
    }
}

fn read_zip_xml<R: Read + std::io::Seek>(
    archive: &mut ZipArchive<R>,
    entry_name: &str,
    max_bytes: u64,
) -> Result<String, String> {
    let entry = archive
        .by_name(entry_name)
        .map_err(|e| format!("Entri XML '{}' tidak ditemukan: {}", entry_name, e))?;
    let mut bytes = Vec::new();
    entry
        .take(max_bytes)
        .read_to_end(&mut bytes)
        .map_err(|e| format!("Gagal membaca '{}': {}", entry_name, e))?;
    Ok(String::from_utf8_lossy(&bytes).into_owned())
}

// ---------------------------------------------------------------------------
// DOCX Parser
// ---------------------------------------------------------------------------

fn heading_kind_from_style(style: &str) -> Option<&'static str> {
    let norm: String = style
        .chars()
        .filter(|c| c.is_ascii_alphanumeric())
        .map(|c| c.to_ascii_lowercase())
        .collect();
    match norm.as_str() {
        "heading1" | "title" => Some("h1"),
        "heading2" | "subtitle" => Some("h2"),
        "heading3" => Some("h3"),
        _ => None,
    }
}

fn parse_docx(path: &Path) -> Result<DocumentContent, String> {
    let file = File::open(path).map_err(|e| format!("Gagal membuka DOCX: {}", e))?;
    let mut archive =
        ZipArchive::new(BufReader::new(file)).map_err(|e| format!("File DOCX tidak valid: {}", e))?;
    let xml = read_zip_xml(&mut archive, "word/document.xml", MAX_XML_BYTES)?;

    let mut blocks: Vec<DocBlock> = Vec::new();
    let mut title_from_h1: Option<String> = None;

    let mut in_p = false;
    let mut in_ppr = false;
    let mut in_t = false;
    let mut p_text = String::new();
    let mut p_style: Option<String> = None;
    let mut is_list_item = false;

    let mut table_depth = 0usize;
    let mut current_table: Vec<Vec<String>> = Vec::new();
    let mut current_row: Vec<String> = Vec::new();
    let mut current_cell_lines: Vec<String> = Vec::new();

    for_each_xml_event(&xml, |event| match event {
        XmlEvent::Start {
            name,
            attrs,
            self_closing,
        } => {
            let tag = local_name(name);
            match tag {
                "tbl" if !self_closing => {
                    if table_depth == 0 {
                        current_table.clear();
                    }
                    table_depth += 1;
                }
                "tr" if !self_closing => {
                    if table_depth == 1 {
                        current_row.clear();
                    }
                }
                "tc" if !self_closing => {
                    if table_depth == 1 {
                        current_cell_lines.clear();
                    }
                }
                "p" => {
                    if !self_closing {
                        in_p = true;
                        in_ppr = false;
                        in_t = false;
                        p_text.clear();
                        p_style = None;
                        is_list_item = false;
                    }
                }
                "pPr" if in_p && !self_closing => {
                    in_ppr = true;
                }
                "pStyle" if in_p && in_ppr => {
                    if let Some(val) = extract_attr(attrs, "val") {
                        p_style = Some(val);
                    }
                }
                "numPr" if in_p && in_ppr => {
                    is_list_item = true;
                }
                "t" if in_p && !self_closing => {
                    in_t = true;
                }
                "tab" if in_p => {
                    p_text.push('\t');
                }
                "br" | "cr" if in_p => {
                    p_text.push('\n');
                }
                _ => {}
            }
        }
        XmlEvent::Text(raw) => {
            if in_p && in_t {
                p_text.push_str(&unescape_xml(raw));
            }
        }
        XmlEvent::End(name) => {
            let tag = local_name(name);
            match tag {
                "t" => {
                    in_t = false;
                }
                "pPr" => {
                    in_ppr = false;
                }
                "p" if in_p => {
                    let text = p_text.trim().to_string();
                    if table_depth == 0 {
                        if !text.is_empty() {
                            let kind = p_style
                                .as_deref()
                                .and_then(heading_kind_from_style)
                                .unwrap_or(if is_list_item { "bullet" } else { "p" });
                            if kind == "h1" && title_from_h1.is_none() {
                                title_from_h1 = Some(text.clone());
                            }
                            blocks.push(DocBlock {
                                kind: kind.to_string(),
                                text: Some(text),
                                rows: None,
                            });
                        }
                    } else if !text.is_empty() {
                        current_cell_lines.push(text);
                    }
                    in_p = false;
                    in_ppr = false;
                    in_t = false;
                    p_text.clear();
                    p_style = None;
                    is_list_item = false;
                }
                "tc" if table_depth == 1 => {
                    current_row.push(current_cell_lines.join("\n"));
                    current_cell_lines.clear();
                }
                "tr" if table_depth == 1 => {
                    if !current_row.is_empty() {
                        current_table.push(std::mem::take(&mut current_row));
                    }
                }
                "tbl" if table_depth > 0 => {
                    table_depth -= 1;
                    if table_depth == 0 && !current_table.is_empty() {
                        blocks.push(DocBlock {
                            kind: "table".to_string(),
                            text: None,
                            rows: Some(std::mem::take(&mut current_table)),
                        });
                    }
                }
                _ => {}
            }
        }
    });

    Ok(DocumentContent {
        ok: true,
        kind: "docx".to_string(),
        title: title_from_h1.unwrap_or_else(|| file_title(path)),
        blocks,
        sheets: Vec::new(),
        slides: Vec::new(),
        text: None,
        error: None,
    })
}

// ---------------------------------------------------------------------------
// Spreadsheet Parser (.xlsx, .xls, .xlsm, .xlsb, .ods)
// ---------------------------------------------------------------------------

fn format_cell_data(cell: &Data) -> String {
    match cell {
        Data::Empty => String::new(),
        Data::String(s) => s.clone(),
        Data::Int(i) => i.to_string(),
        Data::Float(f) => {
            if f.is_finite() && f.fract() == 0.0 && f.abs() < 1e15 {
                format!("{:.0}", f)
            } else {
                f.to_string()
            }
        }
        Data::Bool(b) => {
            if *b {
                "TRUE".to_string()
            } else {
                "FALSE".to_string()
            }
        }
        Data::DateTime(dt) => dt.to_string(),
        Data::DateTimeIso(s) | Data::DurationIso(s) => s.clone(),
        Data::Error(e) => format!("{:?}", e),
    }
}

fn parse_spreadsheet(path: &Path) -> Result<DocumentContent, String> {
    let mut workbook = open_workbook_auto(path)
        .map_err(|e| format!("Gagal membuka spreadsheet: {}", e))?;

    let sheet_names = workbook.sheet_names();
    let mut sheets = Vec::with_capacity(sheet_names.len());

    for name in sheet_names {
        let Ok(range) = workbook.worksheet_range(&name) else {
            continue;
        };

        let mut rows: Vec<Vec<String>> = Vec::new();
        let mut total_rows = 0usize;
        let mut truncated = false;

        for row in range.rows() {
            let max_c = row.len().min(MAX_SHEET_COLS);
            let col_overflow = row.len() > MAX_SHEET_COLS;
            let non_empty = row.iter().any(|c| !matches!(c, Data::Empty));
            if !non_empty {
                continue;
            }

            total_rows += 1;
            if rows.len() < MAX_SHEET_ROWS {
                rows.push(row[..max_c].iter().map(format_cell_data).collect());
                if col_overflow {
                    truncated = true;
                }
            } else {
                truncated = true;
            }
        }

        sheets.push(DocSheet {
            name,
            rows,
            total_rows,
            truncated,
        });
    }

    Ok(DocumentContent {
        ok: true,
        kind: "spreadsheet".to_string(),
        title: file_title(path),
        blocks: Vec::new(),
        sheets,
        slides: Vec::new(),
        text: None,
        error: None,
    })
}

// ---------------------------------------------------------------------------
// RFC-4180 Quote-Aware CSV / TSV Parser
// ---------------------------------------------------------------------------

fn finalize_delimited_row(
    row: &mut Vec<String>,
    rows: &mut Vec<Vec<String>>,
    total_rows: &mut usize,
    truncated: &mut bool,
    row_col_overflow: bool,
) {
    let has_content = row_col_overflow || row.iter().any(|c| !c.is_empty());
    if !has_content {
        row.clear();
        return;
    }

    *total_rows += 1;
    if rows.len() < MAX_SHEET_ROWS {
        rows.push(std::mem::take(row));
        if row_col_overflow {
            *truncated = true;
        }
    } else {
        row.clear();
        *truncated = true;
    }
}

fn parse_delimited(path: &Path, delimiter: u8) -> Result<DocumentContent, String> {
    let file = File::open(path).map_err(|e| format!("Gagal membuka file CSV/TSV: {}", e))?;
    let mut reader = BufReader::with_capacity(64 * 1024, file);

    let mut rows: Vec<Vec<String>> = Vec::new();
    let mut total_rows = 0usize;
    let mut truncated = false;

    let mut current_row: Vec<String> = Vec::new();
    let mut current_field: Vec<u8> = Vec::new();
    let mut row_col_overflow = false;
    let mut in_quotes = false;
    let mut pending_quote = false;
    let mut pending_cr = false;
    let mut is_start = true;
    let mut bytes_scanned = 0u64;

    let push_field = |row: &mut Vec<String>, field: &mut Vec<u8>, overflow: &mut bool| {
        if row.len() < MAX_SHEET_COLS {
            row.push(String::from_utf8_lossy(field).into_owned());
        } else {
            *overflow = true;
        }
        field.clear();
    };

    'outer: loop {
        let buf = reader
            .fill_buf()
            .map_err(|e| format!("Gagal membaca file CSV/TSV: {}", e))?;
        if buf.is_empty() {
            break;
        }

        let chunk_len = buf.len();
        let mut i = 0usize;

        if is_start {
            is_start = false;
            if buf.starts_with(&[0xEF, 0xBB, 0xBF]) {
                i = 3;
            }
        }

        while i < chunk_len {
            let b = buf[i];
            i += 1;
            bytes_scanned += 1;

            if rows.len() >= MAX_SHEET_ROWS && bytes_scanned > MAX_CSV_SCAN_BYTES {
                truncated = true;
                reader.consume(chunk_len);
                break 'outer;
            }

            if pending_quote {
                pending_quote = false;
                if b == b'"' {
                    current_field.push(b'"');
                    continue;
                }
                in_quotes = false;
            }

            if in_quotes {
                if b == b'"' {
                    pending_quote = true;
                } else {
                    current_field.push(b);
                }
                continue;
            }

            if pending_cr {
                pending_cr = false;
                if b == b'\n' {
                    continue;
                }
            }

            if b == delimiter {
                push_field(&mut current_row, &mut current_field, &mut row_col_overflow);
            } else if b == b'\r' || b == b'\n' {
                push_field(&mut current_row, &mut current_field, &mut row_col_overflow);
                finalize_delimited_row(
                    &mut current_row,
                    &mut rows,
                    &mut total_rows,
                    &mut truncated,
                    row_col_overflow,
                );
                row_col_overflow = false;
                if b == b'\r' {
                    pending_cr = true;
                }
            } else if b == b'"' && current_field.is_empty() {
                in_quotes = true;
            } else {
                current_field.push(b);
            }
        }

        reader.consume(chunk_len);
    }

    if !current_field.is_empty() || !current_row.is_empty() || row_col_overflow {
        push_field(&mut current_row, &mut current_field, &mut row_col_overflow);
        finalize_delimited_row(
            &mut current_row,
            &mut rows,
            &mut total_rows,
            &mut truncated,
            row_col_overflow,
        );
    }

    let sheet_name = path
        .file_stem()
        .and_then(|s| s.to_str())
        .unwrap_or("Sheet1")
        .to_string();

    Ok(DocumentContent {
        ok: true,
        kind: "spreadsheet".to_string(),
        title: file_title(path),
        blocks: Vec::new(),
        sheets: vec![DocSheet {
            name: sheet_name,
            rows,
            total_rows,
            truncated,
        }],
        slides: Vec::new(),
        text: None,
        error: None,
    })
}

// ---------------------------------------------------------------------------
// PPTX Parser
// ---------------------------------------------------------------------------

fn parse_slide_number(entry_name: &str) -> Option<usize> {
    let lower = entry_name.to_ascii_lowercase();
    let num_part = lower
        .strip_prefix("ppt/slides/slide")?
        .strip_suffix(".xml")?;
    if num_part.is_empty() || !num_part.bytes().all(|b| b.is_ascii_digit()) {
        return None;
    }
    num_part.parse::<usize>().ok()
}

fn parse_pptx(path: &Path) -> Result<DocumentContent, String> {
    let file = File::open(path).map_err(|e| format!("Gagal membuka PPTX: {}", e))?;
    let mut archive =
        ZipArchive::new(BufReader::new(file)).map_err(|e| format!("File PPTX tidak valid: {}", e))?;

    let mut slide_entries: Vec<(usize, String)> = Vec::new();
    for i in 0..archive.len() {
        let Ok(entry) = archive.by_index_raw(i) else {
            continue;
        };
        let name = entry.name().to_string();
        if let Some(num) = parse_slide_number(&name) {
            slide_entries.push((num, name));
        }
    }
    slide_entries.sort_by_key(|(num, _)| *num);

    let mut slides = Vec::with_capacity(slide_entries.len());
    for (num, entry_name) in slide_entries {
        let xml = read_zip_xml(&mut archive, &entry_name, MAX_SLIDE_XML_BYTES)?;
        let mut paragraphs: Vec<String> = Vec::new();
        let mut in_p = false;
        let mut in_t = false;
        let mut p_text = String::new();

        for_each_xml_event(&xml, |event| match event {
            XmlEvent::Start {
                name,
                self_closing,
                ..
            } => match local_name(name) {
                "p" if !self_closing => {
                    in_p = true;
                    in_t = false;
                    p_text.clear();
                }
                "t" if in_p && !self_closing => {
                    in_t = true;
                }
                "br" if in_p => {
                    p_text.push('\n');
                }
                "tab" if in_p => {
                    p_text.push('\t');
                }
                _ => {}
            },
            XmlEvent::Text(raw) => {
                if in_p && in_t {
                    p_text.push_str(&unescape_xml(raw));
                }
            }
            XmlEvent::End(name) => match local_name(name) {
                "t" => {
                    in_t = false;
                }
                "p" if in_p => {
                    let line = p_text.trim().to_string();
                    if !line.is_empty() {
                        paragraphs.push(line);
                    }
                    in_p = false;
                    in_t = false;
                    p_text.clear();
                }
                _ => {}
            },
        });

        let (title, lines) = if paragraphs.is_empty() {
            (format!("Slide {}", num), Vec::new())
        } else {
            let title = paragraphs.remove(0);
            (title, paragraphs)
        };

        slides.push(DocSlide {
            number: num,
            title,
            lines,
        });
    }

    Ok(DocumentContent {
        ok: true,
        kind: "pptx".to_string(),
        title: file_title(path),
        blocks: Vec::new(),
        sheets: Vec::new(),
        slides,
        text: None,
        error: None,
    })
}

// ---------------------------------------------------------------------------
// Text / Markdown Parser
// ---------------------------------------------------------------------------

fn parse_text_file(path: &Path, kind: &str) -> Result<DocumentContent, String> {
    let file = File::open(path).map_err(|e| format!("Gagal membuka file teks: {}", e))?;
    let mut bytes = Vec::new();
    file.take(MAX_TEXT_BYTES)
        .read_to_end(&mut bytes)
        .map_err(|e| format!("Gagal membaca file teks: {}", e))?;

    let text = String::from_utf8_lossy(&bytes).into_owned();

    Ok(DocumentContent {
        ok: true,
        kind: kind.to_string(),
        title: file_title(path),
        blocks: Vec::new(),
        sheets: Vec::new(),
        slides: Vec::new(),
        text: Some(text),
        error: None,
    })
}
