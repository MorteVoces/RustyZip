use std::fs::{self, File, OpenOptions};
use std::io::{self, BufReader, BufWriter, Read, Seek, SeekFrom, Write};
use std::path::{Path, PathBuf};

use rusty_zstd::{Compressor, Decompressor, Flush};

pub const IO_BUF_NORMAL: usize = 256 * 1024; // 256 KB standard mobile flash I/O
pub const IO_BUF_LARGE: usize = 1024 * 1024; // 1 MB for files >= 512 MB
pub const IO_BUF_HUGE: usize = 2 * 1024 * 1024; // 2 MB for files >= 2 GiB
pub const LARGE_FILE_THRESHOLD: u64 = 512 * 1024 * 1024;
pub const HUGE_FILE_THRESHOLD: u64 = 2 * 1024 * 1024 * 1024;
pub const MMAP_THRESHOLD: u64 = 64 * 1024 * 1024; // 64 MB random-access mmap fast path

/// Choose adaptive I/O buffer size based on file/archive size (256 KB normal, 1-2 MB for >= 512 MB).
pub fn adaptive_buf_size(size_bytes: u64) -> usize {
    if size_bytes >= HUGE_FILE_THRESHOLD {
        IO_BUF_HUGE
    } else if size_bytes >= LARGE_FILE_THRESHOLD {
        IO_BUF_LARGE
    } else {
        IO_BUF_NORMAL
    }
}

/// Choose adaptive I/O buffer size from a file path's metadata length.
pub fn adaptive_buf_for_path(path: &Path) -> usize {
    let len = fs::metadata(path).map(|m| m.len()).unwrap_or(0);
    adaptive_buf_size(len)
}

/// Hint the OS kernel for sequential read-ahead on Unix/Android targets.
#[cfg(unix)]
pub fn advise_sequential(file: &File) {
    use std::os::unix::io::AsRawFd;
    unsafe {
        let _ = libc::posix_fadvise(file.as_raw_fd(), 0, 0, libc::POSIX_FADV_SEQUENTIAL);
    }
}

#[cfg(not(unix))]
pub fn advise_sequential(_file: &File) {}

/// Open a file read-only with sequential I/O advisory hint.
pub fn open_sequential(path: &Path) -> io::Result<File> {
    let f = File::open(path)?;
    advise_sequential(&f);
    Ok(f)
}

/// Create a file write-only with sequential I/O advisory hint.
pub fn create_sequential(path: &Path) -> io::Result<File> {
    let f = File::create(path)?;
    advise_sequential(&f);
    Ok(f)
}

/// Thermal-safe multi-core worker count capped at 4 threads.
pub fn thermal_safe_threads() -> usize {
    std::thread::available_parallelism()
        .map(|n| n.get().clamp(2, 4))
        .unwrap_or(2)
}

/// Build an atomic temporary path next to `target` (`<target>.rprtmp`).
pub fn temp_path_for(target: &Path) -> PathBuf {
    let mut os = target.as_os_str().to_os_string();
    os.push(".rprtmp");
    PathBuf::from(os)
}

/// Append a numbered volume suffix (`.001`, `.002`, ...) to `base`.
pub fn split_part_path(base: &Path, part_number_1_based: usize) -> PathBuf {
    let mut os = base.as_os_str().to_os_string();
    os.push(format!(".{:03}", part_number_1_based));
    PathBuf::from(os)
}

/// Strip `.001` suffix if caller passed a first-volume path as output target.
pub fn strip_split_suffix(path: &Path) -> PathBuf {
    let s = path.to_string_lossy();
    if s.to_lowercase().ends_with(".001") {
        PathBuf::from(&s[..s.len() - 4])
    } else {
        path.to_path_buf()
    }
}

/// Collect sequential split parts (`.001`, `.002`, ...) if `archive_path` is a `.001` multi-volume set.
pub fn collect_split_parts(archive_path: &Path) -> io::Result<Option<Vec<(PathBuf, u64)>>> {
    let name = archive_path
        .file_name()
        .and_then(|s| s.to_str())
        .unwrap_or("");
    if !name.to_lowercase().ends_with(".001") {
        return Ok(None);
    }

    let parent = archive_path.parent().unwrap_or_else(|| Path::new("."));
    let prefix = &name[..name.len() - 4];
    let mut parts = Vec::new();
    for idx in 1..=9999u32 {
        let candidate = parent.join(format!("{}.{:03}", prefix, idx));
        match fs::metadata(&candidate) {
            Ok(meta) if meta.is_file() => parts.push((candidate, meta.len())),
            _ => break,
        }
    }
    if parts.len() <= 1 {
        Ok(None)
    } else {
        Ok(Some(parts))
    }
}

/// Total logical byte length of an archive (summing all split volumes if multi-part).
pub fn archive_total_size(archive_path: &Path) -> u64 {
    if let Ok(Some(parts)) = collect_split_parts(archive_path) {
        parts.iter().map(|(_, len)| *len).sum()
    } else {
        fs::metadata(archive_path).map(|m| m.len()).unwrap_or(0)
    }
}

/// Attempt read-only memory mapping for unsplit single archive files >= 64 MB.
/// Returns `None` for smaller files, split archives, or if `mmap` fails (triggering `BufReader` fallback).
pub fn try_mmap_unsplit(path: &Path) -> Option<memmap2::Mmap> {
    if matches!(collect_split_parts(path), Ok(Some(_))) {
        return None;
    }
    let file = File::open(path).ok()?;
    let meta = file.metadata().ok()?;
    if !meta.is_file() || meta.len() < MMAP_THRESHOLD {
        return None;
    }
    // SAFETY: Mapped read-only for the duration of a single archive read operation;
    // any OS mapping failure returns `Err` and falls back to `BufReader<File>`.
    let mmap = unsafe { memmap2::Mmap::map(&file) }.ok()?;
    #[cfg(unix)]
    let _ = mmap.advise(memmap2::Advice::Random);
    Some(mmap)
}

/// Zero-copy-on-disk `Read + Seek` over split volumes (`.001`, `.002`, ...).
/// Avoids creating giant combined temporary files even on 10 GB - 100 GB archives.
pub struct SplittingReader {
    parts: Vec<PathBuf>,
    offsets: Vec<u64>,
    total_size: u64,
    logical_pos: u64,
    active_idx: Option<usize>,
    active_reader: Option<BufReader<File>>,
    buf_capacity: usize,
}

impl SplittingReader {
    pub fn open(parts: Vec<(PathBuf, u64)>) -> io::Result<Self> {
        if parts.is_empty() {
            return Err(io::Error::new(
                io::ErrorKind::InvalidInput,
                "Daftar volume split kosong",
            ));
        }
        let mut paths = Vec::with_capacity(parts.len());
        let mut offsets = Vec::with_capacity(parts.len());
        let mut total_size = 0u64;
        for (p, len) in parts {
            offsets.push(total_size);
            total_size = total_size.saturating_add(len);
            paths.push(p);
        }
        Ok(Self {
            parts: paths,
            offsets,
            total_size,
            logical_pos: 0,
            active_idx: None,
            active_reader: None,
            buf_capacity: adaptive_buf_size(total_size),
        })
    }

    pub fn total_size(&self) -> u64 {
        self.total_size
    }

    fn locate_part(&self, pos: u64) -> Option<(usize, u64)> {
        if pos >= self.total_size || self.offsets.is_empty() {
            return None;
        }
        let idx = self.offsets.partition_point(|&start| start <= pos).saturating_sub(1);
        Some((idx, pos - self.offsets[idx]))
    }

    fn ensure_active(&mut self, part_idx: usize, local_offset: u64) -> io::Result<&mut BufReader<File>> {
        if self.active_idx != Some(part_idx) {
            self.active_reader = None;
            let file = open_sequential(&self.parts[part_idx])?;
            let mut reader = BufReader::with_capacity(self.buf_capacity, file);
            if local_offset > 0 {
                reader.seek(SeekFrom::Start(local_offset))?;
            }
            self.active_idx = Some(part_idx);
            self.active_reader = Some(reader);
        } else if let Some(reader) = self.active_reader.as_mut() {
            let cur_local = reader.stream_position()?;
            if cur_local != local_offset {
                reader.seek(SeekFrom::Start(local_offset))?;
            }
        }
        Ok(self.active_reader.as_mut().expect("active reader set"))
    }
}

impl Read for SplittingReader {
    fn read(&mut self, buf: &mut [u8]) -> io::Result<usize> {
        if buf.is_empty() || self.logical_pos >= self.total_size {
            return Ok(0);
        }
        let mut total_read = 0usize;
        while total_read < buf.len() && self.logical_pos < self.total_size {
            let Some((part_idx, local_offset)) = self.locate_part(self.logical_pos) else {
                break;
            };
            let part_end = if part_idx + 1 < self.offsets.len() {
                self.offsets[part_idx + 1]
            } else {
                self.total_size
            };
            let part_remaining = (part_end - self.logical_pos) as usize;
            let to_read = (buf.len() - total_read).min(part_remaining);
            if to_read == 0 {
                break;
            }
            let reader = self.ensure_active(part_idx, local_offset)?;
            let n = reader.read(&mut buf[total_read..total_read + to_read])?;
            if n == 0 {
                break;
            }
            total_read += n;
            self.logical_pos += n as u64;
        }
        Ok(total_read)
    }
}

impl Seek for SplittingReader {
    fn seek(&mut self, pos: SeekFrom) -> io::Result<u64> {
        let new_pos: i128 = match pos {
            SeekFrom::Start(n) => n as i128,
            SeekFrom::Current(d) => self.logical_pos as i128 + d as i128,
            SeekFrom::End(d) => self.total_size as i128 + d as i128,
        };
        if new_pos < 0 {
            return Err(io::Error::new(
                io::ErrorKind::InvalidInput,
                "Seek sebelum awal arsip split",
            ));
        }
        self.logical_pos = new_pos as u64;
        Ok(self.logical_pos)
    }
}

/// Unified `Read + Seek` over either a single archive file or a split volume set.
pub enum ArchiveReader {
    Single(BufReader<File>),
    Split(SplittingReader),
}

impl ArchiveReader {
    pub fn open(archive_path: &Path) -> io::Result<(Self, u64)> {
        if let Some(parts) = collect_split_parts(archive_path)? {
            let reader = SplittingReader::open(parts)?;
            let total = reader.total_size();
            Ok((ArchiveReader::Split(reader), total))
        } else {
            let file = open_sequential(archive_path)?;
            let len = file.metadata().map(|m| m.len()).unwrap_or(0);
            let buf_cap = adaptive_buf_size(len);
            Ok((ArchiveReader::Single(BufReader::with_capacity(buf_cap, file)), len))
        }
    }
}

impl Read for ArchiveReader {
    fn read(&mut self, buf: &mut [u8]) -> io::Result<usize> {
        match self {
            ArchiveReader::Single(r) => r.read(buf),
            ArchiveReader::Split(r) => r.read(buf),
        }
    }
}

impl Seek for ArchiveReader {
    fn seek(&mut self, pos: SeekFrom) -> io::Result<u64> {
        match self {
            ArchiveReader::Single(r) => r.seek(pos),
            ArchiveReader::Split(r) => r.seek(pos),
        }
    }
}

/// Single-pass `Write + Seek` streaming directly into `.001`, `.002`, `.003` volume files
/// (via atomic `.rprtmp` parts) without writing a temporary monolithic archive first.
pub struct SplittingWriter {
    base_path: PathBuf,
    part_size: u64,
    buf_capacity: usize,
    logical_pos: u64,
    total_len: u64,
    active_idx: Option<usize>,
    active_writer: Option<BufWriter<File>>,
    parts_tmp: Vec<PathBuf>,
    committed: bool,
}

impl SplittingWriter {
    pub fn new(base_path: &Path, part_size: u64, buf_capacity: usize) -> io::Result<Self> {
        let clamped_part = part_size.max(4096);
        let clamped_buf = buf_capacity.min(clamped_part as usize).max(4096);
        Ok(Self {
            base_path: strip_split_suffix(base_path),
            part_size: clamped_part,
            buf_capacity: clamped_buf,
            logical_pos: 0,
            total_len: 0,
            active_idx: None,
            active_writer: None,
            parts_tmp: Vec::new(),
            committed: false,
        })
    }

    fn tmp_part_path(&self, idx_0_based: usize) -> PathBuf {
        let final_part = split_part_path(&self.base_path, idx_0_based + 1);
        temp_path_for(&final_part)
    }

    fn ensure_parts_through(&mut self, target_idx: usize) -> io::Result<()> {
        while self.parts_tmp.len() <= target_idx {
            let idx = self.parts_tmp.len();
            let tmp_path = self.tmp_part_path(idx);
            let f = OpenOptions::new()
                .create(true)
                .truncate(true)
                .read(true)
                .write(true)
                .open(&tmp_path)?;
            advise_sequential(&f);
            if idx < target_idx {
                f.set_len(self.part_size)?;
            }
            self.parts_tmp.push(tmp_path);
        }
        Ok(())
    }

    fn open_part_at(&mut self, part_idx: usize, offset_in_part: u64) -> io::Result<()> {
        if self.active_idx == Some(part_idx) {
            if let Some(w) = self.active_writer.as_mut() {
                if w.stream_position()? != offset_in_part {
                    w.seek(SeekFrom::Start(offset_in_part))?;
                }
                return Ok(());
            }
        }
        self.close_active()?;
        self.ensure_parts_through(part_idx)?;
        let f = OpenOptions::new()
            .create(true)
            .read(true)
            .write(true)
            .open(&self.parts_tmp[part_idx])?;
        advise_sequential(&f);
        let mut w = BufWriter::with_capacity(self.buf_capacity, f);
        if offset_in_part > 0 {
            w.seek(SeekFrom::Start(offset_in_part))?;
        }
        self.active_idx = Some(part_idx);
        self.active_writer = Some(w);
        Ok(())
    }

    fn close_active(&mut self) -> io::Result<()> {
        if let Some(mut w) = self.active_writer.take() {
            w.flush()?;
        }
        self.active_idx = None;
        Ok(())
    }

    /// Flush, sync, and atomically rename temporary volume files to final paths.
    pub fn commit(mut self, single_target_override: Option<&Path>) -> io::Result<(Vec<PathBuf>, u64)> {
        if let Some(mut w) = self.active_writer.take() {
            w.flush()?;
            w.get_ref().sync_all()?;
        }
        self.active_idx = None;
        if self.parts_tmp.is_empty() {
            self.ensure_parts_through(0)?;
        }

        let mut finals = Vec::with_capacity(self.parts_tmp.len());
        if self.parts_tmp.len() == 1 {
            if let Some(single_path) = single_target_override {
                if single_path.exists() {
                    let _ = fs::remove_file(single_path);
                }
                fs::rename(&self.parts_tmp[0], single_path)?;
                finals.push(single_path.to_path_buf());
                self.committed = true;
                return Ok((finals, self.total_len));
            }
        }

        for (i, tmp) in self.parts_tmp.iter().enumerate() {
            let final_path = split_part_path(&self.base_path, i + 1);
            if final_path.exists() {
                let _ = fs::remove_file(&final_path);
            }
            fs::rename(tmp, &final_path)?;
            finals.push(final_path);
        }
        self.committed = true;
        Ok((finals, self.total_len))
    }

    pub fn cleanup_files(&mut self) {
        self.active_writer = None;
        self.active_idx = None;
        for tmp in &self.parts_tmp {
            let _ = fs::remove_file(tmp);
        }
    }
}

impl Drop for SplittingWriter {
    fn drop(&mut self) {
        if !self.committed {
            self.cleanup_files();
        }
    }
}

impl Write for SplittingWriter {
    fn write(&mut self, buf: &[u8]) -> io::Result<usize> {
        if buf.is_empty() {
            return Ok(0);
        }
        let mut remaining = buf;
        while !remaining.is_empty() {
            let part_idx = (self.logical_pos / self.part_size) as usize;
            let offset_in_part = self.logical_pos % self.part_size;
            let room = (self.part_size - offset_in_part) as usize;
            let to_write = remaining.len().min(room);

            self.open_part_at(part_idx, offset_in_part)?;
            let w = self.active_writer.as_mut().expect("active writer");
            w.write_all(&remaining[..to_write])?;

            self.logical_pos += to_write as u64;
            if self.logical_pos > self.total_len {
                self.total_len = self.logical_pos;
            }
            remaining = &remaining[to_write..];

            if self.logical_pos % self.part_size == 0 {
                self.close_active()?;
            }
        }
        Ok(buf.len())
    }

    fn flush(&mut self) -> io::Result<()> {
        if let Some(w) = self.active_writer.as_mut() {
            w.flush()?;
        }
        Ok(())
    }
}

impl Seek for SplittingWriter {
    fn seek(&mut self, pos: SeekFrom) -> io::Result<u64> {
        let new_pos: i128 = match pos {
            SeekFrom::Start(n) => n as i128,
            SeekFrom::Current(d) => self.logical_pos as i128 + d as i128,
            SeekFrom::End(d) => self.total_len as i128 + d as i128,
        };
        if new_pos < 0 {
            return Err(io::Error::new(
                io::ErrorKind::InvalidInput,
                "Seek sebelum awal arsip split",
            ));
        }
        let new_pos = new_pos as u64;
        if new_pos != self.logical_pos {
            let target_part = (new_pos / self.part_size) as usize;
            if self.active_idx == Some(target_part) && new_pos <= self.total_len {
                if let Some(w) = self.active_writer.as_mut() {
                    w.flush()?;
                    w.seek(SeekFrom::Start(new_pos % self.part_size))?;
                }
            } else {
                self.close_active()?;
            }
            self.logical_pos = new_pos;
        }
        Ok(self.logical_pos)
    }
}

/// Unified atomic `Write + Seek` target supporting both single-file and split-volume outputs.
pub enum ArchiveOutputWriter {
    Single {
        writer: Option<BufWriter<File>>,
        tmp_path: PathBuf,
        final_path: PathBuf,
        committed: bool,
    },
    Split(Option<SplittingWriter>),
}

impl ArchiveOutputWriter {
    pub fn new(
        output_path: &Path,
        split_size_bytes: Option<u64>,
        buf_capacity: usize,
    ) -> io::Result<Self> {
        if let Some(part_size) = split_size_bytes.filter(|&s| s > 0) {
            Ok(Self::Split(Some(SplittingWriter::new(
                output_path,
                part_size,
                buf_capacity,
            )?)))
        } else {
            let tmp_path = temp_path_for(output_path);
            let file = OpenOptions::new()
                .create(true)
                .truncate(true)
                .read(true)
                .write(true)
                .open(&tmp_path)?;
            advise_sequential(&file);
            Ok(Self::Single {
                writer: Some(BufWriter::with_capacity(buf_capacity, file)),
                tmp_path,
                final_path: output_path.to_path_buf(),
                committed: false,
            })
        }
    }

    pub fn commit(mut self) -> io::Result<(Vec<PathBuf>, u64)> {
        match &mut self {
            ArchiveOutputWriter::Single {
                writer,
                tmp_path,
                final_path,
                committed,
            } => {
                if let Some(mut w) = writer.take() {
                    w.flush()?;
                    w.get_ref().sync_all()?;
                }
                if final_path.exists() {
                    let _ = fs::remove_file(&*final_path);
                }
                fs::rename(&*tmp_path, &*final_path)?;
                let size = fs::metadata(&*final_path).map(|m| m.len()).unwrap_or(0);
                *committed = true;
                Ok((vec![final_path.clone()], size))
            }
            ArchiveOutputWriter::Split(sw_opt) => {
                let sw = sw_opt.take().expect("splitting writer active");
                // Keep .001 when caller explicitly asked for split volumes
                sw.commit(None)
            }
        }
    }
}

impl Drop for ArchiveOutputWriter {
    fn drop(&mut self) {
        match self {
            ArchiveOutputWriter::Single {
                writer,
                tmp_path,
                committed,
                ..
            } => {
                if !*committed {
                    *writer = None;
                    let _ = fs::remove_file(&*tmp_path);
                }
            }
            ArchiveOutputWriter::Split(sw_opt) => {
                drop(sw_opt.take());
            }
        }
    }
}

impl Write for ArchiveOutputWriter {
    fn write(&mut self, buf: &[u8]) -> io::Result<usize> {
        match self {
            ArchiveOutputWriter::Single { writer, .. } => {
                writer.as_mut().expect("writer active").write(buf)
            }
            ArchiveOutputWriter::Split(sw) => sw.as_mut().expect("splitting writer active").write(buf),
        }
    }

    fn flush(&mut self) -> io::Result<()> {
        match self {
            ArchiveOutputWriter::Single { writer, .. } => {
                if let Some(w) = writer.as_mut() {
                    w.flush()
                } else {
                    Ok(())
                }
            }
            ArchiveOutputWriter::Split(sw) => {
                if let Some(w) = sw.as_mut() {
                    w.flush()
                } else {
                    Ok(())
                }
            }
        }
    }
}

impl Seek for ArchiveOutputWriter {
    fn seek(&mut self, pos: SeekFrom) -> io::Result<u64> {
        match self {
            ArchiveOutputWriter::Single { writer, .. } => {
                writer.as_mut().expect("writer active").seek(pos)
            }
            ArchiveOutputWriter::Split(sw) => sw.as_mut().expect("splitting writer active").seek(pos),
        }
    }
}

/// Pure-Rust streaming Zstandard `Write` encoder wrapping `rusty_zstd::Compressor`.
pub struct ZstdStreamEncoder<W: Write> {
    inner: W,
    compressor: Compressor,
    out_buf: Vec<u8>,
}

impl<W: Write> ZstdStreamEncoder<W> {
    pub fn new(inner: W, level: i32) -> io::Result<Self> {
        let compressor = Compressor::new(level)
            .map_err(|e| io::Error::new(io::ErrorKind::InvalidInput, format!("{:?}", e)))?;
        let out_size = rusty_zstd::compress_stream_out_size().max(128 * 1024);
        Ok(Self {
            inner,
            compressor,
            out_buf: vec![0u8; out_size],
        })
    }

    pub fn finish(mut self) -> io::Result<W> {
        loop {
            let status = self
                .compressor
                .stream(&[], &mut self.out_buf, Flush::End)
                .map_err(|e| io::Error::new(io::ErrorKind::Other, format!("{:?}", e)))?;
            if status.output_produced > 0 {
                self.inner.write_all(&self.out_buf[..status.output_produced])?;
            }
            if status.done {
                break;
            }
        }
        self.inner.flush()?;
        Ok(self.inner)
    }
}

impl<W: Write> Write for ZstdStreamEncoder<W> {
    fn write(&mut self, buf: &[u8]) -> io::Result<usize> {
        const CHUNK: usize = 128 * 1024;
        for chunk in buf.chunks(CHUNK) {
            let mut status = self
                .compressor
                .stream(chunk, &mut self.out_buf, Flush::Continue)
                .map_err(|e| io::Error::new(io::ErrorKind::Other, format!("{:?}", e)))?;
            if status.output_produced > 0 {
                self.inner.write_all(&self.out_buf[..status.output_produced])?;
            }
            while status.output_produced == self.out_buf.len() {
                status = self
                    .compressor
                    .stream(&[], &mut self.out_buf, Flush::Continue)
                    .map_err(|e| io::Error::new(io::ErrorKind::Other, format!("{:?}", e)))?;
                if status.output_produced > 0 {
                    self.inner.write_all(&self.out_buf[..status.output_produced])?;
                }
            }
        }
        Ok(buf.len())
    }

    fn flush(&mut self) -> io::Result<()> {
        loop {
            let status = self
                .compressor
                .stream(&[], &mut self.out_buf, Flush::Flush)
                .map_err(|e| io::Error::new(io::ErrorKind::Other, format!("{:?}", e)))?;
            if status.output_produced > 0 {
                self.inner.write_all(&self.out_buf[..status.output_produced])?;
            }
            if status.output_produced < self.out_buf.len() {
                break;
            }
        }
        self.inner.flush()
    }
}

/// Pure-Rust streaming Zstandard `Read` decoder wrapping `rusty_zstd::Decompressor`.
pub struct ZstdStreamDecoder<R: Read> {
    inner: R,
    decompressor: Decompressor,
    in_buf: Vec<u8>,
    eof: bool,
    done: bool,
}

impl<R: Read> ZstdStreamDecoder<R> {
    pub fn new(inner: R) -> Self {
        let in_size = rusty_zstd::decompress_stream_in_size().max(128 * 1024);
        Self {
            inner,
            decompressor: Decompressor::new(),
            in_buf: vec![0u8; in_size],
            eof: false,
            done: false,
        }
    }
}

impl<R: Read> Read for ZstdStreamDecoder<R> {
    fn read(&mut self, buf: &mut [u8]) -> io::Result<usize> {
        if buf.is_empty() || self.done {
            return Ok(0);
        }
        loop {
            let n_in = if !self.eof {
                let n = self.inner.read(&mut self.in_buf)?;
                if n == 0 {
                    self.eof = true;
                }
                n
            } else {
                0
            };

            let status = self
                .decompressor
                .stream(&self.in_buf[..n_in], buf, self.eof)
                .map_err(|e| io::Error::new(io::ErrorKind::InvalidData, format!("{:?}", e)))?;

            if status.done {
                self.done = true;
            }
            if status.output_produced > 0 {
                return Ok(status.output_produced);
            }
            if self.done || (self.eof && n_in == 0) {
                return Ok(0);
            }
        }
    }
}
