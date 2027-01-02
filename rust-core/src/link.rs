use std::collections::HashSet;
use std::fs::{self, File, OpenOptions};
use std::io::{self, BufReader, BufWriter, Read, Seek, SeekFrom, Write};
use std::net::{IpAddr, SocketAddr, TcpListener, TcpStream, ToSocketAddrs, UdpSocket};
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicBool, AtomicU64, Ordering};
use std::sync::{Arc, Mutex, OnceLock, RwLock};
use std::thread::{self, JoinHandle};
use std::time::{Duration, Instant, SystemTime, UNIX_EPOCH};

use anyhow::{anyhow, Context, Result};
use chacha20poly1305::aead::{AeadInPlace, KeyInit};
use chacha20poly1305::{XChaCha20Poly1305, XNonce};
use serde::{Deserialize, Serialize};
use walkdir::WalkDir;

use crate::archive::{self, CANCELLED_ERR_MARKER};
use crate::format::{sanitize_segment, ArchiveFormat};
use crate::models::{ArchiveEntry, CompressionMode};
pub use crate::models::ProgressCallback;
use crate::p2p::{self, P2pServerHandle, P2pStream};
pub use crate::p2p::{format_p2p_addr, is_p2p_addr, reset_p2p_client, P2P_ALPN};
use crate::rzx;
use crate::stream_io::{advise_sequential, open_sequential, temp_path_for};

pub const DEFAULT_LINK_PORT: u16 = 47821;
pub const DEFAULT_DISCOVERY_PORT: u16 = 47822;
pub const DEFAULT_USB_REVERSE_PORT: u16 = 47823;

const LINK_PROTOCOL_VERSION: u16 = 1;
const DISCOVERY_MAGIC: &[u8] = b"RZY_DISCOVER_V1";
const SESSION_KEY_CONTEXT: &str = "RustyZip-Link-v1-Session";
const PIN_BOOTSTRAP_CONTEXT: &str = "RustyZip-Link-v1-PinBootstrap";
const DEVICE_ID_CONTEXT: &str = "RustyZip-Link-v1-DeviceId";
const NONCE_LEN: usize = 24;
const STREAM_CHUNK_SIZE: usize = 512 * 1024;
const MAX_FRAME_BYTES: usize = 64 * 1024 * 1024;
const MAX_TRANSFER_HISTORY: usize = 200;
const MAX_REMOTE_DIR_ENTRIES: usize = 2000;
const HANDSHAKE_TIMEOUT: Duration = Duration::from_secs(10);
const IO_TIMEOUT: Duration = Duration::from_secs(90);
const MAX_TRANSFER_RETRIES: u32 = 6;
const ACCEPT_POLL_INTERVAL: Duration = Duration::from_millis(75);
const DISCOVERY_READ_TIMEOUT: Duration = Duration::from_millis(150);

static NEXT_ID_COUNTER: AtomicU64 = AtomicU64::new(1);
static GLOBAL_SERVER: OnceLock<Mutex<Option<LinkServer>>> = OnceLock::new();

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct PairingInfo {
    pub version: u16,
    pub device_id: String,
    pub device_name: String,
    pub lan_addrs: Vec<String>,
    pub usb_addr: String,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub tailscale_ip: Option<String>,
    pub port: u16,
    pub pin: String,
    pub secret_hex: String,
    pub p2p_enabled: bool,
    #[serde(default)]
    pub p2p_node_id: String,
    #[serde(default)]
    pub p2p_relay_url: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct DiscoveredDevice {
    pub device_id: String,
    pub device_name: String,
    pub addr: String,
    pub port: u16,
    pub route: String,
}

fn default_true() -> bool {
    true
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", default)]
pub struct LinkConfig {
    pub device_name: String,
    pub save_dir: String,
    pub shared_archive_dirs: Vec<String>,
    pub auto_accept: bool,
    pub auto_pack_rzx: bool,
    pub allow_lan: bool,
    pub allow_usb: bool,
    pub allow_p2p: bool,
    #[serde(default = "default_true")]
    pub allow_full_browse: bool,
    #[serde(default)]
    pub allow_remote_delete: bool,
    pub pin: String,
    pub secret_hex: String,
}

impl Default for LinkConfig {
    fn default() -> Self {
        Self {
            device_name: "RustyZip Device".to_string(),
            save_dir: String::new(),
            shared_archive_dirs: Vec::new(),
            auto_accept: true,
            auto_pack_rzx: true,
            allow_lan: true,
            allow_usb: true,
            allow_p2p: true,
            allow_full_browse: true,
            allow_remote_delete: false,
            pin: String::new(),
            secret_hex: String::new(),
        }
    }
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct TransferRecord {
    pub id: String,
    pub direction: String,
    pub peer_name: String,
    pub file_name: String,
    pub saved_path: Option<String>,
    pub total_bytes: u64,
    pub transferred_bytes: u64,
    pub speed_bytes_per_sec: u64,
    pub status: String,
    pub route: String,
    pub timestamp_ms: u64,
    pub error: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct RemoteArchiveItem {
    pub name: String,
    pub path: String,
    pub size_bytes: u64,
    pub format: String,
    pub modified_ms: u64,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct RemoteDriveItem {
    pub name: String,
    pub path: String,
    pub kind: String, // "drive" | "shortcut"
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct RemoteFsEntry {
    pub name: String,
    pub path: String,
    pub is_dir: bool,
    pub size_bytes: u64,
    pub modified_ms: u64,
    pub is_archive: bool,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct TrustedPeer {
    pub device_id: String,
    pub device_name: String,
    pub last_addr: String,
    pub last_route: String,
    pub paired_at_ms: u64,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct LinkStatusSnapshot {
    pub running: bool,
    pub port: u16,
    pub pairing_info: PairingInfo,
    pub trusted_peers: Vec<TrustedPeer>,
    pub transfers: Vec<TransferRecord>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", tag = "type")]
pub enum LinkEvent {
    PeerPaired(TrustedPeer),
    TransferStarted(TransferRecord),
    TransferProgress(TransferRecord),
    TransferCompleted(TransferRecord),
    TransferFailed(TransferRecord),
    ServerStopped,
}

#[derive(Debug, Serialize, Deserialize)]
#[serde(tag = "op", rename_all = "camelCase")]
enum RpcRequest {
    Pair {
        device_id: String,
        device_name: String,
        pin: String,
        #[serde(default)]
        route: Option<String>,
    },
    Ping,
    SendFile {
        file_name: String,
        total_bytes: u64,
        blake3_hex: String,
        peer_name: String,
        #[serde(default)]
        route: Option<String>,
        #[serde(default)]
        allow_resume: bool,
        #[serde(default)]
        dest_dir: Option<String>,
    },
    ListSharedArchives,
    ListRemoteDrives,
    ListRemoteDir {
        path: String,
    },
    DownloadRemoteFile {
        path: String,
        #[serde(default)]
        offset: u64,
    },
    RemoteMkdir {
        parent_dir: String,
        name: String,
    },
    RemoteRename {
        path: String,
        new_name: String,
    },
    RemoteDelete {
        path: String,
    },
    RemoteCompress {
        paths: Vec<String>,
        output_path: String,
        format: String,
        #[serde(default)]
        mode: u8,
    },
    CreateShareLink {
        paths: Vec<String>,
        expires_in_secs: u64,
        #[serde(default)]
        password: Option<String>,
    },
    PeekArchive {
        archive_path: String,
        #[serde(default)]
        password: Option<String>,
    },
    PullRemoteEntry {
        archive_path: String,
        entry_path: String,
        #[serde(default)]
        password: Option<String>,
        #[serde(default)]
        offset: u64,
    },
    /// Low-latency encrypted remote mouse/keyboard/media input (fire-and-forget).
    RemoteInput {
        kind: String,
        #[serde(default)]
        dx: i32,
        #[serde(default)]
        dy: i32,
        #[serde(default)]
        button: Option<String>,
        #[serde(default)]
        text: Option<String>,
        #[serde(default)]
        key: Option<String>,
    },
    GetDisplayMode,
    SetPhoneDisplayMode {
        enabled: bool,
        #[serde(default)]
        width: u32,
        #[serde(default)]
        height: u32,
        /// Screen of the viewing phone/tablet; drives the Touch Profile on the PC.
        #[serde(default, skip_serializing_if = "Option::is_none")]
        device: Option<crate::touch_profile::TouchDevice>,
    },
    OpenRemoteFileOnPc {
        path: String,
    },
    PowerAction {
        action: String,
    },
}

#[derive(Debug, Serialize, Deserialize)]
#[serde(tag = "status", rename_all = "camelCase")]
enum RpcResponse {
    PairOk {
        device_id: String,
        device_name: String,
        secret_hex: String,
    },
    PingOk {
        device_name: String,
        device_id: String,
        version: u16,
        shared_archive_count: usize,
    },
    Ready,
    ReadyAt {
        resume_offset: u64,
    },
    SendFileOk {
        saved_path: String,
        bytes_received: u64,
        peer_name: String,
    },
    ArchiveList {
        items: Vec<RemoteArchiveItem>,
    },
    ArchiveEntries {
        entries: Vec<ArchiveEntry>,
    },
    PullEntryHeader {
        file_name: String,
        total_bytes: u64,
        blake3_hex: String,
    },
    RemoteDrives {
        drives: Vec<RemoteDriveItem>,
    },
    RemoteDirEntries {
        entries: Vec<RemoteFsEntry>,
    },
    FileHeader {
        file_name: String,
        total_bytes: u64,
        blake3_hex: String,
    },
    RemoteFsOk {
        result_path: String,
        #[serde(default, skip_serializing_if = "Option::is_none")]
        message: Option<String>,
        #[serde(default, skip_serializing_if = "Option::is_none")]
        size_bytes: Option<u64>,
    },
    DisplayModeOk {
        #[serde(rename = "displayStatus")]
        status: crate::display::DisplayModeStatus,
    },
    OpenFileOk {
        path: String,
        message: String,
    },
    PowerActionOk {
        action: String,
        message: String,
    },
    Error {
        message: String,
    },
}

#[derive(Clone, Copy, PartialEq, Eq)]
enum Direction {
    ClientToServer,
    ServerToClient,
}

enum FrameRead {
    Data(Vec<u8>),
    Eof,
}

enum LinkStream {
    Tcp(TcpStream),
    P2p(P2pStream),
}

impl LinkStream {
    fn prepare_handshake(&mut self, timeout: Duration) {
        match self {
            LinkStream::Tcp(s) => {
                let _ = s.set_nonblocking(false);
                let _ = s.set_nodelay(true);
                enable_tcp_keepalive(s);
                let _ = s.set_read_timeout(Some(timeout));
                let _ = s.set_write_timeout(Some(timeout));
            }
            LinkStream::P2p(s) => {
                s.set_read_timeout(Some(timeout));
                s.set_write_timeout(Some(timeout));
            }
        }
    }

    fn set_io_timeouts(&mut self, timeout: Duration) {
        match self {
            LinkStream::Tcp(s) => {
                let _ = s.set_read_timeout(Some(timeout));
                let _ = s.set_write_timeout(Some(timeout));
            }
            LinkStream::P2p(s) => {
                s.set_read_timeout(Some(timeout));
                s.set_write_timeout(Some(timeout));
            }
        }
    }

    fn peer_ip(&self) -> Option<IpAddr> {
        match self {
            LinkStream::Tcp(s) => s.peer_addr().ok().map(|a| a.ip()),
            LinkStream::P2p(_) => None,
        }
    }
}

impl Read for LinkStream {
    fn read(&mut self, buf: &mut [u8]) -> io::Result<usize> {
        match self {
            LinkStream::Tcp(s) => s.read(buf),
            LinkStream::P2p(s) => s.read(buf),
        }
    }
}

impl Write for LinkStream {
    fn write(&mut self, buf: &[u8]) -> io::Result<usize> {
        match self {
            LinkStream::Tcp(s) => s.write(buf),
            LinkStream::P2p(s) => s.write(buf),
        }
    }

    fn write_all(&mut self, buf: &[u8]) -> io::Result<()> {
        match self {
            LinkStream::Tcp(s) => s.write_all(buf),
            LinkStream::P2p(s) => s.write_all(buf),
        }
    }

    fn flush(&mut self) -> io::Result<()> {
        match self {
            LinkStream::Tcp(s) => s.flush(),
            LinkStream::P2p(s) => s.flush(),
        }
    }
}

#[derive(Clone, Debug)]
struct PeerOrigin {
    addr_label: String,
    default_route: String,
}

impl PeerOrigin {
    fn from_tcp(peer_addr: SocketAddr) -> Self {
        let route = if peer_addr.ip().is_loopback() {
            "usb"
        } else {
            "lan"
        };
        Self {
            addr_label: peer_addr.ip().to_string(),
            default_route: route.to_string(),
        }
    }

    fn from_p2p(node_id: String) -> Self {
        Self {
            addr_label: format!("p2p://{}", node_id),
            default_route: "p2p".to_string(),
        }
    }
}

struct EncryptedChannel {
    stream: LinkStream,
    cipher: XChaCha20Poly1305,
    send_dir: Direction,
    recv_dir: Direction,
    send_seq: u64,
    recv_seq: u64,
}

impl EncryptedChannel {
    fn connect(addr: &str, shared_secret: &[u8]) -> Result<Self> {
        let mut stream = if p2p::is_p2p_addr(addr) {
            LinkStream::P2p(p2p::p2p_connect(addr, HANDSHAKE_TIMEOUT)?)
        } else {
            LinkStream::Tcp(connect_with_timeout(addr, HANDSHAKE_TIMEOUT)?)
        };
        stream.prepare_handshake(HANDSHAKE_TIMEOUT);

        let mut client_nonce = [0u8; NONCE_LEN];
        getrandom::fill(&mut client_nonce)
            .map_err(|e| anyhow!("Gagal membuat nonce acak client: {}", e))?;

        stream.write_all(&client_nonce)?;
        stream.flush()?;

        let mut server_nonce = [0u8; NONCE_LEN];
        stream
            .read_exact(&mut server_nonce)
            .context("Gagal membaca server_nonce saat handshake")?;

        stream.set_io_timeouts(IO_TIMEOUT);

        let cipher = derive_session_cipher(shared_secret, &client_nonce, &server_nonce);
        Ok(Self {
            stream,
            cipher,
            send_dir: Direction::ClientToServer,
            recv_dir: Direction::ServerToClient,
            send_seq: 0,
            recv_seq: 0,
        })
    }

    fn accept_handshake(mut stream: LinkStream) -> Result<(LinkStream, [u8; NONCE_LEN], [u8; NONCE_LEN])> {
        stream.prepare_handshake(HANDSHAKE_TIMEOUT);

        let mut client_nonce = [0u8; NONCE_LEN];
        stream.read_exact(&mut client_nonce)?;

        let mut server_nonce = [0u8; NONCE_LEN];
        getrandom::fill(&mut server_nonce)
            .map_err(|e| anyhow!("Gagal membuat server_nonce: {}", e))?;

        stream.write_all(&server_nonce)?;
        stream.flush()?;

        stream.set_io_timeouts(IO_TIMEOUT);
        Ok((stream, client_nonce, server_nonce))
    }

    fn from_server_handshake(
        stream: LinkStream,
        shared_secret: &[u8],
        client_nonce: &[u8; NONCE_LEN],
        server_nonce: &[u8; NONCE_LEN],
    ) -> Self {
        let cipher = derive_session_cipher(shared_secret, client_nonce, server_nonce);
        Self {
            stream,
            cipher,
            send_dir: Direction::ServerToClient,
            recv_dir: Direction::ClientToServer,
            send_seq: 0,
            recv_seq: 0,
        }
    }

    fn write_frame(&mut self, plaintext: &[u8]) -> Result<()> {
        let nonce = frame_nonce(self.send_dir, self.send_seq);
        let aad = self.send_seq.to_le_bytes();
        let mut buf = Vec::with_capacity(plaintext.len() + 16);
        buf.extend_from_slice(plaintext);
        self.cipher
            .encrypt_in_place(&nonce, &aad, &mut buf)
            .map_err(|e| anyhow!("Gagal enkripsi frame Link: {}", e))?;

        let frame_len = u32::try_from(buf.len())
            .map_err(|_| anyhow!("Ukuran frame terenkripsi melebihi u32"))?;
        self.stream.write_all(&frame_len.to_le_bytes())?;
        self.stream.write_all(&buf)?;
        self.send_seq = self
            .send_seq
            .checked_add(1)
            .ok_or_else(|| anyhow!("Sequence frame kirim overflow"))?;
        Ok(())
    }

    fn flush(&mut self) -> Result<()> {
        self.stream.flush()?;
        Ok(())
    }

    fn read_raw_frame(&mut self) -> Result<FrameRead> {
        let mut len_bytes = [0u8; 4];
        match self.stream.read_exact(&mut len_bytes) {
            Ok(()) => {}
            Err(e) if e.kind() == io::ErrorKind::UnexpectedEof => return Ok(FrameRead::Eof),
            Err(e) => return Err(e.into()),
        }
        let len = u32::from_le_bytes(len_bytes) as usize;
        if len < 16 || len > MAX_FRAME_BYTES {
            anyhow::bail!("Ukuran frame Link tidak valid: {} byte", len);
        }
        let mut buf = vec![0u8; len];
        self.stream.read_exact(&mut buf)?;
        Ok(FrameRead::Data(buf))
    }

    fn decrypt_raw_frame(&mut self, mut buf: Vec<u8>) -> Result<Vec<u8>> {
        let nonce = frame_nonce(self.recv_dir, self.recv_seq);
        let aad = self.recv_seq.to_le_bytes();
        self.cipher
            .decrypt_in_place(&nonce, &aad, &mut buf)
            .map_err(|_| anyhow!("Autentikasi frame Link gagal (secret tidak cocok atau data rusak)"))?;
        self.recv_seq = self
            .recv_seq
            .checked_add(1)
            .ok_or_else(|| anyhow!("Sequence frame terima overflow"))?;
        Ok(buf)
    }

    fn read_frame(&mut self) -> Result<FrameRead> {
        match self.read_raw_frame()? {
            FrameRead::Eof => Ok(FrameRead::Eof),
            FrameRead::Data(raw) => Ok(FrameRead::Data(self.decrypt_raw_frame(raw)?)),
        }
    }

    fn write_json<T: Serialize>(&mut self, msg: &T) -> Result<()> {
        let payload = serde_json::to_vec(msg)?;
        self.write_frame(&payload)?;
        self.flush()
    }

    fn read_json<T: for<'de> Deserialize<'de>>(&mut self) -> Result<Option<T>> {
        match self.read_frame()? {
            FrameRead::Eof => Ok(None),
            FrameRead::Data(bytes) => {
                let parsed = serde_json::from_slice(&bytes)
                    .context("Payload RPC Link tidak valid")?;
                Ok(Some(parsed))
            }
        }
    }
}

fn derive_session_cipher(
    shared_secret: &[u8],
    client_nonce: &[u8; NONCE_LEN],
    server_nonce: &[u8; NONCE_LEN],
) -> XChaCha20Poly1305 {
    let mut ikm = Vec::with_capacity(shared_secret.len() + NONCE_LEN * 2);
    ikm.extend_from_slice(shared_secret);
    ikm.extend_from_slice(client_nonce);
    ikm.extend_from_slice(server_nonce);
    let mut key = blake3::derive_key(SESSION_KEY_CONTEXT, &ikm);
    ikm.fill(0);
    let cipher = XChaCha20Poly1305::new((&key).into());
    key.fill(0);
    cipher
}

fn frame_nonce(dir: Direction, seq: u64) -> XNonce {
    let mut n = [0u8; NONCE_LEN];
    match dir {
        Direction::ClientToServer => n[0..4].copy_from_slice(b"RZYC"),
        Direction::ServerToClient => n[0..4].copy_from_slice(b"RZYS"),
    }
    n[4..12].copy_from_slice(&seq.to_le_bytes());
    *XNonce::from_slice(&n)
}

fn pin_bootstrap_secret(pin: &str) -> [u8; 32] {
    blake3::derive_key(PIN_BOOTSTRAP_CONTEXT, pin.as_bytes())
}

fn derive_device_id(secret_bytes: &[u8]) -> String {
    let key = blake3::derive_key(DEVICE_ID_CONTEXT, secret_bytes);
    encode_hex(&key[..12])
}

fn encode_hex(bytes: &[u8]) -> String {
    const HEX: &[u8; 16] = b"0123456789abcdef";
    let mut out = String::with_capacity(bytes.len() * 2);
    for &b in bytes {
        out.push(HEX[(b >> 4) as usize] as char);
        out.push(HEX[(b & 0x0F) as usize] as char);
    }
    out
}

fn decode_hex(hex_str: &str) -> Result<Vec<u8>> {
    let s = hex_str.trim();
    if s.is_empty() || s.len() % 2 != 0 {
        anyhow::bail!("secretHex harus berupa string hex dengan panjang genap dan tidak kosong");
    }
    let bytes = s.as_bytes();
    let mut out = Vec::with_capacity(bytes.len() / 2);
    for pair in bytes.chunks_exact(2) {
        let hi = hex_nibble(pair[0])
            .ok_or_else(|| anyhow!("secretHex mengandung karakter non-hex"))?;
        let lo = hex_nibble(pair[1])
            .ok_or_else(|| anyhow!("secretHex mengandung karakter non-hex"))?;
        out.push((hi << 4) | lo);
    }
    Ok(out)
}

fn hex_nibble(b: u8) -> Option<u8> {
    match b {
        b'0'..=b'9' => Some(b - b'0'),
        b'a'..=b'f' => Some(b - b'a' + 10),
        b'A'..=b'F' => Some(b - b'A' + 10),
        _ => None,
    }
}

fn generate_random_secret_hex() -> Result<String> {
    let mut bytes = [0u8; 32];
    getrandom::fill(&mut bytes).map_err(|e| anyhow!("Gagal membuat secret acak: {}", e))?;
    Ok(encode_hex(&bytes))
}

fn generate_random_pin() -> Result<String> {
    let mut bytes = [0u8; 4];
    getrandom::fill(&mut bytes).map_err(|e| anyhow!("Gagal membuat PIN acak: {}", e))?;
    let val = u32::from_le_bytes(bytes) % 1_000_000;
    Ok(format!("{:06}", val))
}

fn now_ms() -> u64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_millis() as u64)
        .unwrap_or(0)
}

fn next_unique_id(prefix: &str) -> String {
    let seq = NEXT_ID_COUNTER.fetch_add(1, Ordering::Relaxed);
    format!("{}_{}_{}", prefix, now_ms(), seq)
}

fn parse_socket_addrs(addr: &str) -> Result<Vec<SocketAddr>> {
    let trimmed = addr.trim();
    if trimmed.is_empty() {
        anyhow::bail!("Alamat peer kosong");
    }
    if let Ok(sa) = trimmed.parse::<SocketAddr>() {
        return Ok(vec![sa]);
    }
    if let Ok(ip) = trimmed.parse::<IpAddr>() {
        return Ok(vec![SocketAddr::new(ip, DEFAULT_LINK_PORT)]);
    }
    let with_port = if trimmed.contains(':') {
        trimmed.to_string()
    } else {
        format!("{}:{}", trimmed, DEFAULT_LINK_PORT)
    };
    let addrs: Vec<SocketAddr> = with_port
        .to_socket_addrs()
        .with_context(|| format!("Gagal resolve alamat peer '{}'", trimmed))?
        .collect();
    if addrs.is_empty() {
        anyhow::bail!("Tidak ada alamat IP yang valid untuk '{}'", trimmed);
    }
    Ok(addrs)
}

#[cfg(unix)]
fn enable_tcp_keepalive(stream: &TcpStream) {
    use std::os::unix::io::AsRawFd;
    let fd = stream.as_raw_fd();
    let one: libc::c_int = 1;
    unsafe {
        let _ = libc::setsockopt(
            fd,
            libc::SOL_SOCKET,
            libc::SO_KEEPALIVE,
            &one as *const libc::c_int as *const libc::c_void,
            std::mem::size_of::<libc::c_int>() as libc::socklen_t,
        );
    }
}

#[cfg(windows)]
fn enable_tcp_keepalive(stream: &TcpStream) {
    use std::os::windows::io::AsRawSocket;
    #[link(name = "ws2_32")]
    extern "system" {
        fn setsockopt(
            s: usize,
            level: i32,
            optname: i32,
            optval: *const i8,
            optlen: i32,
        ) -> i32;
    }
    const SOL_SOCKET: i32 = 0xffff;
    const SO_KEEPALIVE: i32 = 0x0008;
    let sock = stream.as_raw_socket() as usize;
    let one: u32 = 1;
    unsafe {
        let _ = setsockopt(
            sock,
            SOL_SOCKET,
            SO_KEEPALIVE,
            &one as *const u32 as *const i8,
            std::mem::size_of::<u32>() as i32,
        );
    }
}

#[cfg(not(any(unix, windows)))]
fn enable_tcp_keepalive(_stream: &TcpStream) {}

fn resume_part_path(save_dir: &Path, clean_name: &str, key_hex: &str) -> PathBuf {
    let tag: String = key_hex
        .chars()
        .filter(|c| c.is_ascii_hexdigit())
        .take(16)
        .collect();
    let safe_tag = if tag.is_empty() { "any" } else { tag.as_str() };
    save_dir.join(format!(".rustyzip-part-{}-{}.rprpart", safe_tag, clean_name))
}

fn connect_with_timeout(addr: &str, timeout: Duration) -> Result<TcpStream> {
    let candidates = parse_socket_addrs(addr)?;
    let mut last_err: Option<io::Error> = None;
    for sa in candidates {
        match TcpStream::connect_timeout(&sa, timeout) {
            Ok(stream) => return Ok(stream),
            Err(e) => last_err = Some(e),
        }
    }
    Err(anyhow!(
        "Gagal terhubung ke {}: {}",
        addr,
        last_err
            .map(|e| e.to_string())
            .unwrap_or_else(|| "koneksi ditolak".to_string())
    ))
}

fn infer_route(addr: &str, peer_ip: Option<IpAddr>) -> String {
    if p2p::is_p2p_addr(addr) {
        return "p2p".to_string();
    }
    if let Some(ip) = peer_ip {
        if ip.is_loopback() {
            return "usb".to_string();
        }
    }
    let lower = addr.trim().to_ascii_lowercase();
    if lower.starts_with("127.0.0.1") || lower.starts_with("[::1]") || lower.starts_with("localhost") {
        "usb".to_string()
    } else {
        "lan".to_string()
    }
}

pub(crate) fn strip_windows_verbatim(p: &Path) -> String {
    let s = p.to_string_lossy();
    if let Some(rest) = s.strip_prefix(r"\\?\UNC\") {
        format!(r"\\{}", rest)
    } else if let Some(rest) = s.strip_prefix(r"\\?\") {
        rest.to_string()
    } else {
        s.into_owned()
    }
}

fn sanitize_received_filename(raw: &str) -> String {
    let base = raw.rsplit(['/', '\\']).next().unwrap_or(raw);
    let clean = sanitize_segment(base);
    if clean.is_empty() || clean == "." || clean == ".." {
        "received_file".to_string()
    } else {
        clean
    }
}

fn split_name_and_ext(filename: &str) -> (&str, &str) {
    let lower = filename.to_ascii_lowercase();
    for compound in [".tar.gz", ".tar.bz2", ".tar.xz", ".tar.zst"] {
        if lower.ends_with(compound) && filename.len() > compound.len() {
            let split_idx = filename.len() - compound.len();
            return (&filename[..split_idx], &filename[split_idx..]);
        }
    }
    if let Some(dot) = filename.rfind('.') {
        if dot > 0 {
            return (&filename[..dot], &filename[dot..]);
        }
    }
    (filename, "")
}

fn unique_dest_path(dir: &Path, filename: &str) -> PathBuf {
    let clean = sanitize_received_filename(filename);
    let direct = dir.join(&clean);
    if !direct.exists() && !temp_path_for(&direct).exists() {
        return direct;
    }
    let (stem, ext) = split_name_and_ext(&clean);
    for idx in 1..=100_000u32 {
        let cand_name = format!("{} ({}){}", stem, idx, ext);
        let cand = dir.join(cand_name);
        if !cand.exists() && !temp_path_for(&cand).exists() {
            return cand;
        }
    }
    dir.join(format!("{}_{}{}", stem, next_unique_id("dup"), ext))
}

struct TempFileGuard(Option<PathBuf>);
impl TempFileGuard {
    fn disarm(&mut self) {
        self.0 = None;
    }
}
impl Drop for TempFileGuard {
    fn drop(&mut self) {
        if let Some(p) = self.0.take() {
            let _ = fs::remove_file(p);
        }
    }
}

struct TempDirGuard(Option<PathBuf>);
impl Drop for TempDirGuard {
    fn drop(&mut self) {
        if let Some(p) = self.0.take() {
            let _ = fs::remove_dir_all(p);
        }
    }
}

struct LinkServerState {
    running: AtomicBool,
    stop_flag: Arc<AtomicBool>,
    port: u16,
    device_id: RwLock<String>,
    p2p_node_id: RwLock<String>,
    p2p_relay_url: RwLock<String>,
    p2p_handle: Mutex<Option<P2pServerHandle>>,
    config: RwLock<LinkConfig>,
    trusted_peers: Mutex<Vec<TrustedPeer>>,
    transfers: Mutex<Vec<TransferRecord>>,
    save_lock: Mutex<()>,
    on_event: Option<Arc<dyn Fn(LinkEvent) + Send + Sync>>,
}

impl LinkServerState {
    fn emit(&self, event: LinkEvent) {
        if let Some(cb) = &self.on_event {
            cb(event);
        }
    }

    fn record_transfer_start(&self, rec: TransferRecord) {
        {
            let mut guard = self.transfers.lock().unwrap();
            guard.push(rec.clone());
            if guard.len() > MAX_TRANSFER_HISTORY {
                let overflow = guard.len() - MAX_TRANSFER_HISTORY;
                guard.drain(0..overflow);
            }
        }
        self.emit(LinkEvent::TransferStarted(rec));
    }

    fn update_transfer(&self, rec: &TransferRecord, emit_progress: bool) {
        {
            let mut guard = self.transfers.lock().unwrap();
            if let Some(existing) = guard.iter_mut().find(|r| r.id == rec.id) {
                *existing = rec.clone();
            } else {
                guard.push(rec.clone());
                if guard.len() > MAX_TRANSFER_HISTORY {
                    let overflow = guard.len() - MAX_TRANSFER_HISTORY;
                    guard.drain(0..overflow);
                }
            }
        }
        match rec.status.as_str() {
            "completed" => self.emit(LinkEvent::TransferCompleted(rec.clone())),
            "failed" | "cancelled" => self.emit(LinkEvent::TransferFailed(rec.clone())),
            _ if emit_progress => self.emit(LinkEvent::TransferProgress(rec.clone())),
            _ => {}
        }
    }

    fn current_pairing_info(&self) -> PairingInfo {
        let cfg = self.config.read().unwrap().clone();
        let device_id = self.device_id.read().unwrap().clone();
        let p2p_node_id = self.p2p_node_id.read().unwrap().clone();
        let p2p_relay_url = self.p2p_relay_url.read().unwrap().clone();
        let lan_ips = get_local_lan_ips();
        let lan_addrs = if self.port == DEFAULT_LINK_PORT {
            lan_ips
        } else {
            lan_ips
                .into_iter()
                .map(|ip| format!("{}:{}", ip, self.port))
                .collect()
        };
        PairingInfo {
            version: LINK_PROTOCOL_VERSION,
            device_id,
            device_name: cfg.device_name,
            lan_addrs,
            usb_addr: format!("127.0.0.1:{}", DEFAULT_USB_REVERSE_PORT),
            tailscale_ip: detect_tailscale_ip(),
            port: self.port,
            pin: cfg.pin,
            secret_hex: cfg.secret_hex,
            p2p_enabled: cfg.allow_p2p,
            p2p_node_id,
            p2p_relay_url,
        }
    }

    fn snapshot(&self) -> LinkStatusSnapshot {
        let running = self.running.load(Ordering::SeqCst);
        let pairing_info = self.current_pairing_info();
        let trusted_peers = self.trusted_peers.lock().unwrap().clone();
        let transfers = self.transfers.lock().unwrap().clone();
        LinkStatusSnapshot {
            running,
            port: self.port,
            pairing_info,
            trusted_peers,
            transfers,
        }
    }
}

pub struct LinkServer {
    state: Arc<LinkServerState>,
    accept_thread: Mutex<Option<JoinHandle<()>>>,
    discovery_thread: Mutex<Option<JoinHandle<()>>>,
}

impl LinkServer {
    pub fn start(
        mut config: LinkConfig,
        bind_port: u16,
        on_event: Option<Arc<dyn Fn(LinkEvent) + Send + Sync>>,
    ) -> Result<LinkServer> {
        if config.device_name.trim().is_empty() {
            config.device_name = "RustyZip Device".to_string();
        }
        if config.pin.trim().is_empty() {
            config.pin = generate_random_pin()?;
        }
        if config.secret_hex.trim().is_empty() {
            config.secret_hex = generate_random_secret_hex()?;
        } else {
            // Normalize lowercase hex and validate early
            let decoded = decode_hex(&config.secret_hex)?;
            config.secret_hex = encode_hex(&decoded);
        }

        let secret_bytes = decode_hex(&config.secret_hex)?;
        let device_id = derive_device_id(&secret_bytes);

        let listener = TcpListener::bind(("0.0.0.0", bind_port))
            .with_context(|| format!("Gagal bind LinkServer TCP di port {}", bind_port))?;
        let local_port = listener.local_addr()?.port();
        listener.set_nonblocking(true)?;

        let stop_flag = Arc::new(AtomicBool::new(false));
        let initial_p2p_node_id = if config.allow_p2p {
            p2p::derive_p2p_node_id(&secret_bytes)
        } else {
            String::new()
        };
        let state = Arc::new(LinkServerState {
            running: AtomicBool::new(true),
            stop_flag: Arc::clone(&stop_flag),
            port: local_port,
            device_id: RwLock::new(device_id),
            p2p_node_id: RwLock::new(initial_p2p_node_id),
            p2p_relay_url: RwLock::new(String::new()),
            p2p_handle: Mutex::new(None),
            config: RwLock::new(config.clone()),
            trusted_peers: Mutex::new(Vec::new()),
            transfers: Mutex::new(Vec::new()),
            save_lock: Mutex::new(()),
            on_event,
        });

        if config.allow_p2p {
            start_p2p_endpoint(&state, &secret_bytes)?;
        }

        let accept_state = Arc::clone(&state);
        let accept_thread = thread::Builder::new()
            .name("rzy-link-accept".to_string())
            .spawn(move || run_accept_loop(listener, accept_state))
            .context("Gagal membuat thread TCP LinkServer")?;

        let discovery_thread = if config.allow_lan && bind_port != 0 {
            match UdpSocket::bind(("0.0.0.0", DEFAULT_DISCOVERY_PORT)) {
                Ok(udp) => {
                    let _ = udp.set_read_timeout(Some(DISCOVERY_READ_TIMEOUT));
                    let disc_state = Arc::clone(&state);
                    thread::Builder::new()
                        .name("rzy-link-discovery".to_string())
                        .spawn(move || run_discovery_responder(udp, disc_state))
                        .ok()
                }
                Err(_) => None,
            }
        } else {
            None
        };

        Ok(LinkServer {
            state,
            accept_thread: Mutex::new(Some(accept_thread)),
            discovery_thread: Mutex::new(discovery_thread),
        })
    }

    pub fn stop(&self) {
        let was_running = self.state.running.swap(false, Ordering::SeqCst);
        self.state.stop_flag.store(true, Ordering::SeqCst);

        if was_running {
            // Wake listener if needed
            let _ = TcpStream::connect_timeout(
                &SocketAddr::from(([127, 0, 0, 1], self.state.port)),
                Duration::from_millis(50),
            );
        }

        if let Some(p2p_h) = self.state.p2p_handle.lock().unwrap().take() {
            p2p_h.stop();
        }
        *self.state.p2p_relay_url.write().unwrap() = String::new();

        if let Some(handle) = self.accept_thread.lock().unwrap().take() {
            let _ = handle.join();
        }
        if let Some(handle) = self.discovery_thread.lock().unwrap().take() {
            let _ = handle.join();
        }

        if was_running {
            self.state.emit(LinkEvent::ServerStopped);
        }
    }

    pub fn update_config(&self, mut config: LinkConfig) {
        let (old_allow_p2p, old_secret_hex, new_allow_p2p, new_secret_bytes) = {
            let mut guard = self.state.config.write().unwrap();
            let old_p2p = guard.allow_p2p;
            let old_secret = guard.secret_hex.clone();

            if config.device_name.trim().is_empty() {
                config.device_name = guard.device_name.clone();
            }
            if config.pin.trim().is_empty() {
                config.pin = guard.pin.clone();
            }
            if config.secret_hex.trim().is_empty() {
                config.secret_hex = guard.secret_hex.clone();
            } else if let Ok(bytes) = decode_hex(&config.secret_hex) {
                config.secret_hex = encode_hex(&bytes);
                let new_dev_id = derive_device_id(&bytes);
                *self.state.device_id.write().unwrap() = new_dev_id;
            } else {
                config.secret_hex = guard.secret_hex.clone();
            }

            let new_p2p = config.allow_p2p;
            let new_bytes = decode_hex(&config.secret_hex).ok();
            *guard = config;
            (old_p2p, old_secret, new_p2p, new_bytes)
        };

        let secret_changed = new_secret_bytes
            .as_ref()
            .map(|b| encode_hex(b) != old_secret_hex)
            .unwrap_or(false);

        if old_allow_p2p != new_allow_p2p || (new_allow_p2p && secret_changed) {
            if let Some(old_h) = self.state.p2p_handle.lock().unwrap().take() {
                old_h.stop();
            }
            *self.state.p2p_relay_url.write().unwrap() = String::new();

            if new_allow_p2p && self.state.running.load(Ordering::SeqCst) {
                if let Some(sb) = new_secret_bytes {
                    *self.state.p2p_node_id.write().unwrap() = p2p::derive_p2p_node_id(&sb);
                    let _ = start_p2p_endpoint(&self.state, &sb);
                }
            } else if !new_allow_p2p {
                *self.state.p2p_node_id.write().unwrap() = String::new();
            }
        }
    }

    pub fn p2p_direct_addrs(&self) -> Vec<String> {
        self.state
            .p2p_handle
            .lock()
            .unwrap()
            .as_ref()
            .map(|h| h.local_addrs().into_iter().map(|a| a.to_string()).collect())
            .unwrap_or_default()
    }

    pub fn status(&self) -> LinkStatusSnapshot {
        self.state.snapshot()
    }

    pub fn pairing_info(&self) -> PairingInfo {
        self.state.current_pairing_info()
    }

    pub fn local_port(&self) -> u16 {
        self.state.port
    }
}

impl Drop for LinkServer {
    fn drop(&mut self) {
        self.stop();
    }
}

fn start_p2p_endpoint(state: &Arc<LinkServerState>, secret_bytes: &[u8]) -> Result<()> {
    let stream_state = Arc::clone(state);
    let relay_state = Arc::clone(state);
    let handle = P2pServerHandle::start(
        secret_bytes,
        Arc::new(move |stream, peer_node_id| {
            if stream_state.stop_flag.load(Ordering::SeqCst) {
                return;
            }
            let origin = PeerOrigin::from_p2p(peer_node_id);
            handle_client_connection(LinkStream::P2p(stream), origin, Arc::clone(&stream_state));
        }),
        Arc::new(move |relay_url| {
            *relay_state.p2p_relay_url.write().unwrap() = relay_url;
        }),
    )?;
    *state.p2p_node_id.write().unwrap() = handle.node_id().to_string();
    *state.p2p_handle.lock().unwrap() = Some(handle);
    Ok(())
}

fn run_accept_loop(listener: TcpListener, state: Arc<LinkServerState>) {
    while !state.stop_flag.load(Ordering::SeqCst) {
        match listener.accept() {
            Ok((stream, peer_addr)) => {
                if state.stop_flag.load(Ordering::SeqCst) {
                    break;
                }
                let conn_state = Arc::clone(&state);
                let origin = PeerOrigin::from_tcp(peer_addr);
                let _ = thread::Builder::new()
                    .name("rzy-link-conn".to_string())
                    .spawn(move || handle_client_connection(LinkStream::Tcp(stream), origin, conn_state));
            }
            Err(e) if e.kind() == io::ErrorKind::WouldBlock => {
                thread::sleep(ACCEPT_POLL_INTERVAL);
            }
            Err(_) => {
                if state.stop_flag.load(Ordering::SeqCst) {
                    break;
                }
                thread::sleep(ACCEPT_POLL_INTERVAL);
            }
        }
    }
}

fn run_discovery_responder(udp: UdpSocket, state: Arc<LinkServerState>) {
    let mut buf = [0u8; 1024];
    while !state.stop_flag.load(Ordering::SeqCst) {
        match udp.recv_from(&mut buf) {
            Ok((n, src_addr)) => {
                if state.stop_flag.load(Ordering::SeqCst) {
                    break;
                }
                let payload = &buf[..n];
                let trimmed = std::str::from_utf8(payload).map(|s| s.trim()).unwrap_or("");
                if payload == DISCOVERY_MAGIC || trimmed == "RZY_DISCOVER_V1" {
                    let cfg = state.config.read().unwrap().clone();
                    if !cfg.allow_lan {
                        continue;
                    }
                    let device_id = state.device_id.read().unwrap().clone();
                    let best_ip = get_local_lan_ips()
                        .into_iter()
                        .next()
                        .unwrap_or_else(|| "127.0.0.1".to_string());
                    let dev = DiscoveredDevice {
                        device_id,
                        device_name: cfg.device_name,
                        addr: best_ip,
                        port: state.port,
                        route: "lan".to_string(),
                    };
                    if let Ok(json) = serde_json::to_vec(&dev) {
                        let _ = udp.send_to(&json, src_addr);
                    }
                }
            }
            Err(e)
                if e.kind() == io::ErrorKind::WouldBlock
                    || e.kind() == io::ErrorKind::TimedOut =>
            {
                continue;
            }
            Err(_) => {
                if state.stop_flag.load(Ordering::SeqCst) {
                    break;
                }
                thread::sleep(Duration::from_millis(50));
            }
        }
    }
}

fn handle_client_connection(
    stream: LinkStream,
    peer: PeerOrigin,
    state: Arc<LinkServerState>,
) {
    let (stream, client_nonce, server_nonce) = match EncryptedChannel::accept_handshake(stream) {
        Ok(res) => res,
        Err(_) => return,
    };

    let (secret_bytes, pin_snapshot) = {
        let cfg = state.config.read().unwrap();
        let sb = match decode_hex(&cfg.secret_hex) {
            Ok(b) => b,
            Err(_) => return,
        };
        (sb, cfg.pin.clone())
    };

    let mut channel =
        EncryptedChannel::from_server_handshake(stream, &secret_bytes, &client_nonce, &server_nonce);

    // Read first raw frame to verify session key (with optional PIN-bootstrap fallback strictly for Pair)
    let first_raw = match channel.read_raw_frame() {
        Ok(FrameRead::Data(raw)) => raw,
        _ => return,
    };

    let mut pin_bootstrapped_only = false;
    let first_plain = match channel.decrypt_raw_frame(first_raw.clone()) {
        Ok(plain) => plain,
        Err(_) => {
            let boot_secret = pin_bootstrap_secret(&pin_snapshot);
            channel.cipher = derive_session_cipher(&boot_secret, &client_nonce, &server_nonce);
            match channel.decrypt_raw_frame(first_raw) {
                Ok(plain) => {
                    pin_bootstrapped_only = true;
                    plain
                }
                Err(_) => return,
            }
        }
    };

    let first_req: RpcRequest = match serde_json::from_slice(&first_plain) {
        Ok(r) => r,
        Err(e) => {
            let _ = channel.write_json(&RpcResponse::Error {
                message: format!("Permintaan RPC tidak valid: {}", e),
            });
            return;
        }
    };

    if pin_bootstrapped_only {
        if let RpcRequest::Pair { .. } = first_req {
            let _ = process_rpc_request(first_req, &mut channel, &peer, &state);
        } else {
            let _ = channel.write_json(&RpcResponse::Error {
                message: "Koneksi belum terautentikasi secretHex; lakukan Pair terlebih dahulu"
                    .to_string(),
            });
        }
        return;
    }

    if !process_rpc_request(first_req, &mut channel, &peer, &state) {
        return;
    }

    while !state.stop_flag.load(Ordering::SeqCst) {
        match channel.read_json::<RpcRequest>() {
            Ok(Some(req)) => {
                if !process_rpc_request(req, &mut channel, &peer, &state) {
                    break;
                }
            }
            Ok(None) => break,
            Err(e) => {
                let _ = channel.write_json(&RpcResponse::Error {
                    message: e.to_string(),
                });
                break;
            }
        }
    }
}

fn process_rpc_request(
    req: RpcRequest,
    channel: &mut EncryptedChannel,
    peer: &PeerOrigin,
    state: &Arc<LinkServerState>,
) -> bool {
    match req {
        RpcRequest::Pair {
            device_id,
            device_name,
            pin,
            route,
        } => handle_rpc_pair(channel, peer, state, device_id, device_name, pin, route),
        RpcRequest::Ping => handle_rpc_ping(channel, state),
        RpcRequest::SendFile {
            file_name,
            total_bytes,
            blake3_hex,
            peer_name,
            route,
            allow_resume,
            dest_dir,
        } => handle_rpc_send_file(
            channel,
            peer,
            state,
            file_name,
            total_bytes,
            blake3_hex,
            peer_name,
            route,
            allow_resume,
            dest_dir,
        ),
        RpcRequest::ListSharedArchives => handle_rpc_list_archives(channel, state),
        RpcRequest::ListRemoteDrives => handle_rpc_list_remote_drives(channel, state),
        RpcRequest::ListRemoteDir { path } => handle_rpc_list_remote_dir(channel, state, &path),
        RpcRequest::DownloadRemoteFile { path, offset } => {
            handle_rpc_download_remote_file(channel, peer, state, &path, offset)
        }
        RpcRequest::RemoteMkdir { parent_dir, name } => {
            handle_rpc_remote_mkdir(channel, state, &parent_dir, &name)
        }
        RpcRequest::RemoteRename { path, new_name } => {
            handle_rpc_remote_rename(channel, state, &path, &new_name)
        }
        RpcRequest::RemoteDelete { path } => handle_rpc_remote_delete(channel, state, &path),
        RpcRequest::RemoteCompress {
            paths,
            output_path,
            format,
            mode,
        } => handle_rpc_remote_compress(channel, state, &paths, &output_path, &format, mode),
        RpcRequest::CreateShareLink {
            paths,
            expires_in_secs,
            password,
        } => handle_rpc_create_share_link(channel, state, &paths, expires_in_secs, password),
        RpcRequest::PeekArchive {
            archive_path,
            password,
        } => handle_rpc_peek_archive(channel, state, &archive_path, password.as_deref()),
        RpcRequest::PullRemoteEntry {
            archive_path,
            entry_path,
            password,
            offset,
        } => handle_rpc_pull_entry(
            channel,
            peer,
            state,
            &archive_path,
            &entry_path,
            password.as_deref(),
            offset,
        ),
        RpcRequest::RemoteInput {
            kind,
            dx,
            dy,
            button,
            text,
            key,
        } => {
            let _ = inject_remote_input(
                &kind,
                dx,
                dy,
                button.as_deref(),
                text.as_deref(),
                key.as_deref(),
            );
            true
        }
        RpcRequest::GetDisplayMode => {
            let status = crate::display::get_display_mode_status();
            channel
                .write_json(&RpcResponse::DisplayModeOk { status })
                .is_ok()
        }
        RpcRequest::SetPhoneDisplayMode {
            enabled,
            width,
            height,
            device,
        } => match crate::display::set_phone_display_mode(enabled, width, height, device) {
            Ok(status) => channel
                .write_json(&RpcResponse::DisplayModeOk { status })
                .is_ok(),
            Err(e) => {
                let _ = channel.write_json(&RpcResponse::Error {
                    message: e.to_string(),
                });
                true
            }
        },
        RpcRequest::OpenRemoteFileOnPc { path } => {
            let cfg = state.config.read().unwrap().clone();
            if !cfg.allow_full_browse {
                let _ = channel.write_json(&RpcResponse::Error {
                    message: "Akses Browse PC sedang dimatikan di RustyZip Desktop".to_string(),
                });
                return true;
            }
            match crate::display::open_file_on_pc(&path) {
                Ok(opened_path) => {
                    let display_name = Path::new(&opened_path)
                        .file_name()
                        .and_then(|s| s.to_str())
                        .unwrap_or(&opened_path);
                    channel
                        .write_json(&RpcResponse::OpenFileOk {
                            message: format!("Dibuka di PC: {}", display_name),
                            path: opened_path,
                        })
                        .is_ok()
                }
                Err(e) => {
                    let _ = channel.write_json(&RpcResponse::Error {
                        message: e.to_string(),
                    });
                    true
                }
            }
        }
        RpcRequest::PowerAction { action } => {
            let normalized = action.trim().to_ascii_lowercase();
            match crate::display::trigger_pc_power_action(&normalized) {
                Ok(message) => channel
                    .write_json(&RpcResponse::PowerActionOk {
                        action: normalized,
                        message,
                    })
                    .is_ok(),
                Err(e) => {
                    let _ = channel.write_json(&RpcResponse::Error {
                        message: e.to_string(),
                    });
                    true
                }
            }
        }
    }
}

fn handle_rpc_pair(
    channel: &mut EncryptedChannel,
    peer: &PeerOrigin,
    state: &Arc<LinkServerState>,
    client_device_id: String,
    client_device_name: String,
    pin: String,
    route: Option<String>,
) -> bool {
    let cfg = state.config.read().unwrap().clone();
    let server_device_id = state.device_id.read().unwrap().clone();

    if pin.trim() != cfg.pin.trim() {
        let _ = channel.write_json(&RpcResponse::Error {
            message: "PIN pairing tidak cocok".to_string(),
        });
        return true;
    }

    let resolved_route = route.unwrap_or_else(|| peer.default_route.clone());

    let peer_rec = TrustedPeer {
        device_id: if client_device_id.trim().is_empty() {
            next_unique_id("peer")
        } else {
            client_device_id
        },
        device_name: if client_device_name.trim().is_empty() {
            "Unknown Peer".to_string()
        } else {
            client_device_name
        },
        last_addr: peer.addr_label.clone(),
        last_route: resolved_route,
        paired_at_ms: now_ms(),
    };

    {
        let mut peers = state.trusted_peers.lock().unwrap();
        if let Some(existing) = peers.iter_mut().find(|p| p.device_id == peer_rec.device_id) {
            *existing = peer_rec.clone();
        } else {
            peers.push(peer_rec.clone());
        }
    }
    state.emit(LinkEvent::PeerPaired(peer_rec));

    channel
        .write_json(&RpcResponse::PairOk {
            device_id: server_device_id,
            device_name: cfg.device_name,
            secret_hex: cfg.secret_hex,
        })
        .is_ok()
}

fn handle_rpc_ping(channel: &mut EncryptedChannel, state: &Arc<LinkServerState>) -> bool {
    let cfg = state.config.read().unwrap().clone();
    let device_id = state.device_id.read().unwrap().clone();
    let shared_archive_count = scan_shared_archives(&cfg.shared_archive_dirs).len();
    channel
        .write_json(&RpcResponse::PingOk {
            device_name: cfg.device_name,
            device_id,
            version: LINK_PROTOCOL_VERSION,
            shared_archive_count,
        })
        .is_ok()
}

#[allow(clippy::too_many_arguments)]
fn handle_rpc_send_file(
    channel: &mut EncryptedChannel,
    peer: &PeerOrigin,
    state: &Arc<LinkServerState>,
    file_name: String,
    total_bytes: u64,
    blake3_hex: String,
    peer_name: String,
    route: Option<String>,
    allow_resume: bool,
    dest_dir: Option<String>,
) -> bool {
    let cfg = state.config.read().unwrap().clone();
    let resolved_route = route.unwrap_or_else(|| peer.default_route.clone());
    let clean_name = sanitize_received_filename(&file_name);

    let custom_dest = dest_dir
        .as_deref()
        .map(str::trim)
        .filter(|s| !s.is_empty());

    let save_dir = if let Some(target_dir) = custom_dest {
        match validate_remote_dir_path(target_dir, &cfg) {
            Ok(canon) => canon,
            Err(e) => {
                let _ = channel.write_json(&RpcResponse::Error {
                    message: e.to_string(),
                });
                return true;
            }
        }
    } else if cfg.save_dir.trim().is_empty() {
        let _ = channel.write_json(&RpcResponse::Error {
            message: "Folder penyimpanan server (saveDir) belum dikonfigurasi".to_string(),
        });
        return true;
    } else {
        let dir = PathBuf::from(&cfg.save_dir);
        if let Err(e) = fs::create_dir_all(&dir) {
            let _ = channel.write_json(&RpcResponse::Error {
                message: format!("Gagal membuat folder tujuan: {}", e),
            });
            return true;
        }
        dir
    };

    let can_resume = allow_resume && !blake3_hex.trim().is_empty();
    let (final_path, tmp_path, mut writer_file, resume_offset) = {
        let _guard = state.save_lock.lock().unwrap();
        let dest = unique_dest_path(&save_dir, &clean_name);
        if can_resume {
            let part = resume_part_path(&save_dir, &clean_name, &blake3_hex);
            let existing_len = part.metadata().map(|m| m.len()).unwrap_or(0);
            if existing_len > 0 && existing_len <= total_bytes {
                match OpenOptions::new().read(true).write(true).open(&part) {
                    Ok(f) => {
                        advise_sequential(&f);
                        (dest, part, f, existing_len)
                    }
                    Err(e) => {
                        let _ = channel.write_json(&RpcResponse::Error {
                            message: format!("Gagal membuka file resume: {}", e),
                        });
                        return true;
                    }
                }
            } else {
                match OpenOptions::new()
                    .create(true)
                    .truncate(true)
                    .write(true)
                    .open(&part)
                {
                    Ok(f) => {
                        advise_sequential(&f);
                        (dest, part, f, 0u64)
                    }
                    Err(e) => {
                        let _ = channel.write_json(&RpcResponse::Error {
                            message: format!("Gagal membuat file sementara: {}", e),
                        });
                        return true;
                    }
                }
            }
        } else {
            let tmp = temp_path_for(&dest);
            match OpenOptions::new().create_new(true).write(true).open(&tmp) {
                Ok(f) => {
                    advise_sequential(&f);
                    (dest, tmp, f, 0u64)
                }
                Err(e) => {
                    let _ = channel.write_json(&RpcResponse::Error {
                        message: format!("Gagal membuat file sementara: {}", e),
                    });
                    return true;
                }
            }
        }
    };

    let mut tmp_guard = TempFileGuard(Some(tmp_path.clone()));
    let transfer_id = next_unique_id("rx");
    let started_ms = now_ms();
    let mut rec = TransferRecord {
        id: transfer_id,
        direction: "incoming".to_string(),
        peer_name: if peer_name.trim().is_empty() {
            peer.addr_label.clone()
        } else {
            peer_name
        },
        file_name: final_path
            .file_name()
            .and_then(|s| s.to_str())
            .unwrap_or(&clean_name)
            .to_string(),
        saved_path: None,
        total_bytes,
        transferred_bytes: 0,
        speed_bytes_per_sec: 0,
        status: "in_progress".to_string(),
        route: resolved_route,
        timestamp_ms: started_ms,
        error: None,
    };
    state.record_transfer_start(rec.clone());

    let mut hasher = blake3::Hasher::new();
    let mut effective_resume = resume_offset;
    if effective_resume > 0 {
        let hash_existing: io::Result<()> = (|| {
            writer_file.seek(SeekFrom::Start(0))?;
            let mut hbuf = vec![0u8; 256 * 1024];
            let mut rem = effective_resume;
            while rem > 0 {
                let to_read = (rem as usize).min(hbuf.len());
                let n = writer_file.read(&mut hbuf[..to_read])?;
                if n == 0 {
                    break;
                }
                hasher.update(&hbuf[..n]);
                rem -= n as u64;
            }
            if rem > 0 {
                effective_resume = effective_resume.saturating_sub(rem);
            }
            writer_file.seek(SeekFrom::Start(effective_resume))?;
            Ok(())
        })();
        if hash_existing.is_err() {
            hasher = blake3::Hasher::new();
            effective_resume = 0;
            let _ = writer_file.set_len(0);
            let _ = writer_file.seek(SeekFrom::Start(0));
        }
    }

    rec.transferred_bytes = effective_resume;
    if can_resume && effective_resume > 0 {
        rec.status = "resuming".to_string();
        state.update_transfer(&rec, true);
    }
    let ready_resp = if can_resume && effective_resume > 0 {
        RpcResponse::ReadyAt {
            resume_offset: effective_resume,
        }
    } else {
        RpcResponse::Ready
    };
    if channel.write_json(&ready_resp).is_err() {
        rec.status = "failed".to_string();
        rec.error = Some("Gagal mengirim sinyal Ready ke pengirim".to_string());
        state.update_transfer(&rec, false);
        if can_resume && effective_resume > 0 {
            tmp_guard.disarm();
        }
        return false;
    }

    let mut received: u64 = effective_resume;
    let recv_res: Result<()> = (|| {
        let mut buf_writer = BufWriter::with_capacity(512 * 1024, &mut writer_file);
        let t_start = Instant::now();
        let mut last_progress_emit = Instant::now();

        loop {
            if state.stop_flag.load(Ordering::SeqCst) {
                anyhow::bail!("Server dihentikan saat transfer berlangsung");
            }
            match channel.read_frame()? {
                FrameRead::Eof => {
                    anyhow::bail!("Koneksi terputus sebelum transfer selesai");
                }
                FrameRead::Data(chunk) => {
                    if chunk.is_empty() {
                        break;
                    }
                    let next_total = received
                        .checked_add(chunk.len() as u64)
                        .ok_or_else(|| anyhow!("Ukuran transfer overflow"))?;
                    if next_total > total_bytes {
                        anyhow::bail!("Data diterima melebihi ukuran file yang dijanjikan");
                    }
                    buf_writer.write_all(&chunk)?;
                    hasher.update(&chunk);
                    received = next_total;

                    if last_progress_emit.elapsed() >= Duration::from_millis(200) {
                        last_progress_emit = Instant::now();
                        let elapsed = t_start.elapsed().as_secs_f64().max(0.001);
                        rec.status = "in_progress".to_string();
                        rec.transferred_bytes = received;
                        rec.speed_bytes_per_sec = (received.saturating_sub(effective_resume) as f64 / elapsed) as u64;
                        state.update_transfer(&rec, true);
                    }
                }
            }
        }

        buf_writer.flush()?;
        drop(buf_writer);
        writer_file.sync_all()?;

        if received != total_bytes {
            anyhow::bail!(
                "Ukuran file tidak lengkap: diterima {} dari {} byte",
                received,
                total_bytes
            );
        }

        let actual_hex = hasher.finalize().to_hex().to_string();
        if actual_hex != blake3_hex.trim().to_ascii_lowercase() {
            anyhow::bail!("Verifikasi hash BLAKE3 gagal (data korup saat transfer)");
        }

        let elapsed = t_start.elapsed().as_secs_f64().max(0.001);
        rec.transferred_bytes = received;
        rec.speed_bytes_per_sec = (received as f64 / elapsed) as u64;
        Ok(())
    })();

    drop(writer_file);

    match recv_res {
        Ok(()) => {
            if let Err(e) = fs::rename(&tmp_path, &final_path) {
                let err_msg = format!("Gagal memindahkan file ke tujuan akhir: {}", e);
                rec.status = "failed".to_string();
                rec.error = Some(err_msg.clone());
                state.update_transfer(&rec, false);
                let _ = channel.write_json(&RpcResponse::Error { message: err_msg });
                return false;
            }
            tmp_guard.disarm();

            let saved_str = strip_windows_verbatim(&final_path);
            rec.status = "completed".to_string();
            rec.saved_path = Some(saved_str.clone());
            rec.transferred_bytes = total_bytes;
            state.update_transfer(&rec, false);

            channel
                .write_json(&RpcResponse::SendFileOk {
                    saved_path: saved_str,
                    bytes_received: total_bytes,
                    peer_name: cfg.device_name,
                })
                .is_ok()
        }
        Err(e) => {
            let msg = e.to_string();
            // Keep partial file on network/disconnect errors so the next retry resumes seamlessly
            if can_resume && received > 0 && !msg.contains("BLAKE3") {
                tmp_guard.disarm();
            }
            rec.status = "failed".to_string();
            rec.transferred_bytes = received;
            rec.error = Some(msg.clone());
            state.update_transfer(&rec, false);
            let _ = channel.write_json(&RpcResponse::Error { message: msg });
            false
        }
    }
}

fn handle_rpc_list_archives(channel: &mut EncryptedChannel, state: &Arc<LinkServerState>) -> bool {
    let dirs = state.config.read().unwrap().shared_archive_dirs.clone();
    let items = scan_shared_archives(&dirs);
    channel
        .write_json(&RpcResponse::ArchiveList { items })
        .is_ok()
}

fn handle_rpc_peek_archive(
    channel: &mut EncryptedChannel,
    state: &Arc<LinkServerState>,
    archive_path: &str,
    password: Option<&str>,
) -> bool {
    let cfg = state.config.read().unwrap().clone();
    let canon = match validate_remote_archive_path(archive_path, &cfg) {
        Ok(p) => p,
        Err(e) => {
            let _ = channel.write_json(&RpcResponse::Error {
                message: e.to_string(),
            });
            return true;
        }
    };

    match archive::list_archive(&canon, password) {
        Ok((_info, entries)) => channel
            .write_json(&RpcResponse::ArchiveEntries { entries })
            .is_ok(),
        Err(e) => {
            let _ = channel.write_json(&RpcResponse::Error {
                message: e.to_string(),
            });
            true
        }
    }
}

fn stream_file_chunks(
    channel: &mut EncryptedChannel,
    state: &Arc<LinkServerState>,
    path: &Path,
    total_bytes: u64,
    offset: u64,
    context_label: &str,
) -> Result<()> {
    let f = open_sequential(path)?;
    let mut reader = BufReader::with_capacity(STREAM_CHUNK_SIZE, f);
    if offset > 0 && offset <= total_bytes {
        reader.seek(SeekFrom::Start(offset))?;
    }
    let mut buf = vec![0u8; STREAM_CHUNK_SIZE];
    loop {
        if state.stop_flag.load(Ordering::SeqCst) {
            anyhow::bail!("Server dihentikan saat {}", context_label);
        }
        let n = reader.read(&mut buf)?;
        if n == 0 {
            break;
        }
        channel.write_frame(&buf[..n])?;
    }
    // EOF sentinel
    channel.write_frame(&[])?;
    channel.flush()?;
    Ok(())
}

fn handle_rpc_pull_entry(
    channel: &mut EncryptedChannel,
    peer: &PeerOrigin,
    state: &Arc<LinkServerState>,
    archive_path: &str,
    entry_path: &str,
    password: Option<&str>,
    offset: u64,
) -> bool {
    let cfg = state.config.read().unwrap().clone();
    let canon = match validate_remote_archive_path(archive_path, &cfg) {
        Ok(p) => p,
        Err(e) => {
            let _ = channel.write_json(&RpcResponse::Error {
                message: e.to_string(),
            });
            return true;
        }
    };

    let tmp_dir = std::env::temp_dir().join(next_unique_id("rpr_pull"));
    let _tmp_guard = TempDirGuard(Some(tmp_dir.clone()));

    let extracted = match archive::extract_single_entry(&canon, entry_path, &tmp_dir, password) {
        Ok(p) => p,
        Err(e) => {
            let _ = channel.write_json(&RpcResponse::Error {
                message: e.to_string(),
            });
            return true;
        }
    };

    if !extracted.is_file() {
        let _ = channel.write_json(&RpcResponse::Error {
            message: "Entri bukan file yang dapat diunduh".to_string(),
        });
        return true;
    }

    let (blake3_hex, total_bytes) = match archive::hash_file_fast(&extracted) {
        Ok(res) => res,
        Err(e) => {
            let _ = channel.write_json(&RpcResponse::Error {
                message: e.to_string(),
            });
            return true;
        }
    };

    let file_name = extracted
        .file_name()
        .and_then(|s| s.to_str())
        .map(sanitize_received_filename)
        .unwrap_or_else(|| "extracted_file".to_string());

    if channel
        .write_json(&RpcResponse::PullEntryHeader {
            file_name: file_name.clone(),
            total_bytes,
            blake3_hex,
        })
        .is_err()
    {
        return false;
    }

    let t_start = Instant::now();
    let stream_res = stream_file_chunks(channel, state, &extracted, total_bytes, offset, "pull entry");

    let elapsed = t_start.elapsed().as_secs_f64().max(0.001);
    let rec = TransferRecord {
        id: next_unique_id("pull"),
        direction: "outgoing".to_string(),
        peer_name: peer.addr_label.clone(),
        file_name,
        saved_path: None,
        total_bytes,
        transferred_bytes: if stream_res.is_ok() { total_bytes } else { 0 },
        speed_bytes_per_sec: if stream_res.is_ok() {
            (total_bytes as f64 / elapsed) as u64
        } else {
            0
        },
        status: if stream_res.is_ok() {
            "completed".to_string()
        } else {
            "failed".to_string()
        },
        route: peer.default_route.clone(),
        timestamp_ms: now_ms(),
        error: stream_res.as_ref().err().map(|e| e.to_string()),
    };
    state.update_transfer(&rec, false);

    stream_res.is_ok()
}

fn handle_rpc_list_remote_drives(
    channel: &mut EncryptedChannel,
    state: &Arc<LinkServerState>,
) -> bool {
    let cfg = state.config.read().unwrap().clone();
    let mut drives = Vec::new();
    let mut seen = HashSet::new();

    if cfg.allow_full_browse {
        #[cfg(windows)]
        {
            if let Ok(profile) = std::env::var("USERPROFILE") {
                let profile_path = PathBuf::from(profile);
                for name in ["Desktop", "Downloads", "Documents"] {
                    let cand = profile_path.join(name);
                    if cand.is_dir() {
                        let p = strip_windows_verbatim(&cand);
                        if seen.insert(p.to_ascii_lowercase()) {
                            drives.push(RemoteDriveItem {
                                name: name.to_string(),
                                path: p,
                                kind: "shortcut".to_string(),
                            });
                        }
                    }
                }
            }
            for letter in b'C'..=b'Z' {
                let ch = letter as char;
                let root = format!("{}:\\", ch);
                if Path::new(&root).is_dir() && seen.insert(root.to_ascii_lowercase()) {
                    drives.push(RemoteDriveItem {
                        name: format!("{}:", ch),
                        path: root,
                        kind: "drive".to_string(),
                    });
                }
            }
        }
        #[cfg(not(windows))]
        {
            if let Ok(home) = std::env::var("HOME") {
                let home_path = PathBuf::from(&home);
                if home_path.is_dir() && seen.insert(home.clone()) {
                    drives.push(RemoteDriveItem {
                        name: "Home".to_string(),
                        path: home,
                        kind: "shortcut".to_string(),
                    });
                }
            }
            if Path::new("/").is_dir() && seen.insert("/".to_string()) {
                drives.push(RemoteDriveItem {
                    name: "/".to_string(),
                    path: "/".to_string(),
                    kind: "drive".to_string(),
                });
            }
        }
    } else {
        for dir_str in &cfg.shared_archive_dirs {
            let trimmed = dir_str.trim();
            if trimmed.is_empty() {
                continue;
            }
            let Ok(canon) = fs::canonicalize(trimmed) else {
                continue;
            };
            if !canon.is_dir() {
                continue;
            }
            let p = strip_windows_verbatim(&canon);
            let key = if cfg!(windows) {
                p.to_ascii_lowercase()
            } else {
                p.clone()
            };
            if !seen.insert(key) {
                continue;
            }
            let name = canon
                .file_name()
                .and_then(|s| s.to_str())
                .filter(|s| !s.is_empty())
                .map(|s| s.to_string())
                .unwrap_or_else(|| p.clone());
            drives.push(RemoteDriveItem {
                name,
                path: p,
                kind: "shortcut".to_string(),
            });
        }
    }

    channel
        .write_json(&RpcResponse::RemoteDrives { drives })
        .is_ok()
}

fn handle_rpc_list_remote_dir(
    channel: &mut EncryptedChannel,
    state: &Arc<LinkServerState>,
    path: &str,
) -> bool {
    let cfg = state.config.read().unwrap().clone();
    let canon = match validate_remote_dir_path(path, &cfg) {
        Ok(p) => p,
        Err(e) => {
            let _ = channel.write_json(&RpcResponse::Error {
                message: e.to_string(),
            });
            return true;
        }
    };

    let read_dir = match fs::read_dir(&canon) {
        Ok(rd) => rd,
        Err(e) => {
            let _ = channel.write_json(&RpcResponse::Error {
                message: format!("Gagal membaca folder: {}", e),
            });
            return true;
        }
    };

    let mut entries = Vec::new();
    for item in read_dir.filter_map(|e| e.ok()) {
        let meta = match item.metadata() {
            Ok(m) => m,
            Err(_) => continue,
        };
        let entry_path = item.path();
        let is_dir = meta.is_dir();
        let size_bytes = if is_dir { 0 } else { meta.len() };
        let modified_ms = meta
            .modified()
            .ok()
            .and_then(|t| t.duration_since(UNIX_EPOCH).ok())
            .map(|d| d.as_millis() as u64)
            .unwrap_or(0);
        let is_archive = if is_dir {
            false
        } else {
            ArchiveFormat::detect(&entry_path).is_some()
        };
        let name = item.file_name().to_string_lossy().into_owned();
        entries.push(RemoteFsEntry {
            name,
            path: strip_windows_verbatim(&entry_path),
            is_dir,
            size_bytes,
            modified_ms,
            is_archive,
        });
    }

    entries.sort_by(|a, b| {
        (!a.is_dir)
            .cmp(&(!b.is_dir))
            .then_with(|| a.name.to_lowercase().cmp(&b.name.to_lowercase()))
    });
    entries.truncate(MAX_REMOTE_DIR_ENTRIES);

    channel
        .write_json(&RpcResponse::RemoteDirEntries { entries })
        .is_ok()
}

fn handle_rpc_download_remote_file(
    channel: &mut EncryptedChannel,
    peer: &PeerOrigin,
    state: &Arc<LinkServerState>,
    path: &str,
    offset: u64,
) -> bool {
    let cfg = state.config.read().unwrap().clone();
    let canon = match validate_remote_file_path(path, &cfg) {
        Ok(p) => p,
        Err(e) => {
            let _ = channel.write_json(&RpcResponse::Error {
                message: e.to_string(),
            });
            return true;
        }
    };

    let (blake3_hex, total_bytes) = match archive::hash_file_fast(&canon) {
        Ok(res) => res,
        Err(e) => {
            let _ = channel.write_json(&RpcResponse::Error {
                message: format!("Gagal menghitung hash file: {}", e),
            });
            return true;
        }
    };

    let file_name = canon
        .file_name()
        .and_then(|s| s.to_str())
        .map(sanitize_received_filename)
        .unwrap_or_else(|| "remote_file".to_string());

    if channel
        .write_json(&RpcResponse::FileHeader {
            file_name: file_name.clone(),
            total_bytes,
            blake3_hex,
        })
        .is_err()
    {
        return false;
    }

    let t_start = Instant::now();
    let effective_offset = if offset <= total_bytes { offset } else { 0 };
    let stream_res = stream_file_chunks(
        channel,
        state,
        &canon,
        total_bytes,
        effective_offset,
        "download remote file",
    );

    let elapsed = t_start.elapsed().as_secs_f64().max(0.001);
    let sent_bytes = total_bytes.saturating_sub(effective_offset);
    let rec = TransferRecord {
        id: next_unique_id("dl"),
        direction: "outgoing".to_string(),
        peer_name: peer.addr_label.clone(),
        file_name,
        saved_path: Some(strip_windows_verbatim(&canon)),
        total_bytes,
        transferred_bytes: if stream_res.is_ok() { total_bytes } else { 0 },
        speed_bytes_per_sec: if stream_res.is_ok() {
            (sent_bytes as f64 / elapsed) as u64
        } else {
            0
        },
        status: if stream_res.is_ok() {
            "completed".to_string()
        } else {
            "failed".to_string()
        },
        route: peer.default_route.clone(),
        timestamp_ms: now_ms(),
        error: stream_res.as_ref().err().map(|e| e.to_string()),
    };
    state.update_transfer(&rec, false);

    stream_res.is_ok()
}

fn handle_rpc_remote_mkdir(
    channel: &mut EncryptedChannel,
    state: &Arc<LinkServerState>,
    parent_dir: &str,
    name: &str,
) -> bool {
    let cfg = state.config.read().unwrap().clone();
    let res: Result<(String, String)> = (|| {
        let canon_parent = validate_remote_dir_path(parent_dir, &cfg)?;
        let clean_name = validate_clean_entry_name(name)?;
        let target = canon_parent.join(&clean_name);
        if target.exists() {
            anyhow::bail!("Folder atau file '{}' sudah ada", clean_name);
        }
        fs::create_dir(&target)
            .with_context(|| format!("Gagal membuat folder '{}'", clean_name))?;
        let created = strip_windows_verbatim(&target);
        Ok((created, format!("Folder '{}' berhasil dibuat", clean_name)))
    })();

    match res {
        Ok((result_path, message)) => channel
            .write_json(&RpcResponse::RemoteFsOk {
                result_path,
                message: Some(message),
                size_bytes: None,
            })
            .is_ok(),
        Err(e) => {
            let _ = channel.write_json(&RpcResponse::Error {
                message: e.to_string(),
            });
            true
        }
    }
}

fn handle_rpc_remote_rename(
    channel: &mut EncryptedChannel,
    state: &Arc<LinkServerState>,
    path: &str,
    new_name: &str,
) -> bool {
    let cfg = state.config.read().unwrap().clone();
    let res: Result<(String, String)> = (|| {
        let canon = validate_remote_existing_path(path, &cfg, false)?;
        if is_root_path(&canon) {
            anyhow::bail!("Tidak dapat mengganti nama root drive");
        }
        let clean_name = validate_clean_entry_name(new_name)?;
        let parent = canon
            .parent()
            .ok_or_else(|| anyhow!("Tidak dapat menentukan folder induk"))?;
        let target = parent.join(&clean_name);

        let same_item = canon
            .file_name()
            .and_then(|s| s.to_str())
            .map(|cur| {
                if cfg!(windows) {
                    cur.eq_ignore_ascii_case(&clean_name)
                } else {
                    cur == clean_name
                }
            })
            .unwrap_or(false);
        if target.exists() && !same_item {
            anyhow::bail!("Nama tujuan '{}' sudah digunakan", clean_name);
        }
        fs::rename(&canon, &target)
            .with_context(|| format!("Gagal mengganti nama menjadi '{}'", clean_name))?;
        let renamed = strip_windows_verbatim(&target);
        Ok((renamed, format!("Berhasil diubah menjadi '{}'", clean_name)))
    })();

    match res {
        Ok((result_path, message)) => channel
            .write_json(&RpcResponse::RemoteFsOk {
                result_path,
                message: Some(message),
                size_bytes: None,
            })
            .is_ok(),
        Err(e) => {
            let _ = channel.write_json(&RpcResponse::Error {
                message: e.to_string(),
            });
            true
        }
    }
}

fn handle_rpc_create_share_link(
    channel: &mut EncryptedChannel,
    state: &Arc<LinkServerState>,
    paths: &[String],
    expires_in_secs: u64,
    password: Option<String>,
) -> bool {
    let mut cfg = state.config.read().unwrap().clone();
    // A phone file is uploaded to save_dir first, and then shared from there.
    cfg.shared_archive_dirs.push(cfg.save_dir.clone());
    let res = paths
        .iter()
        .map(|p| validate_remote_file_path(p, &cfg).map(|c| strip_windows_verbatim(&c)))
        .collect::<Result<Vec<String>>>()
        .and_then(|paths| create_share_link(paths, expires_in_secs, password));
    let resp = match res {
        Ok(url) => RpcResponse::RemoteFsOk {
            result_path: url,
            message: None,
            size_bytes: None,
        },
        Err(e) => RpcResponse::Error {
            message: e.to_string(),
        },
    };
    channel.write_json(&resp).is_ok()
}

#[cfg(feature = "share")]
fn create_share_link(
    paths: Vec<String>,
    expires_in_secs: u64,
    password: Option<String>,
) -> Result<String> {
    crate::share::create_from_phone(crate::share::CreateShareRequest {
        paths,
        expires_in_secs,
        password,
    })
    .map_err(|e| anyhow!(e))
}

#[cfg(not(feature = "share"))]
fn create_share_link(_: Vec<String>, _: u64, _: Option<String>) -> Result<String> {
    anyhow::bail!("Perangkat ini tidak bisa membuat link share")
}

fn handle_rpc_remote_delete(
    channel: &mut EncryptedChannel,
    state: &Arc<LinkServerState>,
    path: &str,
) -> bool {
    let cfg = state.config.read().unwrap().clone();
    let res: Result<(String, String)> = (|| {
        if !cfg.allow_remote_delete {
            anyhow::bail!(
                "Akses ditolak: hapus file jarak jauh dinonaktifkan pada PC (allowRemoteDelete = false)"
            );
        }
        let canon = validate_remote_existing_path(path, &cfg, false)?;
        if is_root_path(&canon) {
            anyhow::bail!("Akses ditolak: tidak dapat menghapus root drive ({})", strip_windows_verbatim(&canon));
        }
        let display_path = strip_windows_verbatim(&canon);
        if canon.is_dir() {
            fs::remove_dir_all(&canon)
                .with_context(|| format!("Gagal menghapus folder '{}'", display_path))?;
        } else {
            fs::remove_file(&canon)
                .with_context(|| format!("Gagal menghapus file '{}'", display_path))?;
        }
        Ok((display_path.clone(), format!("Berhasil dihapus: {}", display_path)))
    })();

    match res {
        Ok((result_path, message)) => channel
            .write_json(&RpcResponse::RemoteFsOk {
                result_path,
                message: Some(message),
                size_bytes: None,
            })
            .is_ok(),
        Err(e) => {
            let _ = channel.write_json(&RpcResponse::Error {
                message: e.to_string(),
            });
            true
        }
    }
}

fn handle_rpc_remote_compress(
    channel: &mut EncryptedChannel,
    state: &Arc<LinkServerState>,
    paths: &[String],
    output_path: &str,
    format: &str,
    mode: u8,
) -> bool {
    let cfg = state.config.read().unwrap().clone();
    let res: Result<(String, String, u64)> = (|| {
        if paths.is_empty() {
            anyhow::bail!("Daftar path yang akan dikompres kosong");
        }
        let mut validated_inputs = Vec::with_capacity(paths.len());
        for p in paths {
            let canon = validate_remote_existing_path(p, &cfg, true)?;
            validated_inputs.push(PathBuf::from(strip_windows_verbatim(&canon)));
        }

        let trimmed_out = output_path.trim();
        if trimmed_out.is_empty() {
            anyhow::bail!("Path output arsip kosong");
        }
        let out_pb = Path::new(trimmed_out);
        let out_parent = out_pb
            .parent()
            .filter(|p| !p.as_os_str().is_empty())
            .ok_or_else(|| anyhow!("Folder tujuan output tidak valid"))?;
        let out_parent_str = out_parent.to_string_lossy();
        let canon_parent = validate_remote_dir_path(&out_parent_str, &cfg)?;
        let out_name_raw = out_pb
            .file_name()
            .and_then(|s| s.to_str())
            .ok_or_else(|| anyhow!("Nama file output tidak valid"))?;
        let clean_out_name = validate_clean_entry_name(out_name_raw)?;
        let final_out = PathBuf::from(strip_windows_verbatim(&canon_parent.join(clean_out_name)));

        let fmt = if format.trim().is_empty() {
            "rzx"
        } else {
            format.trim()
        };
        let comp_mode = CompressionMode::from(mode as i32);

        let outcome = archive::compress_pro(
            &validated_inputs,
            &final_out,
            fmt,
            comp_mode,
            None,
            0,
            0,
            true,
            None,
        )?;
        let out_str = strip_windows_verbatim(&outcome.output_path);
        let msg = format!(
            "Berhasil mengompres {} file ({} byte) ke {}",
            outcome.file_count, outcome.output_size, out_str
        );
        Ok((out_str, msg, outcome.output_size))
    })();

    match res {
        Ok((result_path, message, size_bytes)) => channel
            .write_json(&RpcResponse::RemoteFsOk {
                result_path,
                message: Some(message),
                size_bytes: Some(size_bytes),
            })
            .is_ok(),
        Err(e) => {
            let _ = channel.write_json(&RpcResponse::Error {
                message: e.to_string(),
            });
            true
        }
    }
}

fn is_supported_shared_archive(path: &Path) -> Option<ArchiveFormat> {
    let lower = path
        .file_name()
        .and_then(|s| s.to_str())
        .unwrap_or("")
        .to_ascii_lowercase();

    if lower.ends_with(".rprtmp") {
        return None;
    }
    // Skip secondary split parts (.002, .003, ...) so only .001 appears
    if let Some(dot_idx) = lower.rfind('.') {
        let ext = &lower[dot_idx + 1..];
        if ext.len() == 3 && ext.chars().all(|c| c.is_ascii_digit()) && ext != "001" {
            return None;
        }
    }

    let fmt = ArchiveFormat::detect(path)?;
    match fmt {
        ArchiveFormat::Rzx
        | ArchiveFormat::Zip
        | ArchiveFormat::Rar
        | ArchiveFormat::SevenZ
        | ArchiveFormat::Tar
        | ArchiveFormat::TarGz
        | ArchiveFormat::TarBz2
        | ArchiveFormat::TarXz
        | ArchiveFormat::TarZst
        | ArchiveFormat::Iso => Some(fmt),
        ArchiveFormat::Gz | ArchiveFormat::Bz2 | ArchiveFormat::Xz | ArchiveFormat::Zst => None,
    }
}

fn scan_shared_archives(shared_dirs: &[String]) -> Vec<RemoteArchiveItem> {
    let mut items = Vec::new();
    let mut seen_canon: HashSet<PathBuf> = HashSet::new();

    for dir_str in shared_dirs {
        let trimmed = dir_str.trim();
        if trimmed.is_empty() {
            continue;
        }
        let dir_path = Path::new(trimmed);
        if !dir_path.is_dir() {
            continue;
        }

        for entry in WalkDir::new(dir_path)
            .max_depth(4)
            .follow_links(false)
            .into_iter()
            .filter_map(|e| e.ok())
        {
            if !entry.file_type().is_file() {
                continue;
            }
            let path = entry.path();
            let Some(fmt) = is_supported_shared_archive(path) else {
                continue;
            };
            let Ok(canon) = fs::canonicalize(path) else {
                continue;
            };
            if !seen_canon.insert(canon.clone()) {
                continue;
            }
            let meta = match entry.metadata() {
                Ok(m) => m,
                Err(_) => continue,
            };
            let modified_ms = meta
                .modified()
                .ok()
                .and_then(|t| t.duration_since(UNIX_EPOCH).ok())
                .map(|d| d.as_millis() as u64)
                .unwrap_or(0);
            let name = path
                .file_name()
                .and_then(|s| s.to_str())
                .unwrap_or("archive")
                .to_string();

            items.push(RemoteArchiveItem {
                name,
                path: strip_windows_verbatim(&canon),
                size_bytes: meta.len(),
                format: fmt.as_str().to_string(),
                modified_ms,
            });
        }
    }

    items.sort_by(|a, b| a.name.to_lowercase().cmp(&b.name.to_lowercase()));
    items
}

fn is_path_within_shared_dirs(
    canon_target: &Path,
    shared_dirs: &[String],
    allow_equal: bool,
) -> bool {
    for dir_str in shared_dirs {
        let d = dir_str.trim();
        if d.is_empty() {
            continue;
        }
        let Ok(canon_dir) = fs::canonicalize(d) else {
            continue;
        };
        if canon_dir.is_dir()
            && canon_target.starts_with(&canon_dir)
            && (allow_equal || canon_target != canon_dir)
        {
            return true;
        }
    }
    false
}

fn is_root_path(canon: &Path) -> bool {
    if canon.parent().is_none() {
        return true;
    }
    let s = strip_windows_verbatim(canon);
    if s == "/" || s == "\\" {
        return true;
    }
    let bytes = s.as_bytes();
    if bytes.len() <= 3
        && bytes.first().map(|b| b.is_ascii_alphabetic()).unwrap_or(false)
        && bytes.get(1) == Some(&b':')
    {
        return bytes.len() == 2 || matches!(bytes.get(2), Some(b'\\') | Some(b'/'));
    }
    false
}

fn validate_clean_entry_name(raw: &str) -> Result<String> {
    let name = raw.trim();
    if name.is_empty() || name == "." || name == ".." {
        anyhow::bail!("Nama file/folder tidak valid");
    }
    if name
        .chars()
        .any(|c| matches!(c, '/' | '\\' | '\0' | ':' | '<' | '>' | '"' | '|' | '?' | '*') || c.is_control())
    {
        anyhow::bail!("Nama file/folder mengandung karakter terlarang");
    }
    let mut comps = Path::new(name).components();
    match (comps.next(), comps.next()) {
        (Some(std::path::Component::Normal(_)), None) => Ok(name.to_string()),
        _ => anyhow::bail!("Nama file/folder harus berupa satu segmen tanpa path"),
    }
}

fn validate_remote_dir_path(path: &str, cfg: &LinkConfig) -> Result<PathBuf> {
    let trimmed = path.trim();
    if trimmed.is_empty() {
        anyhow::bail!("Path folder kosong");
    }
    let canon = fs::canonicalize(trimmed)
        .with_context(|| format!("Folder tidak ditemukan: {}", trimmed))?;
    if !canon.is_dir() {
        anyhow::bail!("Target bukan folder yang valid: {}", trimmed);
    }
    if !cfg.allow_full_browse && !is_path_within_shared_dirs(&canon, &cfg.shared_archive_dirs, true) {
        anyhow::bail!("Akses ditolak: folder berada di luar sharedArchiveDirs");
    }
    Ok(canon)
}

fn validate_remote_file_path(path: &str, cfg: &LinkConfig) -> Result<PathBuf> {
    let trimmed = path.trim();
    if trimmed.is_empty() {
        anyhow::bail!("Path file kosong");
    }
    let canon = fs::canonicalize(trimmed)
        .with_context(|| format!("File tidak ditemukan: {}", trimmed))?;
    if !canon.is_file() {
        anyhow::bail!("Target bukan file reguler yang valid: {}", trimmed);
    }
    if !cfg.allow_full_browse && !is_path_within_shared_dirs(&canon, &cfg.shared_archive_dirs, false)
    {
        anyhow::bail!("Akses ditolak: file berada di luar sharedArchiveDirs");
    }
    Ok(canon)
}

fn validate_remote_existing_path(path: &str, cfg: &LinkConfig, allow_equal: bool) -> Result<PathBuf> {
    let trimmed = path.trim();
    if trimmed.is_empty() {
        anyhow::bail!("Path kosong");
    }
    let canon = fs::canonicalize(trimmed)
        .with_context(|| format!("Path tidak ditemukan: {}", trimmed))?;
    if !cfg.allow_full_browse
        && !is_path_within_shared_dirs(&canon, &cfg.shared_archive_dirs, allow_equal)
    {
        anyhow::bail!("Akses ditolak: path berada di luar sharedArchiveDirs");
    }
    Ok(canon)
}

fn validate_remote_archive_path(archive_path: &str, cfg: &LinkConfig) -> Result<PathBuf> {
    let trimmed = archive_path.trim();
    if trimmed.is_empty() {
        anyhow::bail!("Path arsip kosong");
    }
    let canon_file = fs::canonicalize(trimmed)
        .with_context(|| format!("Arsip tidak ditemukan: {}", trimmed))?;
    if !canon_file.is_file() {
        anyhow::bail!("Target bukan file arsip yang valid");
    }

    if !cfg.allow_full_browse
        && !is_path_within_shared_dirs(&canon_file, &cfg.shared_archive_dirs, false)
    {
        anyhow::bail!("Akses ditolak: arsip berada di luar sharedArchiveDirs");
    }

    if ArchiveFormat::detect(&canon_file).is_none() {
        anyhow::bail!("Format arsip tidak didukung");
    }

    Ok(canon_file)
}

pub fn detect_tailscale_ip() -> Option<String> {
    // 100.100.100.100 is Tailscale's universal MagicDNS / Quad100 address inside 100.64.0.0/10.
    // UDP connect() queries the OS routing table without sending any packet (< 0.1 ms).
    if let Ok(sock) = UdpSocket::bind("0.0.0.0:0") {
        if sock.connect("100.100.100.100:53").is_ok() {
            if let Ok(local_addr) = sock.local_addr() {
                if let std::net::IpAddr::V4(v4) = local_addr.ip() {
                    let o = v4.octets();
                    if o[0] == 100 && (64..=127).contains(&o[1]) {
                        return Some(v4.to_string());
                    }
                }
            }
        }
    }
    None
}

pub fn get_local_lan_ips() -> Vec<String> {
    let mut ips = Vec::new();
    for probe in [
        "8.8.8.8:80",
        "192.168.1.1:80",
        "192.168.0.1:80",
        "10.0.0.1:80",
        "172.16.0.1:80",
    ] {
        if let Ok(sock) = UdpSocket::bind("0.0.0.0:0") {
            if sock.connect(probe).is_ok() {
                if let Ok(local_addr) = sock.local_addr() {
                    let ip = local_addr.ip();
                    if !ip.is_loopback() && !ip.is_unspecified() {
                        let s = ip.to_string();
                        if !ips.contains(&s) {
                            ips.push(s);
                        }
                    }
                }
            }
        }
    }
    ips
}

pub fn discover_lan_devices(timeout_ms: u64) -> Vec<DiscoveredDevice> {
    let timeout = Duration::from_millis(timeout_ms.clamp(100, 10_000));
    let mut found = Vec::new();
    let mut seen: HashSet<(String, String, u16)> = HashSet::new();

    // Check USB adb reverse tunnel (127.0.0.1:47821) with 200ms connect timeout
    let usb_sock_addr = SocketAddr::from(([127, 0, 0, 1], DEFAULT_LINK_PORT));
    if TcpStream::connect_timeout(&usb_sock_addr, Duration::from_millis(200)).is_ok() {
        let dev = DiscoveredDevice {
            device_id: "usb-adb-local".to_string(),
            device_name: "PC via USB (ADB)".to_string(),
            addr: "127.0.0.1".to_string(),
            port: DEFAULT_LINK_PORT,
            route: "usb".to_string(),
        };
        seen.insert((dev.device_id.clone(), dev.addr.clone(), dev.port));
        found.push(dev);
    }

    if let Ok(udp) = UdpSocket::bind("0.0.0.0:0") {
        let _ = udp.set_broadcast(true);
        let _ = udp.send_to(DISCOVERY_MAGIC, ("255.255.255.255", DEFAULT_DISCOVERY_PORT));
        let _ = udp.send_to(DISCOVERY_MAGIC, ("127.0.0.1", DEFAULT_DISCOVERY_PORT));

        let deadline = Instant::now() + timeout;
        let mut buf = [0u8; 4096];
        loop {
            let now = Instant::now();
            if now >= deadline {
                break;
            }
            let remaining = deadline - now;
            let _ = udp.set_read_timeout(Some(remaining.min(Duration::from_millis(120))));
            match udp.recv_from(&mut buf) {
                Ok((n, src_addr)) => {
                    if let Ok(mut dev) = serde_json::from_slice::<DiscoveredDevice>(&buf[..n]) {
                        if dev.addr.trim().is_empty()
                            || dev.addr == "0.0.0.0"
                            || !src_addr.ip().is_loopback()
                        {
                            dev.addr = src_addr.ip().to_string();
                        }
                        if dev.port == 0 {
                            dev.port = DEFAULT_LINK_PORT;
                        }
                        if dev.route.trim().is_empty() {
                            dev.route = "lan".to_string();
                        }
                        let key = (dev.device_id.clone(), dev.addr.clone(), dev.port);
                        if seen.insert(key) {
                            found.push(dev);
                        }
                    }
                }
                Err(e)
                    if e.kind() == io::ErrorKind::WouldBlock
                        || e.kind() == io::ErrorKind::TimedOut =>
                {
                    continue;
                }
                Err(_) => break,
            }
        }
    }

    found
}

pub fn resolve_best_route(
    lan_addrs: &[String],
    usb_addr: Option<&str>,
    allow_usb: bool,
    allow_lan: bool,
) -> Option<(String, String)> {
    if allow_usb {
        if let Some(usb) = usb_addr {
            let trimmed = usb.trim();
            if !trimmed.is_empty()
                && connect_with_timeout(trimmed, Duration::from_millis(250)).is_ok()
            {
                return Some((trimmed.to_string(), "usb".to_string()));
            }
        }
    }

    if allow_lan {
        for lan in lan_addrs {
            let trimmed = lan.trim();
            if trimmed.is_empty() {
                continue;
            }
            if connect_with_timeout(trimmed, Duration::from_millis(600)).is_ok() {
                return Some((trimmed.to_string(), "lan".to_string()));
            }
        }
    }

    None
}

pub fn pair_with_peer_with_secret(
    addr: &str,
    pin: &str,
    secret_hex: &str,
    my_device_id: &str,
    my_device_name: &str,
) -> Result<(TrustedPeer, String)> {
    let secret_bytes = if secret_hex.trim().is_empty() {
        pin_bootstrap_secret(pin.trim()).to_vec()
    } else {
        decode_hex(secret_hex)?
    };

    let mut channel = EncryptedChannel::connect(addr, &secret_bytes)?;
    let route = infer_route(addr, channel.stream.peer_ip());
    let dev_id = if my_device_id.trim().is_empty() {
        next_unique_id("dev")
    } else {
        my_device_id.to_string()
    };
    let dev_name = if my_device_name.trim().is_empty() {
        "RustyZip Peer".to_string()
    } else {
        my_device_name.to_string()
    };

    channel.write_json(&RpcRequest::Pair {
        device_id: dev_id,
        device_name: dev_name,
        pin: pin.to_string(),
        route: Some(route.clone()),
    })?;

    match channel.read_json::<RpcResponse>()? {
        Some(RpcResponse::PairOk {
            device_id,
            device_name,
            secret_hex: server_secret_hex,
        }) => {
            let peer = TrustedPeer {
                device_id,
                device_name,
                last_addr: addr.to_string(),
                last_route: route,
                paired_at_ms: now_ms(),
            };
            Ok((peer, server_secret_hex))
        }
        Some(RpcResponse::Error { message }) => Err(anyhow!("{}", message)),
        Some(_) => Err(anyhow!("Respon server tidak terduga saat pairing")),
        None => Err(anyhow!("Server menutup koneksi saat pairing")),
    }
}

pub fn pair_with_peer(
    addr: &str,
    pin: &str,
    secret_hex: &str,
    my_device_id: &str,
    my_device_name: &str,
) -> Result<TrustedPeer> {
    let (peer, _) = pair_with_peer_with_secret(addr, pin, secret_hex, my_device_id, my_device_name)?;
    Ok(peer)
}

pub fn ping_peer(addr: &str, secret_hex: &str) -> Result<serde_json::Value> {
    let secret_bytes = decode_hex(secret_hex)?;
    let mut channel = EncryptedChannel::connect(addr, &secret_bytes)?;
    channel.write_json(&RpcRequest::Ping)?;

    match channel.read_json::<RpcResponse>()? {
        Some(RpcResponse::PingOk {
            device_name,
            device_id,
            version,
            shared_archive_count,
        }) => Ok(serde_json::json!({
            "ok": true,
            "deviceName": device_name,
            "deviceId": device_id,
            "version": version,
            "sharedArchiveCount": shared_archive_count,
        })),
        Some(RpcResponse::Error { message }) => Err(anyhow!("{}", message)),
        Some(_) => Err(anyhow!("Respon server tidak terduga saat ping")),
        None => Err(anyhow!("Server menutup koneksi saat ping")),
    }
}

fn check_cancelled(cancel: Option<&AtomicBool>) -> Result<()> {
    if cancel.map_or(false, |f| f.load(Ordering::Relaxed)) {
        anyhow::bail!("{}", CANCELLED_ERR_MARKER);
    }
    Ok(())
}

#[allow(clippy::too_many_arguments)]
pub fn send_files_to_peer(
    addr: &str,
    secret_hex: &str,
    my_device_name: &str,
    input_paths: &[String],
    auto_pack_rzx: bool,
    route: &str,
    progress: Option<&ProgressCallback<'_>>,
    cancel: Option<&AtomicBool>,
) -> Result<Vec<TransferRecord>> {
    send_files_to_peer_dir(
        addr,
        secret_hex,
        my_device_name,
        input_paths,
        auto_pack_rzx,
        route,
        None,
        progress,
        cancel,
    )
}

#[allow(clippy::too_many_arguments)]
pub fn send_files_to_peer_dir(
    addr: &str,
    secret_hex: &str,
    my_device_name: &str,
    input_paths: &[String],
    auto_pack_rzx: bool,
    route: &str,
    dest_dir: Option<&str>,
    progress: Option<&ProgressCallback<'_>>,
    cancel: Option<&AtomicBool>,
) -> Result<Vec<TransferRecord>> {
    let target_dest_dir = dest_dir
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .map(|s| s.to_string());
    if input_paths.is_empty() {
        anyhow::bail!("Daftar file yang dikirim kosong");
    }
    check_cancelled(cancel)?;

    let mut path_bufs = Vec::with_capacity(input_paths.len());
    for p in input_paths {
        let pb = PathBuf::from(p);
        if !pb.exists() {
            anyhow::bail!("Path tidak ditemukan: {}", p);
        }
        path_bufs.push(pb);
    }

    let secret_bytes = decode_hex(secret_hex)?;
    let should_pack =
        auto_pack_rzx && (path_bufs.len() > 1 || path_bufs[0].is_dir());

    let mut packed_temp_guard = TempFileGuard(None);
    let files_to_send: Vec<(PathBuf, String)> = if should_pack {
        let mut key_hasher = blake3::Hasher::new();
        for pb in &path_bufs {
            key_hasher.update(pb.to_string_lossy().as_bytes());
            if let Ok(m) = fs::metadata(pb) {
                key_hasher.update(&m.len().to_le_bytes());
                if let Ok(mod_t) = m.modified() {
                    if let Ok(d) = mod_t.duration_since(UNIX_EPOCH) {
                        key_hasher.update(&d.as_secs().to_le_bytes());
                    }
                }
            }
        }
        let pack_key: String = key_hasher.finalize().to_hex().chars().take(16).collect();
        let temp_rzx = std::env::temp_dir().join(format!("rpr_pack_{}.rzx", pack_key));
        let bundle_name = if path_bufs.len() == 1 {
            let base = path_bufs[0]
                .file_name()
                .and_then(|s| s.to_str())
                .map(sanitize_segment)
                .unwrap_or_else(|| "folder".to_string());
            format!("{}.rzx", base)
        } else {
            format!("RustyZip_Bundle_{}.rzx", pack_key)
        };
        packed_temp_guard = TempFileGuard(Some(temp_rzx.clone()));

        if let Some(cb) = progress {
            cb(0, 1, &bundle_name);
        }
        check_cancelled(cancel)?;

        let reuse_pack = temp_rzx.metadata().map(|m| m.len() > 0).unwrap_or(false)
            && rzx::verify_rzx_structure(&temp_rzx, None).is_ok();
        if !reuse_pack {
            rzx::create_rzx(
                &path_bufs,
                &temp_rzx,
                CompressionMode::FastSmart,
                None,
                0,
                None,
                cancel,
            )?;
        }
        vec![(temp_rzx, bundle_name)]
    } else {
        let mut collected = Vec::new();
        for pb in &path_bufs {
            if pb.is_file() {
                let name = pb
                    .file_name()
                    .and_then(|s| s.to_str())
                    .map(sanitize_received_filename)
                    .unwrap_or_else(|| "file".to_string());
                collected.push((pb.clone(), name));
            } else if pb.is_dir() {
                for entry in WalkDir::new(pb)
                    .follow_links(false)
                    .into_iter()
                    .filter_map(|e| e.ok())
                {
                    if entry.file_type().is_file() {
                        let p = entry.path().to_path_buf();
                        let name = p
                            .file_name()
                            .and_then(|s| s.to_str())
                            .map(sanitize_received_filename)
                            .unwrap_or_else(|| "file".to_string());
                        collected.push((p, name));
                    }
                }
            }
        }
        if collected.is_empty() {
            anyhow::bail!("Tidak ada file untuk dikirim");
        }
        collected
    };

    check_cancelled(cancel)?;
    let total_overall_bytes: u64 = files_to_send
        .iter()
        .map(|(p, _)| fs::metadata(p).map(|m| m.len()).unwrap_or(0))
        .sum();

    // Pre-hash all files BEFORE opening TCP so slow mobile storage never triggers server IO_TIMEOUT
    let mut prepared_files = Vec::with_capacity(files_to_send.len());
    for (file_path, wire_name) in files_to_send {
        check_cancelled(cancel)?;
        let (blake3_hex, file_size) = archive::hash_file_fast(&file_path)?;
        prepared_files.push((file_path, wire_name, blake3_hex, file_size));
    }

    let mut channel_opt: Option<EncryptedChannel> = Some(EncryptedChannel::connect(addr, &secret_bytes)?);
    let effective_route = if route.trim().is_empty() {
        infer_route(
            addr,
            channel_opt.as_ref().and_then(|c| c.stream.peer_ip()),
        )
    } else {
        route.to_string()
    };
    let sender_name = if my_device_name.trim().is_empty() {
        "RustyZip Peer".to_string()
    } else {
        my_device_name.to_string()
    };

    let mut completed_before: u64 = 0;
    let mut records = Vec::with_capacity(prepared_files.len());

    let send_all_res: Result<()> = (|| {
        for (file_path, wire_name, blake3_hex, file_size) in prepared_files {
            check_cancelled(cancel)?;
            let mut last_err: Option<anyhow::Error> = None;

            for attempt in 0..=MAX_TRANSFER_RETRIES {
                check_cancelled(cancel)?;
                if channel_opt.is_none() {
                    match EncryptedChannel::connect(addr, &secret_bytes) {
                        Ok(ch) => channel_opt = Some(ch),
                        Err(e) => {
                            last_err = Some(e);
                            if attempt < MAX_TRANSFER_RETRIES {
                                let secs = (1u64 << attempt.min(3)).min(8);
                                thread::sleep(Duration::from_secs(secs));
                                continue;
                            } else {
                                break;
                            }
                        }
                    }
                }
                let channel = channel_opt.as_mut().unwrap();
                let t_file = Instant::now();

                let mut server_rejected = false;
                let attempt_res: Result<TransferRecord> = (|| {
                    channel.write_json(&RpcRequest::SendFile {
                        file_name: wire_name.clone(),
                        total_bytes: file_size,
                        blake3_hex: blake3_hex.clone(),
                        peer_name: sender_name.clone(),
                        route: Some(effective_route.clone()),
                        allow_resume: true,
                        dest_dir: target_dest_dir.clone(),
                    })?;

                    let resume_offset = match channel.read_json::<RpcResponse>()? {
                        Some(RpcResponse::Ready) => 0u64,
                        Some(RpcResponse::ReadyAt { resume_offset }) => resume_offset.min(file_size),
                        Some(RpcResponse::Error { message }) => {
                            server_rejected = true;
                            anyhow::bail!("{}", message);
                        }
                        Some(_) => anyhow::bail!("Respon server tidak terduga sebelum stream file"),
                        None => anyhow::bail!("Server menutup koneksi sebelum stream file"),
                    };

                    let f = open_sequential(&file_path)?;
                    let mut reader = BufReader::with_capacity(512 * 1024, f);
                    if resume_offset > 0 {
                        reader.seek(SeekFrom::Start(resume_offset))?;
                    }
                    let mut buf = vec![0u8; STREAM_CHUNK_SIZE];
                    let mut file_sent: u64 = resume_offset;

                    if let Some(cb) = progress {
                        cb(
                            completed_before + file_sent,
                            total_overall_bytes.max(1),
                            &wire_name,
                        );
                    }

                    loop {
                        check_cancelled(cancel)?;
                        let n = reader.read(&mut buf)?;
                        if n == 0 {
                            break;
                        }
                        channel.write_frame(&buf[..n])?;
                        file_sent += n as u64;
                        if let Some(cb) = progress {
                            cb(
                                completed_before + file_sent,
                                total_overall_bytes.max(1),
                                &wire_name,
                            );
                            check_cancelled(cancel)?;
                        }
                    }

                    // Send EOF sentinel frame
                    channel.write_frame(&[])?;
                    channel.flush()?;

                    match channel.read_json::<RpcResponse>()? {
                        Some(RpcResponse::SendFileOk {
                            saved_path,
                            bytes_received,
                            peer_name,
                        }) => {
                            let elapsed = t_file.elapsed().as_secs_f64().max(0.001);
                            let delta = file_sent.saturating_sub(resume_offset);
                            Ok(TransferRecord {
                                id: next_unique_id("tx"),
                                direction: "outgoing".to_string(),
                                peer_name,
                                file_name: wire_name.clone(),
                                saved_path: Some(saved_path),
                                total_bytes: file_size,
                                transferred_bytes: bytes_received,
                                speed_bytes_per_sec: (delta as f64 / elapsed)
                                    .max(file_sent as f64 / elapsed)
                                    as u64,
                                status: "completed".to_string(),
                                route: effective_route.clone(),
                                timestamp_ms: now_ms(),
                                error: None,
                            })
                        }
                        Some(RpcResponse::Error { message }) => anyhow::bail!("{}", message),
                        Some(_) => anyhow::bail!("Respon server tidak terduga setelah stream file"),
                        None => anyhow::bail!("Server menutup koneksi sebelum konfirmasi file"),
                    }
                })();

                match attempt_res {
                    Ok(rec) => {
                        records.push(rec);
                        completed_before += file_size;
                        last_err = None;
                        break;
                    }
                    Err(e) => {
                        if server_rejected || e.to_string().contains(CANCELLED_ERR_MARKER) {
                            return Err(e);
                        }
                        channel_opt = None;
                        last_err = Some(e);
                        if attempt < MAX_TRANSFER_RETRIES {
                            let secs = (1u64 << attempt.min(3)).min(8);
                            thread::sleep(Duration::from_secs(secs));
                        }
                    }
                }
            }

            if let Some(e) = last_err {
                return Err(e);
            }
        }
        Ok(())
    })();

    if let Err(e) = send_all_res {
        // Keep auto-packed .rzx cache on network failures so retrying skips re-compression
        if should_pack && !e.to_string().contains(CANCELLED_ERR_MARKER) {
            packed_temp_guard.disarm();
        }
        return Err(e);
    }

    if let Some(cb) = progress {
        if let Some(last) = records.last() {
            cb(
                total_overall_bytes.max(1),
                total_overall_bytes.max(1),
                &last.file_name,
            );
        }
    }

    drop(packed_temp_guard);
    Ok(records)
}

pub fn list_remote_archives(addr: &str, secret_hex: &str) -> Result<Vec<RemoteArchiveItem>> {
    let secret_bytes = decode_hex(secret_hex)?;
    let mut channel = EncryptedChannel::connect(addr, &secret_bytes)?;
    channel.write_json(&RpcRequest::ListSharedArchives)?;

    match channel.read_json::<RpcResponse>()? {
        Some(RpcResponse::ArchiveList { items }) => Ok(items),
        Some(RpcResponse::Error { message }) => Err(anyhow!("{}", message)),
        Some(_) => Err(anyhow!("Respon server tidak terduga saat listing arsip")),
        None => Err(anyhow!("Server menutup koneksi saat listing arsip")),
    }
}

pub fn peek_remote_archive(
    addr: &str,
    secret_hex: &str,
    archive_path: &str,
    password: Option<&str>,
) -> Result<Vec<ArchiveEntry>> {
    let secret_bytes = decode_hex(secret_hex)?;
    let mut channel = EncryptedChannel::connect(addr, &secret_bytes)?;
    channel.write_json(&RpcRequest::PeekArchive {
        archive_path: archive_path.to_string(),
        password: password.filter(|p| !p.is_empty()).map(|s| s.to_string()),
    })?;

    match channel.read_json::<RpcResponse>()? {
        Some(RpcResponse::ArchiveEntries { entries }) => Ok(entries),
        Some(RpcResponse::Error { message }) => Err(anyhow!("{}", message)),
        Some(_) => Err(anyhow!("Respon server tidak terduga saat peek arsip")),
        None => Err(anyhow!("Server menutup koneksi saat peek arsip")),
    }
}

pub fn pull_remote_entry(
    addr: &str,
    secret_hex: &str,
    archive_path: &str,
    entry_path: &str,
    dest_dir: &str,
    password: Option<&str>,
) -> Result<String> {
    let dest_root = Path::new(dest_dir.trim());
    if dest_dir.trim().is_empty() {
        anyhow::bail!("Folder tujuan (destDir) kosong");
    }
    fs::create_dir_all(dest_root)?;

    let secret_bytes = decode_hex(secret_hex)?;
    let mut key_h = blake3::Hasher::new();
    key_h.update(archive_path.as_bytes());
    key_h.update(b"::");
    key_h.update(entry_path.as_bytes());
    let entry_key = key_h.finalize().to_hex().to_string();
    let fallback_name = Path::new(entry_path)
        .file_name()
        .and_then(|s| s.to_str())
        .map(sanitize_received_filename)
        .unwrap_or_else(|| "extracted_file".to_string());
    let part_path = resume_part_path(dest_root, &fallback_name, &entry_key);

    let mut final_file_name = fallback_name;
    let mut last_err: Option<anyhow::Error> = None;

    for attempt in 0..=MAX_TRANSFER_RETRIES {
        let existing_len = part_path.metadata().map(|m| m.len()).unwrap_or(0);
        let attempt_res: Result<()> = (|| {
            let mut channel = EncryptedChannel::connect(addr, &secret_bytes)?;
            channel.write_json(&RpcRequest::PullRemoteEntry {
                archive_path: archive_path.to_string(),
                entry_path: entry_path.to_string(),
                password: password.filter(|p| !p.is_empty()).map(|s| s.to_string()),
                offset: existing_len,
            })?;

            let (file_name, total_bytes, blake3_hex) = match channel.read_json::<RpcResponse>()? {
                Some(RpcResponse::PullEntryHeader {
                    file_name,
                    total_bytes,
                    blake3_hex,
                }) => (file_name, total_bytes, blake3_hex),
                Some(RpcResponse::Error { message }) => anyhow::bail!("{}", message),
                Some(_) => anyhow::bail!("Respon server tidak terduga saat pull entri"),
                None => anyhow::bail!("Server menutup koneksi saat pull entri"),
            };
            final_file_name = file_name;

            let mut resume_from = if existing_len > 0 && existing_len <= total_bytes {
                existing_len
            } else {
                0u64
            };
            let mut f = if resume_from > 0 {
                let mut file = OpenOptions::new().read(true).write(true).open(&part_path)?;
                file.seek(SeekFrom::Start(resume_from))?;
                file
            } else {
                let file = File::create(&part_path)?;
                resume_from = 0;
                file
            };
            advise_sequential(&f);
            let mut writer = BufWriter::with_capacity(512 * 1024, &mut f);
            let mut received: u64 = resume_from;

            loop {
                match channel.read_frame()? {
                    FrameRead::Eof => {
                        anyhow::bail!("Koneksi terputus sebelum entri selesai diterima");
                    }
                    FrameRead::Data(chunk) => {
                        if chunk.is_empty() {
                            break;
                        }
                        let next = received
                            .checked_add(chunk.len() as u64)
                            .ok_or_else(|| anyhow!("Ukuran entri overflow"))?;
                        if next > total_bytes {
                            anyhow::bail!("Data entri melebihi ukuran yang dijanjikan");
                        }
                        writer.write_all(&chunk)?;
                        received = next;
                    }
                }
            }

            writer.flush()?;
            drop(writer);
            f.sync_all()?;
            drop(f);

            if received != total_bytes {
                anyhow::bail!(
                    "Ukuran entri tidak lengkap: diterima {} dari {} byte",
                    received,
                    total_bytes
                );
            }

            let (actual_hex, _) = archive::hash_file_fast(&part_path)?;
            if actual_hex != blake3_hex.trim().to_ascii_lowercase() {
                let _ = fs::remove_file(&part_path);
                anyhow::bail!("Verifikasi hash BLAKE3 entri gagal");
            }
            Ok(())
        })();

        match attempt_res {
            Ok(()) => {
                last_err = None;
                break;
            }
            Err(e) => {
                last_err = Some(e);
                if attempt < MAX_TRANSFER_RETRIES {
                    let secs = (1u64 << attempt.min(3)).min(8);
                    thread::sleep(Duration::from_secs(secs));
                }
            }
        }
    }

    if let Some(e) = last_err {
        return Err(e);
    }

    let final_path = unique_dest_path(dest_root, &final_file_name);
    if final_path.exists() {
        let _ = fs::remove_file(&final_path);
    }
    fs::rename(&part_path, &final_path)?;

    Ok(strip_windows_verbatim(&final_path))
}

pub fn list_remote_drives(addr: &str, secret_hex: &str) -> Result<Vec<RemoteDriveItem>> {
    let secret_bytes = decode_hex(secret_hex)?;
    let mut channel = EncryptedChannel::connect(addr, &secret_bytes)?;
    channel.write_json(&RpcRequest::ListRemoteDrives)?;

    match channel.read_json::<RpcResponse>()? {
        Some(RpcResponse::RemoteDrives { drives }) => Ok(drives),
        Some(RpcResponse::Error { message }) => Err(anyhow!("{}", message)),
        Some(_) => Err(anyhow!("Respon server tidak terduga saat membaca drive remote")),
        None => Err(anyhow!("Server menutup koneksi saat membaca drive remote")),
    }
}

pub fn list_remote_dir(addr: &str, secret_hex: &str, path: &str) -> Result<Vec<RemoteFsEntry>> {
    let secret_bytes = decode_hex(secret_hex)?;
    let mut channel = EncryptedChannel::connect(addr, &secret_bytes)?;
    channel.write_json(&RpcRequest::ListRemoteDir {
        path: path.to_string(),
    })?;

    match channel.read_json::<RpcResponse>()? {
        Some(RpcResponse::RemoteDirEntries { entries }) => Ok(entries),
        Some(RpcResponse::Error { message }) => Err(anyhow!("{}", message)),
        Some(_) => Err(anyhow!("Respon server tidak terduga saat membaca folder remote")),
        None => Err(anyhow!("Server menutup koneksi saat membaca folder remote")),
    }
}

pub fn download_remote_file(
    addr: &str,
    secret_hex: &str,
    remote_path: &str,
    dest_dir: &str,
    progress: Option<&ProgressCallback<'_>>,
    cancel: Option<&AtomicBool>,
) -> Result<String> {
    let dest_root = Path::new(dest_dir.trim());
    if dest_dir.trim().is_empty() {
        anyhow::bail!("Folder tujuan (destDir) kosong");
    }
    if remote_path.trim().is_empty() {
        anyhow::bail!("Path file remote kosong");
    }
    check_cancelled(cancel)?;
    fs::create_dir_all(dest_root)?;

    let secret_bytes = decode_hex(secret_hex)?;
    let mut key_h = blake3::Hasher::new();
    key_h.update(b"remote_file::");
    key_h.update(remote_path.as_bytes());
    let file_key = key_h.finalize().to_hex().to_string();
    let fallback_name = remote_path
        .rsplit(['/', '\\'])
        .next()
        .map(sanitize_received_filename)
        .unwrap_or_else(|| "remote_file".to_string());
    let part_path = resume_part_path(dest_root, &fallback_name, &file_key);

    let mut final_file_name = fallback_name;
    let mut last_err: Option<anyhow::Error> = None;

    for attempt in 0..=MAX_TRANSFER_RETRIES {
        check_cancelled(cancel)?;
        let existing_len = part_path.metadata().map(|m| m.len()).unwrap_or(0);
        let mut server_rejected = false;
        let attempt_res: Result<()> = (|| {
            let mut channel = EncryptedChannel::connect(addr, &secret_bytes)?;
            channel.write_json(&RpcRequest::DownloadRemoteFile {
                path: remote_path.to_string(),
                offset: existing_len,
            })?;

            let (file_name, total_bytes, blake3_hex) = match channel.read_json::<RpcResponse>()? {
                Some(RpcResponse::FileHeader {
                    file_name,
                    total_bytes,
                    blake3_hex,
                }) => (file_name, total_bytes, blake3_hex),
                Some(RpcResponse::Error { message }) => {
                    server_rejected = true;
                    anyhow::bail!("{}", message);
                }
                Some(_) => anyhow::bail!("Respon server tidak terduga saat mengunduh file remote"),
                None => anyhow::bail!("Server menutup koneksi saat mengunduh file remote"),
            };
            final_file_name = file_name;

            let resume_from = if existing_len > 0 && existing_len <= total_bytes {
                existing_len
            } else {
                0u64
            };
            let mut f = if resume_from > 0 {
                let mut file = OpenOptions::new().read(true).write(true).open(&part_path)?;
                file.seek(SeekFrom::Start(resume_from))?;
                file
            } else {
                File::create(&part_path)?
            };
            advise_sequential(&f);
            let mut writer = BufWriter::with_capacity(STREAM_CHUNK_SIZE, &mut f);
            let mut received: u64 = resume_from;

            if let Some(cb) = progress {
                cb(received, total_bytes.max(1), &final_file_name);
                check_cancelled(cancel)?;
            }

            loop {
                check_cancelled(cancel)?;
                match channel.read_frame()? {
                    FrameRead::Eof => {
                        anyhow::bail!("Koneksi terputus sebelum file selesai diunduh");
                    }
                    FrameRead::Data(chunk) => {
                        if chunk.is_empty() {
                            break;
                        }
                        let next = received
                            .checked_add(chunk.len() as u64)
                            .ok_or_else(|| anyhow!("Ukuran file overflow"))?;
                        if next > total_bytes {
                            anyhow::bail!("Data file melebihi ukuran yang dijanjikan");
                        }
                        writer.write_all(&chunk)?;
                        received = next;
                        if let Some(cb) = progress {
                            cb(received, total_bytes.max(1), &final_file_name);
                            check_cancelled(cancel)?;
                        }
                    }
                }
            }

            writer.flush()?;
            drop(writer);
            f.sync_all()?;
            drop(f);

            if received != total_bytes {
                anyhow::bail!(
                    "Ukuran file tidak lengkap: diterima {} dari {} byte",
                    received,
                    total_bytes
                );
            }

            let (actual_hex, _) = archive::hash_file_fast(&part_path)?;
            if actual_hex != blake3_hex.trim().to_ascii_lowercase() {
                let _ = fs::remove_file(&part_path);
                anyhow::bail!("Verifikasi hash BLAKE3 file gagal");
            }
            if let Some(cb) = progress {
                cb(total_bytes.max(1), total_bytes.max(1), &final_file_name);
            }
            Ok(())
        })();

        match attempt_res {
            Ok(()) => {
                last_err = None;
                break;
            }
            Err(e) => {
                if server_rejected || e.to_string().contains(CANCELLED_ERR_MARKER) {
                    return Err(e);
                }
                last_err = Some(e);
                if attempt < MAX_TRANSFER_RETRIES {
                    let secs = (1u64 << attempt.min(3)).min(8);
                    thread::sleep(Duration::from_secs(secs));
                }
            }
        }
    }

    if let Some(e) = last_err {
        return Err(e);
    }

    let final_path = unique_dest_path(dest_root, &final_file_name);
    if final_path.exists() {
        let _ = fs::remove_file(&final_path);
    }
    fs::rename(&part_path, &final_path)?;

    Ok(strip_windows_verbatim(&final_path))
}

fn send_remote_fs_request(
    addr: &str,
    secret_hex: &str,
    req: &RpcRequest,
    context_label: &str,
) -> Result<(String, Option<String>)> {
    let secret_bytes = decode_hex(secret_hex)?;
    let mut channel = EncryptedChannel::connect(addr, &secret_bytes)?;
    channel.write_json(req)?;

    match channel.read_json::<RpcResponse>()? {
        Some(RpcResponse::RemoteFsOk {
            result_path,
            message,
            ..
        }) => Ok((result_path, message)),
        Some(RpcResponse::Error { message }) => Err(anyhow!("{}", message)),
        Some(_) => Err(anyhow!("Respon server tidak terduga saat {}", context_label)),
        None => Err(anyhow!("Server menutup koneksi saat {}", context_label)),
    }
}

pub(crate) fn remote_mkdir_detailed(
    addr: &str,
    secret_hex: &str,
    parent_dir: &str,
    name: &str,
) -> Result<(String, Option<String>)> {
    send_remote_fs_request(
        addr,
        secret_hex,
        &RpcRequest::RemoteMkdir {
            parent_dir: parent_dir.to_string(),
            name: name.to_string(),
        },
        "membuat folder remote",
    )
}

pub(crate) fn remote_rename_detailed(
    addr: &str,
    secret_hex: &str,
    path: &str,
    new_name: &str,
) -> Result<(String, Option<String>)> {
    send_remote_fs_request(
        addr,
        secret_hex,
        &RpcRequest::RemoteRename {
            path: path.to_string(),
            new_name: new_name.to_string(),
        },
        "mengganti nama item remote",
    )
}

pub(crate) fn remote_delete_detailed(
    addr: &str,
    secret_hex: &str,
    path: &str,
) -> Result<(String, Option<String>)> {
    send_remote_fs_request(
        addr,
        secret_hex,
        &RpcRequest::RemoteDelete {
            path: path.to_string(),
        },
        "menghapus item remote",
    )
}

pub(crate) fn remote_compress_detailed(
    addr: &str,
    secret_hex: &str,
    paths: &[String],
    output_path: &str,
    format: &str,
    mode: u8,
) -> Result<(String, Option<String>)> {
    send_remote_fs_request(
        addr,
        secret_hex,
        &RpcRequest::RemoteCompress {
            paths: paths.to_vec(),
            output_path: output_path.to_string(),
            format: format.to_string(),
            mode,
        },
        "mengompres file remote",
    )
}

/// Asks the PC to publish files it can read, and returns the public link.
pub fn remote_create_share_link(
    addr: &str,
    secret_hex: &str,
    paths: &[String],
    expires_in_secs: u64,
    password: Option<&str>,
) -> Result<String> {
    send_remote_fs_request(
        addr,
        secret_hex,
        &RpcRequest::CreateShareLink {
            paths: paths.to_vec(),
            expires_in_secs,
            password: password.map(str::to_string),
        },
        "membuat link share",
    )
    .map(|(url, _)| url)
    .map_err(|e| {
        // A PC that predates this request cannot parse it.
        if e.to_string().contains("unknown variant") {
            anyhow!("Update RustyZip di PC dulu, versinya belum bisa membuat link dari HP.")
        } else {
            e
        }
    })
}

pub fn remote_mkdir(addr: &str, secret_hex: &str, parent_dir: &str, name: &str) -> Result<String> {
    remote_mkdir_detailed(addr, secret_hex, parent_dir, name).map(|(p, _)| p)
}

pub fn remote_rename(addr: &str, secret_hex: &str, path: &str, new_name: &str) -> Result<String> {
    remote_rename_detailed(addr, secret_hex, path, new_name).map(|(p, _)| p)
}

pub fn remote_delete(addr: &str, secret_hex: &str, path: &str) -> Result<String> {
    remote_delete_detailed(addr, secret_hex, path).map(|(p, _)| p)
}

pub fn remote_compress(
    addr: &str,
    secret_hex: &str,
    paths: &[String],
    output_path: &str,
    format: &str,
    mode: u8,
) -> Result<String> {
    remote_compress_detailed(addr, secret_hex, paths, output_path, format, mode).map(|(p, _)| p)
}

fn global_server_slot() -> &'static Mutex<Option<LinkServer>> {
    GLOBAL_SERVER.get_or_init(|| Mutex::new(None))
}

pub fn start_global_server(config: LinkConfig, bind_port: u16) -> Result<LinkStatusSnapshot> {
    let mut guard = global_server_slot().lock().unwrap();
    if let Some(old) = guard.take() {
        old.stop();
    }
    let server = LinkServer::start(config, bind_port, None)?;
    let status = server.status();
    *guard = Some(server);
    Ok(status)
}

pub fn stop_global_server() {
    let mut guard = global_server_slot().lock().unwrap();
    if let Some(server) = guard.take() {
        server.stop();
    }
}

pub fn global_server_status() -> LinkStatusSnapshot {
    let guard = global_server_slot().lock().unwrap();
    if let Some(server) = guard.as_ref() {
        server.status()
    } else {
        LinkStatusSnapshot {
            running: false,
            port: 0,
            pairing_info: PairingInfo {
                version: LINK_PROTOCOL_VERSION,
                device_id: String::new(),
                device_name: String::new(),
                lan_addrs: Vec::new(),
                usb_addr: String::new(),
                tailscale_ip: None,
                port: 0,
                pin: String::new(),
                secret_hex: String::new(),
                p2p_enabled: false,
                p2p_node_id: String::new(),
                p2p_relay_url: String::new(),
            },
            trusted_peers: Vec::new(),
            transfers: Vec::new(),
        }
    }
}

#[cfg(windows)]
fn inject_remote_input(
    kind: &str,
    dx: i32,
    dy: i32,
    button: Option<&str>,
    text: Option<&str>,
    key: Option<&str>,
) -> Result<()> {
    #[repr(C)]
    #[derive(Clone, Copy)]
    struct MouseInput {
        dx: i32,
        dy: i32,
        mouse_data: u32,
        dw_flags: u32,
        time: u32,
        dw_extra_info: usize,
    }

    #[repr(C)]
    #[derive(Clone, Copy)]
    struct KeybdInput {
        w_vk: u16,
        w_scan: u16,
        dw_flags: u32,
        time: u32,
        dw_extra_info: usize,
    }

    #[repr(C)]
    #[derive(Clone, Copy)]
    struct HardwareInput {
        u_msg: u32,
        w_param_l: u16,
        w_param_h: u16,
    }

    #[repr(C)]
    #[derive(Clone, Copy)]
    union InputUnion {
        mi: MouseInput,
        ki: KeybdInput,
        hi: HardwareInput,
    }

    #[repr(C)]
    #[derive(Clone, Copy)]
    struct Input {
        r#type: u32,
        u: InputUnion,
    }

    #[link(name = "user32")]
    extern "system" {
        fn SendInput(c_inputs: u32, p_inputs: *const Input, cb_size: i32) -> u32;
    }

    const INPUT_MOUSE: u32 = 0;
    const INPUT_KEYBOARD: u32 = 1;
    const MOUSEEVENTF_MOVE: u32 = 0x0001;
    const MOUSEEVENTF_LEFTDOWN: u32 = 0x0002;
    const MOUSEEVENTF_LEFTUP: u32 = 0x0004;
    const MOUSEEVENTF_RIGHTDOWN: u32 = 0x0008;
    const MOUSEEVENTF_RIGHTUP: u32 = 0x0010;
    const MOUSEEVENTF_MIDDLEDOWN: u32 = 0x0020;
    const MOUSEEVENTF_MIDDLEUP: u32 = 0x0040;
    const MOUSEEVENTF_WHEEL: u32 = 0x0800;
    const MOUSEEVENTF_HWHEEL: u32 = 0x1000;
    const KEYEVENTF_KEYUP: u32 = 0x0002;
    const KEYEVENTF_UNICODE: u32 = 0x0004;

    let send = |inputs: &[Input]| {
        if inputs.is_empty() {
            return;
        }
        unsafe {
            SendInput(
                inputs.len() as u32,
                inputs.as_ptr(),
                std::mem::size_of::<Input>() as i32,
            );
        }
    };

    let mk_mouse = |flags: u32, mx: i32, my: i32, data: u32| Input {
        r#type: INPUT_MOUSE,
        u: InputUnion {
            mi: MouseInput {
                dx: mx,
                dy: my,
                mouse_data: data,
                dw_flags: flags,
                time: 0,
                dw_extra_info: 0,
            },
        },
    };

    let mk_vk = |vk: u16, up: bool| Input {
        r#type: INPUT_KEYBOARD,
        u: InputUnion {
            ki: KeybdInput {
                w_vk: vk,
                w_scan: 0,
                dw_flags: if up { KEYEVENTF_KEYUP } else { 0 },
                time: 0,
                dw_extra_info: 0,
            },
        },
    };

    match kind {
        "move" => {
            if dx != 0 || dy != 0 {
                send(&[mk_mouse(MOUSEEVENTF_MOVE, dx, dy, 0)]);
            }
        }
        "click" => {
            let (down, up) = match button.unwrap_or("left") {
                "right" => (MOUSEEVENTF_RIGHTDOWN, MOUSEEVENTF_RIGHTUP),
                "middle" => (MOUSEEVENTF_MIDDLEDOWN, MOUSEEVENTF_MIDDLEUP),
                _ => (MOUSEEVENTF_LEFTDOWN, MOUSEEVENTF_LEFTUP),
            };
            send(&[mk_mouse(down, 0, 0, 0), mk_mouse(up, 0, 0, 0)]);
        }
        "down" => {
            let flag = match button.unwrap_or("left") {
                "right" => MOUSEEVENTF_RIGHTDOWN,
                "middle" => MOUSEEVENTF_MIDDLEDOWN,
                _ => MOUSEEVENTF_LEFTDOWN,
            };
            send(&[mk_mouse(flag, 0, 0, 0)]);
        }
        "up" => {
            let flag = match button.unwrap_or("left") {
                "right" => MOUSEEVENTF_RIGHTUP,
                "middle" => MOUSEEVENTF_MIDDLEUP,
                _ => MOUSEEVENTF_LEFTUP,
            };
            send(&[mk_mouse(flag, 0, 0, 0)]);
        }
        "scroll" => {
            let mut list = Vec::with_capacity(2);
            if dy != 0 {
                list.push(mk_mouse(MOUSEEVENTF_WHEEL, 0, 0, dy as u32));
            }
            if dx != 0 {
                list.push(mk_mouse(MOUSEEVENTF_HWHEEL, 0, 0, dx as u32));
            }
            send(&list);
        }
        "text" => {
            if let Some(s) = text {
                let mut list = Vec::with_capacity(s.len() * 2);
                for code_unit in s.encode_utf16() {
                    if code_unit == '\n' as u16 {
                        list.push(mk_vk(0x0D, false));
                        list.push(mk_vk(0x0D, true));
                    } else if code_unit != '\r' as u16 {
                        list.push(Input {
                            r#type: INPUT_KEYBOARD,
                            u: InputUnion {
                                ki: KeybdInput {
                                    w_vk: 0,
                                    w_scan: code_unit,
                                    dw_flags: KEYEVENTF_UNICODE,
                                    time: 0,
                                    dw_extra_info: 0,
                                },
                            },
                        });
                        list.push(Input {
                            r#type: INPUT_KEYBOARD,
                            u: InputUnion {
                                ki: KeybdInput {
                                    w_vk: 0,
                                    w_scan: code_unit,
                                    dw_flags: KEYEVENTF_UNICODE | KEYEVENTF_KEYUP,
                                    time: 0,
                                    dw_extra_info: 0,
                                },
                            },
                        });
                    }
                }
                send(&list);
            }
        }
        "key" => {
            let k = key.unwrap_or("").to_ascii_lowercase();
            let tap = |vk: u16| send(&[mk_vk(vk, false), mk_vk(vk, true)]);
            let chord = |m: u16, vk: u16| {
                send(&[mk_vk(m, false), mk_vk(vk, false), mk_vk(vk, true), mk_vk(m, true)])
            };
            match k.as_str() {
                "enter" => tap(0x0D),
                "backspace" => tap(0x08),
                "tab" => tap(0x09),
                "escape" | "esc" => tap(0x1B),
                "space" => tap(0x20),
                "win" => tap(0x5B),
                "left" => tap(0x25),
                "up" => tap(0x26),
                "right" => tap(0x27),
                "down" => tap(0x28),
                "delete" => tap(0x2E),
                "play_pause" => tap(0xB3),
                "next" => tap(0xB0),
                "prev" => tap(0xB1),
                "vol_mute" => tap(0xAD),
                "vol_down" => tap(0xAE),
                "vol_up" => tap(0xAF),
                "alt_tab" => chord(0x12, 0x09),
                "copy" => chord(0x11, 0x43),
                "paste" => chord(0x11, 0x56),
                "select_all" => chord(0x11, 0x41),
                "undo" => chord(0x11, 0x5A),
                "close_tab" => chord(0x11, 0x57),
                _ => {}
            }
        }
        _ => {}
    }
    Ok(())
}

#[cfg(not(windows))]
fn inject_remote_input(
    _kind: &str,
    _dx: i32,
    _dy: i32,
    _button: Option<&str>,
    _text: Option<&str>,
    _key: Option<&str>,
) -> Result<()> {
    Ok(())
}

static REMOTE_INPUT_SESSION: OnceLock<Mutex<Option<(String, EncryptedChannel)>>> = OnceLock::new();

/// Sends a low-latency encrypted `RemoteInput` event over a cached TCP session (no round-trip wait).
pub fn send_remote_input(
    addr: &str,
    secret_hex: &str,
    kind: &str,
    dx: i32,
    dy: i32,
    button: Option<&str>,
    text: Option<&str>,
    key: Option<&str>,
) -> Result<()> {
    let secret_bytes = decode_hex(secret_hex)?;
    let slot = REMOTE_INPUT_SESSION.get_or_init(|| Mutex::new(None));
    let mut guard = slot.lock().unwrap();

    let needs_connect = match guard.as_ref() {
        Some((saved_addr, _)) => saved_addr != addr,
        None => true,
    };
    if needs_connect {
        let ch = EncryptedChannel::connect(addr, &secret_bytes)?;
        *guard = Some((addr.to_string(), ch));
    }

    let req = RpcRequest::RemoteInput {
        kind: kind.to_string(),
        dx,
        dy,
        button: button.filter(|s| !s.is_empty()).map(|s| s.to_string()),
        text: text.filter(|s| !s.is_empty()).map(|s| s.to_string()),
        key: key.filter(|s| !s.is_empty()).map(|s| s.to_string()),
    };

    if let Some((_, ref mut ch)) = *guard {
        if ch.write_json(&req).is_ok() && ch.flush().is_ok() {
            return Ok(());
        }
    }

    // Reconnect once if the cached TCP channel was closed
    *guard = None;
    let mut ch = EncryptedChannel::connect(addr, &secret_bytes)?;
    ch.write_json(&req)?;
    ch.flush()?;
    *guard = Some((addr.to_string(), ch));
    Ok(())
}

/// Closes the cached remote input session (called when leaving the Android Control PC screen).
pub fn close_remote_input_session() {
    if let Some(slot) = REMOTE_INPUT_SESSION.get() {
        if let Ok(mut guard) = slot.lock() {
            *guard = None;
        }
    }
}

pub fn get_remote_display_mode(
    addr: &str,
    secret_hex: &str,
) -> Result<crate::display::DisplayModeStatus> {
    let secret_bytes = decode_hex(secret_hex)?;
    let mut channel = EncryptedChannel::connect(addr, &secret_bytes)?;
    channel.write_json(&RpcRequest::GetDisplayMode)?;

    match channel.read_json::<RpcResponse>()? {
        Some(RpcResponse::DisplayModeOk { status }) => Ok(status),
        Some(RpcResponse::Error { message }) => Err(anyhow!("{}", message)),
        Some(_) => Err(anyhow!("Respon server tidak terduga saat membaca mode layar PC")),
        None => Err(anyhow!("Server menutup koneksi saat membaca mode layar PC")),
    }
}

pub fn set_remote_phone_display_mode(
    addr: &str,
    secret_hex: &str,
    enabled: bool,
    width: u32,
    height: u32,
    device: Option<crate::touch_profile::TouchDevice>,
) -> Result<crate::display::DisplayModeStatus> {
    let secret_bytes = decode_hex(secret_hex)?;
    let mut channel = EncryptedChannel::connect(addr, &secret_bytes)?;
    channel.write_json(&RpcRequest::SetPhoneDisplayMode {
        enabled,
        width,
        height,
        device,
    })?;

    match channel.read_json::<RpcResponse>()? {
        Some(RpcResponse::DisplayModeOk { status }) => Ok(status),
        Some(RpcResponse::Error { message }) => Err(anyhow!("{}", message)),
        Some(_) => Err(anyhow!("Respon server tidak terduga saat mengubah mode layar PC")),
        None => Err(anyhow!("Server menutup koneksi saat mengubah mode layar PC")),
    }
}

pub(crate) fn open_remote_file_on_pc_detailed(
    addr: &str,
    secret_hex: &str,
    path: &str,
) -> Result<(String, String)> {
    let secret_bytes = decode_hex(secret_hex)?;
    let mut channel = EncryptedChannel::connect(addr, &secret_bytes)?;
    channel.write_json(&RpcRequest::OpenRemoteFileOnPc {
        path: path.to_string(),
    })?;

    match channel.read_json::<RpcResponse>()? {
        Some(RpcResponse::OpenFileOk { path, message }) => Ok((path, message)),
        Some(RpcResponse::Error { message }) => Err(anyhow!("{}", message)),
        Some(_) => Err(anyhow!("Respon server tidak terduga saat membuka file di PC")),
        None => Err(anyhow!("Server menutup koneksi saat membuka file di PC")),
    }
}

pub fn open_remote_file_on_pc(addr: &str, secret_hex: &str, path: &str) -> Result<String> {
    open_remote_file_on_pc_detailed(addr, secret_hex, path).map(|(p, _)| p)
}

pub fn trigger_remote_power_action(addr: &str, secret_hex: &str, action: &str) -> Result<String> {
    let secret_bytes = decode_hex(secret_hex)?;
    let mut channel = EncryptedChannel::connect(addr, &secret_bytes)?;
    channel.write_json(&RpcRequest::PowerAction {
        action: action.trim().to_ascii_lowercase(),
    })?;

    match channel.read_json::<RpcResponse>()? {
        Some(RpcResponse::PowerActionOk { message, .. }) => Ok(message),
        Some(RpcResponse::Error { message }) => Err(anyhow!("{}", message)),
        Some(_) => Err(anyhow!("Respon server tidak terduga saat aksi power PC")),
        None => Err(anyhow!("Server menutup koneksi saat aksi power PC")),
    }
}
