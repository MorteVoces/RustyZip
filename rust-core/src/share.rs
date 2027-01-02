//! "Share via Link": lets someone without RustyZip download chosen files from this PC in a
//! browser. A loopback-only HTTP server serves the files and `tailscale funnel` publishes it.

use std::collections::HashMap;
use std::io::{self, BufRead, BufReader, Read, SeekFrom};
use std::path::PathBuf;
use std::process::{Child, Command, Stdio};
use std::sync::atomic::{AtomicBool, AtomicU32, AtomicU64, Ordering};
use std::sync::{Arc, Mutex, OnceLock, Weak};
use std::time::{Duration, Instant, SystemTime, UNIX_EPOCH};

use axum::body::{Body, Bytes};
use axum::extract::{DefaultBodyLimit, Form, Path as UrlPath, State};
use axum::http::{header, HeaderMap, HeaderValue, Method, StatusCode};
use axum::response::Response;
use axum::routing::{get, post};
use axum::Router;
use serde::{Deserialize, Serialize};
use tokio::io::{AsyncReadExt, AsyncSeekExt};

const READ_CHUNK: usize = 256 * 1024;
const MIN_LIFETIME_SECS: u64 = 60;
const MAX_LIFETIME_SECS: u64 = 7 * 24 * 3600;
const MIN_PASSWORD_CHARS: usize = 4;
const MAX_PASSWORD_FAILURES: u32 = 5;
const PASSWORD_LOCKOUT: Duration = Duration::from_secs(30);
const MONITOR_INTERVAL: Duration = Duration::from_secs(1);
const TUNNEL_RETRY_DELAY: Duration = Duration::from_secs(15);
/// Must stay below the 90 s the phone waits for an answer.
const PHONE_LINK_WAIT: Duration = Duration::from_secs(45);
const STDERR_TAIL_BYTES: usize = 2048;
/// The only ports Tailscale Funnel accepts, in order of preference.
const FUNNEL_PORTS: [u16; 3] = [443, 8443, 10000];

#[derive(Debug, Clone, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct CreateShareRequest {
    pub paths: Vec<String>,
    pub expires_in_secs: u64,
    #[serde(default)]
    pub password: Option<String>,
}

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct SharedFileInfo {
    pub name: String,
    pub size: u64,
}

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct ShareInfo {
    pub id: String,
    /// `None` until the tunnel is online.
    pub url: Option<String>,
    pub files: Vec<SharedFileInfo>,
    pub expires_at_ms: u64,
    pub has_password: bool,
    pub active_downloads: u32,
    pub completed_downloads: u32,
    pub bytes_sent: u64,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
#[serde(rename_all = "camelCase", tag = "status")]
pub enum TunnelState {
    Off,
    Starting,
    /// Tailscale wants the user to approve Funnel for their account at `url`.
    NeedsSetup { url: String },
    Online { url: String },
    Error { message: String },
}

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct ShareStatus {
    pub tunnel: TunnelState,
    pub shares: Vec<ShareInfo>,
}

// ---------------------------------------------------------------------------
// Links
// ---------------------------------------------------------------------------

struct SharedFile {
    path: PathBuf,
    name: String,
    size: u64,
}

#[derive(Default)]
struct PasswordGate {
    failures: u32,
    locked_until: Option<Instant>,
}

struct SharePassword {
    salt: [u8; 32],
    hash: blake3::Hash,
    /// Cookie value handed out after a correct password.
    session: String,
    gate: Mutex<PasswordGate>,
}

enum Unlock {
    Ok(String),
    Wrong,
    Locked,
}

impl SharePassword {
    fn new(password: &str) -> Result<Self, String> {
        let mut salt = [0u8; 32];
        fill_random(&mut salt)?;
        Ok(Self {
            salt,
            hash: blake3::keyed_hash(&salt, password.as_bytes()),
            session: random_token()?,
            gate: Mutex::new(PasswordGate::default()),
        })
    }

    fn try_unlock(&self, attempt: &str) -> Unlock {
        let mut gate = self.gate.lock().unwrap();
        if let Some(until) = gate.locked_until {
            if Instant::now() < until {
                return Unlock::Locked;
            }
            *gate = PasswordGate::default();
        }
        // blake3::Hash compares in constant time.
        if blake3::keyed_hash(&self.salt, attempt.as_bytes()) == self.hash {
            gate.failures = 0;
            return Unlock::Ok(self.session.clone());
        }
        gate.failures += 1;
        if gate.failures >= MAX_PASSWORD_FAILURES {
            gate.locked_until = Some(Instant::now() + PASSWORD_LOCKOUT);
            return Unlock::Locked;
        }
        Unlock::Wrong
    }

    fn is_unlocked(&self, token: &str, headers: &HeaderMap) -> bool {
        let wanted = cookie_name(token);
        headers
            .get_all(header::COOKIE)
            .iter()
            .filter_map(|v| v.to_str().ok())
            .flat_map(|v| v.split(';'))
            .filter_map(|pair| pair.trim().split_once('='))
            .any(|(name, value)| {
                name == wanted
                    && blake3::hash(value.as_bytes()) == blake3::hash(self.session.as_bytes())
            })
    }
}

struct Share {
    token: String,
    files: Vec<SharedFile>,
    expires_at_ms: u64,
    password: Option<SharePassword>,
    stopped: AtomicBool,
    active: AtomicU32,
    completed: AtomicU32,
    bytes_sent: AtomicU64,
}

impl Share {
    fn is_open(&self) -> bool {
        !self.stopped.load(Ordering::SeqCst) && now_ms() < self.expires_at_ms
    }

    /// An expired link stays around until downloads that already started have finished.
    fn is_finished(&self) -> bool {
        !self.is_open()
            && (self.stopped.load(Ordering::SeqCst) || self.active.load(Ordering::SeqCst) == 0)
    }

    fn info(&self, base_url: Option<&str>) -> ShareInfo {
        ShareInfo {
            id: self.token.clone(),
            url: base_url.map(|base| format!("{base}/s/{}", self.token)),
            files: self
                .files
                .iter()
                .map(|f| SharedFileInfo {
                    name: f.name.clone(),
                    size: f.size,
                })
                .collect(),
            expires_at_ms: self.expires_at_ms,
            has_password: self.password.is_some(),
            active_downloads: self.active.load(Ordering::SeqCst),
            completed_downloads: self.completed.load(Ordering::SeqCst),
            bytes_sent: self.bytes_sent.load(Ordering::SeqCst),
        }
    }
}

struct ActiveDownload(Arc<Share>);

impl ActiveDownload {
    fn begin(share: Arc<Share>) -> Self {
        share.active.fetch_add(1, Ordering::SeqCst);
        Self(share)
    }
}

impl Drop for ActiveDownload {
    fn drop(&mut self) {
        self.0.active.fetch_sub(1, Ordering::SeqCst);
    }
}

type ShareMap = Arc<Mutex<HashMap<String, Arc<Share>>>>;

fn resolve_files(paths: &[String]) -> Result<Vec<SharedFile>, String> {
    if paths.is_empty() {
        return Err("Pick at least one file to share.".to_string());
    }
    let mut files: Vec<SharedFile> = Vec::new();
    for raw in paths {
        let path = std::fs::canonicalize(raw).map_err(|e| format!("Cannot open {raw}: {e}"))?;
        let meta = std::fs::metadata(&path).map_err(|e| format!("Cannot open {raw}: {e}"))?;
        let name = path
            .file_name()
            .map(|n| n.to_string_lossy().into_owned())
            .unwrap_or_else(|| "file".to_string());
        if meta.is_dir() {
            return Err(format!(
                "\"{name}\" is a folder. Compress it first, then share the archive."
            ));
        }
        if !meta.is_file() {
            return Err(format!("\"{name}\" is not a regular file."));
        }
        if !files.iter().any(|f| f.path == path) {
            files.push(SharedFile {
                path,
                name,
                size: meta.len(),
            });
        }
    }
    Ok(files)
}

// ---------------------------------------------------------------------------
// Manager
// ---------------------------------------------------------------------------

/// Builds a fresh command for the Tailscale CLI, or explains why it is unavailable.
pub type TunnelCommandFactory = Arc<dyn Fn() -> Result<Command, String> + Send + Sync>;

struct Inner {
    shares: ShareMap,
    server_port: Mutex<Option<u16>>,
    tunnel: Tunnel,
    monitor_running: Mutex<bool>,
}

pub struct ShareManager {
    inner: Arc<Inner>,
}

impl ShareManager {
    pub fn new(command: TunnelCommandFactory) -> Self {
        Self {
            inner: Arc::new(Inner {
                shares: ShareMap::default(),
                server_port: Mutex::new(None),
                tunnel: Tunnel::new(command),
                monitor_running: Mutex::new(false),
            }),
        }
    }

    /// Creates a link and brings the tunnel up if needed. Blocking: call off the UI thread.
    pub fn create(&self, req: CreateShareRequest) -> Result<ShareInfo, String> {
        let files = resolve_files(&req.paths)?;
        let password = match req.password.as_deref().map(str::trim) {
            None | Some("") => None,
            Some(p) if p.chars().count() < MIN_PASSWORD_CHARS => {
                return Err(format!(
                    "Use a password of at least {MIN_PASSWORD_CHARS} characters."
                ))
            }
            Some(p) => Some(SharePassword::new(p)?),
        };
        // Fail before creating anything if Tailscale is missing.
        (self.inner.tunnel.command)()?;
        let port = self.inner.ensure_server()?;

        let lifetime = req
            .expires_in_secs
            .clamp(MIN_LIFETIME_SECS, MAX_LIFETIME_SECS);
        let share = Arc::new(Share {
            token: random_token()?,
            files,
            expires_at_ms: now_ms() + lifetime * 1000,
            password,
            stopped: AtomicBool::new(false),
            active: AtomicU32::new(0),
            completed: AtomicU32::new(0),
            bytes_sent: AtomicU64::new(0),
        });
        self.inner
            .shares
            .lock()
            .unwrap()
            .insert(share.token.clone(), share.clone());
        self.inner.tunnel.ensure_started(port);
        Inner::ensure_monitor(&self.inner);
        Ok(share.info(self.inner.tunnel.base_url().as_deref()))
    }

    pub fn status(&self) -> ShareStatus {
        let tunnel = self.inner.tunnel.state();
        let base = self.inner.tunnel.base_url();
        let mut shares: Vec<ShareInfo> = self
            .inner
            .shares
            .lock()
            .unwrap()
            .values()
            .filter(|s| !s.is_finished())
            .map(|s| s.info(base.as_deref()))
            .collect();
        shares.sort_by(|a, b| {
            b.expires_at_ms
                .cmp(&a.expires_at_ms)
                .then_with(|| a.id.cmp(&b.id))
        });
        ShareStatus { tunnel, shares }
    }

    /// Ends a link immediately, cutting downloads in progress.
    pub fn stop(&self, id: &str) {
        if let Some(share) = self.inner.shares.lock().unwrap().remove(id) {
            share.stopped.store(true, Ordering::SeqCst);
        }
        self.inner.stop_tunnel_if_idle();
    }

    pub fn stop_all(&self) {
        for (_, share) in self.inner.shares.lock().unwrap().drain() {
            share.stopped.store(true, Ordering::SeqCst);
        }
        self.inner.stop_tunnel_if_idle();
    }
}

static PHONE_SHARES: OnceLock<Arc<ShareManager>> = OnceLock::new();

/// Lets paired phones create links through this manager. Only the first call counts.
pub fn allow_phone_links(manager: Arc<ShareManager>) {
    let _ = PHONE_SHARES.set(manager);
}

/// Creates a link for a paired phone and returns its URL. Blocks until the link is public; if
/// that fails the link is removed, because the phone could not stop it.
pub(crate) fn create_from_phone(req: CreateShareRequest) -> Result<String, String> {
    let manager = PHONE_SHARES
        .get()
        .ok_or("This device cannot create share links.")?;
    let id = manager.create(req)?.id;
    let deadline = Instant::now() + PHONE_LINK_WAIT;
    let error = loop {
        let status = manager.status();
        let Some(share) = status.shares.iter().find(|s| s.id == id) else {
            return Err("The link was stopped on the PC.".to_string());
        };
        if let Some(url) = &share.url {
            return Ok(url.clone());
        }
        match status.tunnel {
            TunnelState::NeedsSetup { url } => {
                break format!("Allow Tailscale Funnel once, then try again: {url}")
            }
            TunnelState::Error { message } => break message,
            _ if Instant::now() >= deadline => {
                break "Tailscale took too long to open the link. Try again.".to_string()
            }
            _ => std::thread::sleep(Duration::from_millis(100)),
        }
    };
    manager.stop(&id);
    Err(error)
}

impl Drop for ShareManager {
    fn drop(&mut self) {
        self.stop_all();
    }
}

impl Inner {
    fn ensure_server(&self) -> Result<u16, String> {
        let mut port = self.server_port.lock().unwrap();
        if let Some(p) = *port {
            return Ok(p);
        }
        let bound = start_server(self.shares.clone())
            .map_err(|e| format!("Could not start the share server: {e}"))?;
        *port = Some(bound);
        Ok(bound)
    }

    fn stop_tunnel_if_idle(&self) {
        // Holding the map lock keeps a concurrent `create` from losing its tunnel.
        let shares = self.shares.lock().unwrap();
        if shares.is_empty() {
            self.tunnel.stop();
        }
    }

    /// One background thread drops expired links and revives the tunnel; it ends with the last link.
    fn ensure_monitor(this: &Arc<Self>) {
        let mut running = this.monitor_running.lock().unwrap();
        if *running {
            return;
        }
        let weak: Weak<Self> = Arc::downgrade(this);
        *running = std::thread::Builder::new()
            .name("rzy-share-monitor".to_string())
            .spawn(move || loop {
                std::thread::sleep(MONITOR_INTERVAL);
                let Some(inner) = weak.upgrade() else { return };
                inner
                    .shares
                    .lock()
                    .unwrap()
                    .retain(|_, s| !s.is_finished());
                inner.stop_tunnel_if_idle();

                let mut running = inner.monitor_running.lock().unwrap();
                if inner.shares.lock().unwrap().is_empty() {
                    *running = false;
                    return;
                }
                drop(running);
                let port = *inner.server_port.lock().unwrap();
                if let Some(port) = port {
                    inner.tunnel.check(port);
                }
            })
            .is_ok();
    }
}

// ---------------------------------------------------------------------------
// Tailscale Funnel
// ---------------------------------------------------------------------------

#[derive(Debug, PartialEq, Eq)]
enum FunnelEvent {
    Online(String),
    NeedsSetup(String),
    Starting,
    NotPublic,
}

/// Interprets the stdout of a foreground `tailscale funnel`.
#[derive(Default)]
struct FunnelOutput {
    public: bool,
}

impl FunnelOutput {
    fn feed(&mut self, line: &str) -> Option<FunnelEvent> {
        let line = line.trim();
        if line.starts_with("Available on the internet") {
            self.public = true;
            return None;
        }
        if line.starts_with("Available within your tailnet") {
            return Some(FunnelEvent::NotPublic);
        }
        if line == "Success." {
            return Some(FunnelEvent::Starting);
        }
        // The URL is handed to the browser through a shell, so accept plain characters only.
        let is_url = line.starts_with("https://")
            && line
                .bytes()
                .all(|b| b.is_ascii_alphanumeric() || b":/?=._~-".contains(&b));
        if !is_url {
            return None;
        }
        Some(if self.public {
            FunnelEvent::Online(line.trim_end_matches('/').to_string())
        } else {
            FunnelEvent::NeedsSetup(line.to_string())
        })
    }
}

/// Picks a Funnel port the user's own `tailscale serve` / `funnel` setup does not use.
fn pick_funnel_port(serve_status_json: &str) -> Option<u16> {
    fn collect(cfg: &serde_json::Value, used: &mut Vec<String>) {
        if let Some(tcp) = cfg.get("TCP").and_then(|v| v.as_object()) {
            used.extend(tcp.keys().cloned());
        }
        if let Some(fg) = cfg.get("Foreground").and_then(|v| v.as_object()) {
            fg.values().for_each(|nested| collect(nested, used));
        }
    }
    let mut used = Vec::new();
    if let Ok(cfg) = serde_json::from_str::<serde_json::Value>(serve_status_json) {
        collect(&cfg, &mut used);
    }
    FUNNEL_PORTS
        .into_iter()
        .find(|p| !used.contains(&p.to_string()))
}

struct TunnelInner {
    child: Option<Child>,
    state: TunnelState,
    stderr_tail: Arc<Mutex<Vec<u8>>>,
    retry_at: Option<Instant>,
    /// Lets output from a previous process be ignored.
    generation: u64,
}

struct Tunnel {
    command: TunnelCommandFactory,
    inner: Arc<Mutex<TunnelInner>>,
}

impl Tunnel {
    fn new(command: TunnelCommandFactory) -> Self {
        Self {
            command,
            inner: Arc::new(Mutex::new(TunnelInner {
                child: None,
                state: TunnelState::Off,
                stderr_tail: Arc::default(),
                retry_at: None,
                generation: 0,
            })),
        }
    }

    fn state(&self) -> TunnelState {
        self.inner.lock().unwrap().state.clone()
    }

    fn base_url(&self) -> Option<String> {
        match self.state() {
            TunnelState::Online { url } => Some(url),
            _ => None,
        }
    }

    fn ensure_started(&self, local_port: u16) {
        let mut inner = self.inner.lock().unwrap();
        if inner.child.is_some() {
            return;
        }
        inner.state = TunnelState::Starting;
        if let Err(message) = self.spawn(&mut inner, local_port) {
            inner.fail(message);
        }
    }

    fn spawn(&self, inner: &mut TunnelInner, local_port: u16) -> Result<(), String> {
        let status = (self.command)()?
            .args(["serve", "status", "--json"])
            .stdin(Stdio::null())
            .output()
            .map_err(|e| format!("Could not run Tailscale: {e}"))?;
        let port = pick_funnel_port(&String::from_utf8_lossy(&status.stdout))
            .ok_or("Tailscale is already using every port that Funnel allows.")?;

        let mut child = (self.command)()?
            .arg("funnel")
            .arg(format!("--https={port}"))
            .arg(format!("http://127.0.0.1:{local_port}"))
            .stdin(Stdio::null())
            .stdout(Stdio::piped())
            .stderr(Stdio::piped())
            .spawn()
            .map_err(|e| format!("Could not run Tailscale: {e}"))?;

        inner.generation += 1;
        let generation = inner.generation;
        let tail: Arc<Mutex<Vec<u8>>> = Arc::default();
        inner.stderr_tail = tail.clone();

        if let Some(mut stderr) = child.stderr.take() {
            std::thread::spawn(move || {
                let mut buf = [0u8; 512];
                while let Ok(n @ 1..) = stderr.read(&mut buf) {
                    let mut tail = tail.lock().unwrap();
                    tail.extend_from_slice(&buf[..n]);
                    let excess = tail.len().saturating_sub(STDERR_TAIL_BYTES);
                    tail.drain(..excess);
                }
            });
        }
        if let Some(stdout) = child.stdout.take() {
            let shared = self.inner.clone();
            std::thread::spawn(move || {
                let mut output = FunnelOutput::default();
                for line in BufReader::new(stdout).lines().map_while(Result::ok) {
                    let Some(event) = output.feed(&line) else {
                        continue;
                    };
                    let mut inner = shared.lock().unwrap();
                    if inner.generation != generation {
                        return;
                    }
                    match event {
                        FunnelEvent::Online(url) => inner.state = TunnelState::Online { url },
                        FunnelEvent::NeedsSetup(url) => {
                            inner.state = TunnelState::NeedsSetup { url }
                        }
                        FunnelEvent::Starting => inner.state = TunnelState::Starting,
                        FunnelEvent::NotPublic => {
                            inner.kill();
                            inner.fail("Tailscale did not make the link public.".to_string());
                            return;
                        }
                    }
                }
            });
        }
        inner.child = Some(child);
        Ok(())
    }

    /// Notices a dead process and restarts it after a pause.
    fn check(&self, local_port: u16) {
        let mut inner = self.inner.lock().unwrap();
        if let Some(child) = inner.child.as_mut() {
            if matches!(child.try_wait(), Ok(None)) {
                return;
            }
            inner.child = None;
            // `NeedsSetup` can exit on purpose: keep its URL on screen while retrying.
            if matches!(inner.state, TunnelState::NeedsSetup { .. }) {
                inner.retry_at = Some(Instant::now() + TUNNEL_RETRY_DELAY);
            } else {
                let text = String::from_utf8_lossy(&inner.stderr_tail.lock().unwrap())
                    .trim()
                    .to_string();
                inner.fail(if text.is_empty() {
                    "Tailscale Funnel stopped.".to_string()
                } else {
                    text
                });
            }
        } else if inner.retry_at.is_some_and(|at| Instant::now() >= at) {
            inner.retry_at = None;
            if let Err(message) = self.spawn(&mut inner, local_port) {
                inner.fail(message);
            }
        }
    }

    fn stop(&self) {
        let mut inner = self.inner.lock().unwrap();
        inner.kill();
        inner.retry_at = None;
        inner.state = TunnelState::Off;
    }
}

impl TunnelInner {
    fn fail(&mut self, message: String) {
        self.state = TunnelState::Error { message };
        self.retry_at = Some(Instant::now() + TUNNEL_RETRY_DELAY);
    }

    fn kill(&mut self) {
        self.generation += 1;
        if let Some(mut child) = self.child.take() {
            let _ = child.kill();
            let _ = child.wait();
        }
    }
}

// ---------------------------------------------------------------------------
// HTTP server
// ---------------------------------------------------------------------------

fn start_server(shares: ShareMap) -> io::Result<u16> {
    let listener = std::net::TcpListener::bind(("127.0.0.1", 0))?;
    listener.set_nonblocking(true)?;
    let port = listener.local_addr()?.port();
    let app = Router::new()
        .route("/s/{token}", get(share_page))
        .route("/s/{token}/unlock", post(unlock_share))
        .route("/s/{token}/f/{index}", get(download_file))
        .fallback(|headers: HeaderMap| async move { not_found(&headers) })
        .layer(DefaultBodyLimit::max(4096))
        .with_state(shares);

    let runtime = crate::p2p::shared_runtime();
    let listener = {
        let _guard = runtime.enter();
        tokio::net::TcpListener::from_std(listener)?
    };
    runtime.spawn(async move {
        let _ = axum::serve(listener, app).await;
    });
    Ok(port)
}

fn open_share(shares: &ShareMap, token: &str) -> Option<Arc<Share>> {
    shares
        .lock()
        .unwrap()
        .get(token)
        .filter(|s| s.is_open())
        .cloned()
}

async fn share_page(
    State(shares): State<ShareMap>,
    UrlPath(token): UrlPath<String>,
    headers: HeaderMap,
) -> Response {
    let Some(share) = open_share(&shares, &token) else {
        return not_found(&headers);
    };
    let lang = Lang::from_headers(&headers);
    match &share.password {
        Some(p) if !p.is_unlocked(&token, &headers) => {
            html(StatusCode::OK, password_page(lang, &token, None))
        }
        _ => html(StatusCode::OK, files_page(lang, &share)),
    }
}

#[derive(Deserialize)]
struct UnlockForm {
    password: String,
}

async fn unlock_share(
    State(shares): State<ShareMap>,
    UrlPath(token): UrlPath<String>,
    headers: HeaderMap,
    Form(form): Form<UnlockForm>,
) -> Response {
    let Some(share) = open_share(&shares, &token) else {
        return not_found(&headers);
    };
    let lang = Lang::from_headers(&headers);
    let session = match &share.password {
        None => None,
        Some(p) => match p.try_unlock(form.password.trim()) {
            Unlock::Ok(session) => Some(session),
            Unlock::Wrong => {
                let msg = lang.pick("Password salah. Coba lagi.", "Wrong password. Try again.");
                return html(
                    StatusCode::UNAUTHORIZED,
                    password_page(lang, &token, Some(msg)),
                );
            }
            Unlock::Locked => {
                let msg = lang.pick(
                    "Terlalu banyak percobaan. Tunggu 30 detik.",
                    "Too many tries. Wait 30 seconds.",
                );
                return html(
                    StatusCode::TOO_MANY_REQUESTS,
                    password_page(lang, &token, Some(msg)),
                );
            }
        },
    };
    let mut response = Response::new(Body::empty());
    *response.status_mut() = StatusCode::SEE_OTHER;
    set(&mut response, header::LOCATION, &format!("/s/{token}"));
    if let Some(session) = session {
        let cookie = format!(
            "{}={session}; Path=/s/{token}; HttpOnly; Secure; SameSite=Lax",
            cookie_name(&token)
        );
        set(&mut response, header::SET_COOKIE, &cookie);
    }
    response
}

#[derive(Debug, PartialEq, Eq)]
enum RangeSpec {
    Full,
    Partial { start: u64, end: u64 },
    Unsatisfiable,
}

/// Parses a single `bytes=` range. Anything unusual falls back to the whole file, as HTTP allows.
fn parse_range(value: Option<&str>, size: u64) -> RangeSpec {
    let Some((first, last)) = value
        .and_then(|v| v.trim().strip_prefix("bytes="))
        .and_then(|spec| spec.split_once('-'))
    else {
        return RangeSpec::Full;
    };
    let (start, end) = match (first.trim(), last.trim()) {
        ("", suffix) => match suffix.parse::<u64>() {
            Ok(0) => return RangeSpec::Unsatisfiable,
            Ok(n) => (size.saturating_sub(n), size.saturating_sub(1)),
            Err(_) => return RangeSpec::Full,
        },
        (start, "") => match start.parse::<u64>() {
            Ok(s) => (s, size.saturating_sub(1)),
            Err(_) => return RangeSpec::Full,
        },
        (start, end) => match (start.parse::<u64>(), end.parse::<u64>()) {
            (Ok(s), Ok(e)) if s <= e => (s, e.min(size.saturating_sub(1))),
            _ => return RangeSpec::Full,
        },
    };
    if start >= size {
        RangeSpec::Unsatisfiable
    } else {
        RangeSpec::Partial { start, end }
    }
}

async fn download_file(
    State(shares): State<ShareMap>,
    UrlPath((token, index)): UrlPath<(String, String)>,
    method: Method,
    headers: HeaderMap,
) -> Response {
    let Some(share) = open_share(&shares, &token) else {
        return not_found(&headers);
    };
    if let Some(p) = &share.password {
        if !p.is_unlocked(&token, &headers) {
            let lang = Lang::from_headers(&headers);
            return html(StatusCode::UNAUTHORIZED, password_page(lang, &token, None));
        }
    }
    let Some(shared) = index.parse().ok().and_then(|i: usize| share.files.get(i)) else {
        return not_found(&headers);
    };
    let opened = async {
        let file = tokio::fs::File::open(&shared.path).await?;
        let meta = file.metadata().await?;
        if !meta.is_file() {
            return Err(io::Error::from(io::ErrorKind::NotFound));
        }
        Ok((file, meta))
    };
    let Ok((mut file, meta)) = opened.await else {
        return not_found(&headers);
    };

    let size = meta.len();
    let modified = meta
        .modified()
        .ok()
        .and_then(|t| t.duration_since(UNIX_EPOCH).ok())
        .map_or(0, |d| d.as_nanos());
    let etag = format!("\"{size:x}-{modified:x}\"");

    // Resume only if the file is still the one the browser started with.
    let same_file = headers
        .get(header::IF_RANGE)
        .is_none_or(|v| v.as_bytes() == etag.as_bytes());
    let range = headers
        .get(header::RANGE)
        .filter(|_| same_file)
        .and_then(|v| v.to_str().ok());
    let (status, start, length) = match parse_range(range, size) {
        RangeSpec::Full => (StatusCode::OK, 0, size),
        RangeSpec::Partial { start, end } => (StatusCode::PARTIAL_CONTENT, start, end - start + 1),
        RangeSpec::Unsatisfiable => {
            let mut response = Response::new(Body::empty());
            *response.status_mut() = StatusCode::RANGE_NOT_SATISFIABLE;
            set(
                &mut response,
                header::CONTENT_RANGE,
                &format!("bytes */{size}"),
            );
            return response;
        }
    };

    let body = if method == Method::HEAD {
        Body::empty()
    } else {
        if file.seek(SeekFrom::Start(start)).await.is_err() {
            return not_found(&headers);
        }
        let reaches_end = start + length == size;
        stream_file(file, length, reaches_end, share.clone())
    };
    let mut response = Response::new(body);
    *response.status_mut() = status;
    set(&mut response, header::CONTENT_LENGTH, &length.to_string());
    if status == StatusCode::PARTIAL_CONTENT {
        let end = start + length - 1;
        set(
            &mut response,
            header::CONTENT_RANGE,
            &format!("bytes {start}-{end}/{size}"),
        );
    }
    set(
        &mut response,
        header::CONTENT_TYPE,
        "application/octet-stream",
    );
    set(
        &mut response,
        header::CONTENT_DISPOSITION,
        &content_disposition(&shared.name),
    );
    set(&mut response, header::ACCEPT_RANGES, "bytes");
    set(&mut response, header::ETAG, &etag);
    set(
        &mut response,
        header::CACHE_CONTROL,
        "private, no-cache, no-transform",
    );
    set(&mut response, header::X_CONTENT_TYPE_OPTIONS, "nosniff");
    response
}

fn stream_file(
    file: tokio::fs::File,
    length: u64,
    reaches_end: bool,
    share: Arc<Share>,
) -> Body {
    if length == 0 {
        share.completed.fetch_add(1, Ordering::SeqCst);
        return Body::empty();
    }
    let guard = ActiveDownload::begin(share);
    let stream = futures_util::stream::try_unfold(
        (file, length, guard),
        move |(mut file, remaining, guard)| async move {
            if remaining == 0 {
                return Ok::<_, io::Error>(None);
            }
            if guard.0.stopped.load(Ordering::SeqCst) {
                return Err(io::Error::other("link stopped"));
            }
            let mut buf = vec![0u8; remaining.min(READ_CHUNK as u64) as usize];
            let n = file.read(&mut buf).await?;
            if n == 0 {
                // Abort the connection so the browser does not accept a short file as complete.
                return Err(io::ErrorKind::UnexpectedEof.into());
            }
            buf.truncate(n);
            let remaining = remaining - n as u64;
            guard.0.bytes_sent.fetch_add(n as u64, Ordering::SeqCst);
            if remaining == 0 && reaches_end {
                guard.0.completed.fetch_add(1, Ordering::SeqCst);
            }
            Ok(Some((Bytes::from(buf), (file, remaining, guard))))
        },
    );
    Body::from_stream(stream)
}

fn content_disposition(name: &str) -> String {
    let ascii: String = name
        .chars()
        .map(|c| match c {
            '"' | '\\' | '%' => '_',
            c if c.is_ascii() && !c.is_ascii_control() => c,
            _ => '_',
        })
        .collect();
    let encoded: String = name
        .bytes()
        .map(|b| match b {
            b'A'..=b'Z' | b'a'..=b'z' | b'0'..=b'9' | b'-' | b'.' | b'_' | b'~' => {
                (b as char).to_string()
            }
            _ => format!("%{b:02X}"),
        })
        .collect();
    format!("attachment; filename=\"{ascii}\"; filename*=UTF-8''{encoded}")
}

fn set(response: &mut Response, name: header::HeaderName, value: &str) {
    if let Ok(value) = HeaderValue::from_str(value) {
        response.headers_mut().insert(name, value);
    }
}

fn cookie_name(token: &str) -> String {
    format!("rzs_{token}")
}

fn fill_random(buf: &mut [u8]) -> Result<(), String> {
    getrandom::fill(buf).map_err(|e| format!("No secure random source: {e}"))
}

fn random_token() -> Result<String, String> {
    let mut bytes = [0u8; 16];
    fill_random(&mut bytes)?;
    Ok(bytes.iter().map(|b| format!("{b:02x}")).collect())
}

fn now_ms() -> u64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map_or(0, |d| d.as_millis() as u64)
}

// ---------------------------------------------------------------------------
// Recipient pages
// ---------------------------------------------------------------------------

#[derive(Clone, Copy)]
enum Lang {
    Id,
    En,
}

impl Lang {
    fn from_headers(headers: &HeaderMap) -> Self {
        let preferred = headers
            .get(header::ACCEPT_LANGUAGE)
            .and_then(|v| v.to_str().ok())
            .and_then(|v| v.split([',', ';', '-']).next())
            .map(|v| v.trim().to_ascii_lowercase());
        match preferred.as_deref() {
            Some("id" | "in") => Lang::Id,
            _ => Lang::En,
        }
    }

    fn pick(self, id: &'static str, en: &'static str) -> &'static str {
        match self {
            Lang::Id => id,
            Lang::En => en,
        }
    }
}

fn html(status: StatusCode, page: String) -> Response {
    let mut response = Response::new(Body::from(page));
    *response.status_mut() = status;
    set(
        &mut response,
        header::CONTENT_TYPE,
        "text/html; charset=utf-8",
    );
    set(&mut response, header::CACHE_CONTROL, "no-store");
    set(&mut response, header::X_CONTENT_TYPE_OPTIONS, "nosniff");
    set(&mut response, header::REFERRER_POLICY, "no-referrer");
    set(
        &mut response,
        header::CONTENT_SECURITY_POLICY,
        "default-src 'none'; style-src 'unsafe-inline'; form-action 'self'; base-uri 'none'; frame-ancestors 'none'",
    );
    response
        .headers_mut()
        .insert("x-robots-tag", HeaderValue::from_static("noindex"));
    response
}

fn not_found(headers: &HeaderMap) -> Response {
    let lang = Lang::from_headers(headers);
    let title = lang.pick("Link ini tidak aktif", "This link is not active");
    let body = lang.pick(
        "Link sudah kedaluwarsa atau dihentikan pengirim. Minta link baru ke pengirimnya.",
        "It expired or the sender stopped it. Ask the sender for a new link.",
    );
    html(
        StatusCode::NOT_FOUND,
        page(lang, title, &format!("<h1>{title}</h1><p>{body}</p>")),
    )
}

fn password_page(lang: Lang, token: &str, error: Option<&str>) -> String {
    let title = lang.pick("File ini pakai password", "These files need a password");
    let label = lang.pick("Password dari pengirim", "Password from the sender");
    let button = lang.pick("Buka", "Open");
    let error = error.map_or(String::new(), |e| {
        format!("<p class=\"err\" role=\"alert\">{e}</p>")
    });
    page(
        lang,
        title,
        &format!(
            "<h1>{title}</h1><form method=\"post\" action=\"/s/{token}/unlock\">\
             <label for=\"p\">{label}</label>\
             <input id=\"p\" name=\"password\" type=\"password\" autocomplete=\"off\" required autofocus>\
             {error}<button>{button}</button></form>"
        ),
    )
}

fn files_page(lang: Lang, share: &Share) -> String {
    let title = match lang {
        Lang::Id => format!("{} file untuk kamu", share.files.len()),
        Lang::En if share.files.len() == 1 => "1 file for you".to_string(),
        Lang::En => format!("{} files for you", share.files.len()),
    };
    let download = lang.pick("Download", "Download");
    let rows: String = share
        .files
        .iter()
        .enumerate()
        .map(|(i, f)| {
            let name = escape_html(&f.name);
            format!(
                "<li><div><b>{name}</b><span>{}</span></div>\
                 <a href=\"/s/{}/f/{i}\" download aria-label=\"{download} {name}\">{download}</a></li>",
                format_size(f.size),
                share.token
            )
        })
        .collect();
    let minutes = share.expires_at_ms.saturating_sub(now_ms()).div_ceil(60_000);
    let (amount, id_unit, en_unit) = match minutes {
        0..=90 => (minutes, "menit", "min"),
        91..=2880 => (minutes.div_ceil(60), "jam", "hours"),
        _ => (minutes.div_ceil(1440), "hari", "days"),
    };
    let note = match lang {
        Lang::Id => format!(
            "File dikirim langsung dari PC pengirim, jadi PC-nya harus tetap nyala. Link berakhir dalam {amount} {id_unit}."
        ),
        Lang::En => format!(
            "Files come straight from the sender's PC, so it has to stay on. This link ends in {amount} {en_unit}."
        ),
    };
    page(
        lang,
        &title,
        &format!("<h1>{title}</h1><ul>{rows}</ul><p>{note}</p>"),
    )
}

fn page(lang: Lang, title: &str, body: &str) -> String {
    format!(
        "<!doctype html><html lang=\"{}\"><head><meta charset=\"utf-8\">\
         <meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">\
         <title>{title} · RustyZip</title><style>{PAGE_CSS}</style></head>\
         <body><main>{body}<footer>RustyZip</footer></main></body></html>",
        lang.pick("id", "en")
    )
}

const PAGE_CSS: &str = "\
:root{color-scheme:light dark;--bg:#f6f5f3;--card:#fff;--fg:#1c1b19;--mute:#66625c;--line:#dedad4;--btn:#b0441a;--err:#b3261e}\
@media(prefers-color-scheme:dark){:root{--bg:#151619;--card:#1e2026;--fg:#f1f3f5;--mute:#a3aab8;--line:#343843;--err:#ff8f85}}\
*{box-sizing:border-box}body{margin:0;background:var(--bg);color:var(--fg);font:16px/1.5 system-ui,sans-serif}\
main{max-width:560px;margin:0 auto;padding:48px 16px}h1{font-size:24px;line-height:1.25;margin:0 0 20px}\
ul{list-style:none;margin:0 0 20px;padding:0;background:var(--card);border:1px solid var(--line);border-radius:12px}\
li{display:flex;align-items:center;gap:16px;padding:14px 16px}li+li{border-top:1px solid var(--line)}\
li div{flex:1;min-width:0}b{display:block;font-weight:600;overflow-wrap:anywhere}span,p,footer{color:var(--mute);font-size:14px}\
a,button{display:inline-block;min-height:44px;padding:10px 18px;border:0;border-radius:8px;background:var(--btn);color:#fff;font:600 15px/24px system-ui,sans-serif;text-decoration:none;cursor:pointer}\
a:focus-visible,button:focus-visible,input:focus-visible{outline:2px solid var(--fg);outline-offset:2px}\
label{display:block;margin-bottom:6px}input{width:100%;min-height:44px;margin-bottom:12px;padding:8px 12px;border:1px solid var(--line);border-radius:8px;background:var(--card);color:var(--fg);font:inherit}\
.err{color:var(--err);margin:0 0 12px}footer{margin-top:32px}";

fn escape_html(s: &str) -> String {
    s.chars()
        .map(|c| match c {
            '&' => "&amp;".to_string(),
            '<' => "&lt;".to_string(),
            '>' => "&gt;".to_string(),
            '"' => "&quot;".to_string(),
            '\'' => "&#39;".to_string(),
            c => c.to_string(),
        })
        .collect()
}

fn format_size(bytes: u64) -> String {
    const UNITS: [&str; 5] = ["B", "KB", "MB", "GB", "TB"];
    let mut value = bytes as f64;
    let mut unit = 0;
    while value >= 1024.0 && unit < UNITS.len() - 1 {
        value /= 1024.0;
        unit += 1;
    }
    if unit == 0 {
        format!("{bytes} B")
    } else {
        format!("{value:.1} {}", UNITS[unit])
    }
}

#[cfg(test)]
mod tests;
