use std::collections::HashMap;
use std::io::{self, Read, Write};
use std::net::SocketAddr;
use std::sync::{Arc, Mutex, OnceLock};
use std::time::{Duration, Instant};

use anyhow::{anyhow, Context, Result};
use iroh::address_lookup::{DnsAddressLookup, PkarrPublisher, PkarrResolver};
use iroh::endpoint::{presets, Connection, QuicTransportConfig, RecvStream, SendStream, VarInt};
use iroh::{Endpoint, EndpointAddr, EndpointId, RelayMode, RelayUrl, SecretKey, TransportAddr};
use tokio::runtime::{Builder as TokioBuilder, Runtime};
use tokio::sync::watch;

/// Exclusive ALPN for RustyZip Link v1 QUIC streams over iroh.
pub const P2P_ALPN: &[u8] = b"rustyzip/link/1";

const P2P_KEY_CONTEXT: &str = "RustyZip P2P Ed25519 Key v1";
const CLIENT_IDLE_TIMEOUT: Duration = Duration::from_secs(60);
const CLIENT_REAP_INTERVAL: Duration = Duration::from_secs(10);
const SERVER_CLOSE_TIMEOUT: Duration = Duration::from_secs(2);
const DEFAULT_STREAM_TIMEOUT: Duration = Duration::from_secs(90);
const QUIC_KEEP_ALIVE_INTERVAL: Duration = Duration::from_secs(12);
const QUIC_MAX_IDLE_TIMEOUT: Duration = Duration::from_secs(60);
const QUIC_STREAM_RECEIVE_WINDOW: u32 = 8 * 1024 * 1024;
const QUIC_RECEIVE_WINDOW: u32 = 32 * 1024 * 1024;
const QUIC_SEND_WINDOW: u64 = 16 * 1024 * 1024;
const RELAY_POLL_INITIAL: Duration = Duration::from_millis(250);
const RELAY_POLL_STEADY: Duration = Duration::from_secs(5);

static SHARED_RUNTIME: OnceLock<Runtime> = OnceLock::new();
static CLIENT_STATE: OnceLock<Mutex<ClientEndpointState>> = OnceLock::new();

struct ClientEndpointState {
    endpoint: Option<Endpoint>,
    connections: HashMap<EndpointId, Connection>,
    last_used: Instant,
    generation: u64,
}

/// Returns the process-wide multi-thread Tokio runtime shared by P2P client and server tasks.
pub fn shared_runtime() -> &'static Runtime {
    SHARED_RUNTIME.get_or_init(|| {
        TokioBuilder::new_multi_thread()
            .worker_threads(2)
            .thread_name("rzy-p2p-rt")
            .enable_all()
            .build()
            .expect("Failed to initialize Tokio runtime for RustyZip P2P")
    })
}

#[derive(Clone, Copy)]
enum QuicSuiteKind {
    Aes128Gcm,
    Aes256Gcm,
    ChaCha20Poly1305,
}

enum MultipathPacketCipher {
    Aes128(aes_gcm::Aes128Gcm),
    Aes256(aes_gcm::Aes256Gcm),
    ChaCha20(chacha20poly1305::ChaCha20Poly1305),
}

struct MultipathPacketKey {
    iv: rustls::crypto::cipher::Iv,
    cipher: MultipathPacketCipher,
}

impl rustls::quic::PacketKey for MultipathPacketKey {
    fn encrypt_in_place(
        &self,
        packet_number: u64,
        header: &[u8],
        payload: &mut [u8],
    ) -> std::result::Result<rustls::quic::Tag, rustls::Error> {
        self.encrypt_in_place_for_path(0, packet_number, header, payload)
    }

    fn encrypt_in_place_for_path(
        &self,
        path_id: u32,
        packet_number: u64,
        header: &[u8],
        payload: &mut [u8],
    ) -> std::result::Result<rustls::quic::Tag, rustls::Error> {
        use aes_gcm::aead::AeadInOut as _;
        use chacha20poly1305::aead::AeadInPlace as _;
        let nonce = rustls::crypto::cipher::Nonce::for_path(path_id, &self.iv, packet_number).0;
        match &self.cipher {
            MultipathPacketCipher::Aes128(c) => c
                .encrypt_inout_detached(&nonce.into(), header, payload.into())
                .map(|t| rustls::quic::Tag::from(t.as_ref()))
                .map_err(|_| rustls::Error::EncryptError),
            MultipathPacketCipher::Aes256(c) => c
                .encrypt_inout_detached(&nonce.into(), header, payload.into())
                .map(|t| rustls::quic::Tag::from(t.as_ref()))
                .map_err(|_| rustls::Error::EncryptError),
            MultipathPacketCipher::ChaCha20(c) => c
                .encrypt_in_place_detached((&nonce).into(), header, payload)
                .map(|t| rustls::quic::Tag::from(t.as_slice()))
                .map_err(|_| rustls::Error::EncryptError),
        }
    }

    fn decrypt_in_place<'a>(
        &self,
        packet_number: u64,
        header: &[u8],
        payload: &'a mut [u8],
    ) -> std::result::Result<&'a [u8], rustls::Error> {
        self.decrypt_in_place_for_path(0, packet_number, header, payload)
    }

    fn decrypt_in_place_for_path<'a>(
        &self,
        path_id: u32,
        packet_number: u64,
        header: &[u8],
        payload: &'a mut [u8],
    ) -> std::result::Result<&'a [u8], rustls::Error> {
        use aes_gcm::aead::AeadInOut as _;
        use chacha20poly1305::aead::AeadInPlace as _;
        const TAG_LEN: usize = 16;
        if payload.len() < TAG_LEN {
            return Err(rustls::Error::DecryptError);
        }
        let plain_len = payload.len() - TAG_LEN;
        let (ct, tag_slice) = payload.split_at_mut(plain_len);
        let tag_arr: [u8; TAG_LEN] = tag_slice
            .try_into()
            .map_err(|_| rustls::Error::DecryptError)?;
        let nonce = rustls::crypto::cipher::Nonce::for_path(path_id, &self.iv, packet_number).0;
        match &self.cipher {
            MultipathPacketCipher::Aes128(c) => c
                .decrypt_inout_detached(&nonce.into(), header, ct.into(), (&tag_arr).into())
                .map_err(|_| rustls::Error::DecryptError)?,
            MultipathPacketCipher::Aes256(c) => c
                .decrypt_inout_detached(&nonce.into(), header, ct.into(), (&tag_arr).into())
                .map_err(|_| rustls::Error::DecryptError)?,
            MultipathPacketCipher::ChaCha20(c) => c
                .decrypt_in_place_detached((&nonce).into(), header, ct, (&tag_arr).into())
                .map_err(|_| rustls::Error::DecryptError)?,
        }
        Ok(&payload[..plain_len])
    }

    fn tag_len(&self) -> usize {
        16
    }

    fn integrity_limit(&self) -> u64 {
        match &self.cipher {
            MultipathPacketCipher::ChaCha20(_) => 1 << 36,
            MultipathPacketCipher::Aes128(_) | MultipathPacketCipher::Aes256(_) => 1 << 52,
        }
    }

    fn confidentiality_limit(&self) -> u64 {
        match &self.cipher {
            MultipathPacketCipher::ChaCha20(_) => u64::MAX,
            MultipathPacketCipher::Aes128(_) | MultipathPacketCipher::Aes256(_) => 1 << 23,
        }
    }
}

struct MultipathQuicKeyBuilder {
    kind: QuicSuiteKind,
    inner_hp: rustls_pq_rustcrypto::quic::KeyBuilder,
}

impl rustls::quic::Algorithm for MultipathQuicKeyBuilder {
    fn packet_key(
        &self,
        key: rustls::crypto::cipher::AeadKey,
        iv: rustls::crypto::cipher::Iv,
    ) -> Box<dyn rustls::quic::PacketKey> {
        use aes_gcm::KeyInit as _;
        use chacha20poly1305::KeyInit as _;
        let k = key.as_ref();
        let cipher = match self.kind {
            QuicSuiteKind::Aes128Gcm => MultipathPacketCipher::Aes128(
                aes_gcm::Aes128Gcm::new_from_slice(k).expect("valid AES-128 QUIC key"),
            ),
            QuicSuiteKind::Aes256Gcm => MultipathPacketCipher::Aes256(
                aes_gcm::Aes256Gcm::new_from_slice(k).expect("valid AES-256 QUIC key"),
            ),
            QuicSuiteKind::ChaCha20Poly1305 => MultipathPacketCipher::ChaCha20(
                chacha20poly1305::ChaCha20Poly1305::new_from_slice(k)
                    .expect("valid ChaCha20 QUIC key"),
            ),
        };
        Box::new(MultipathPacketKey { iv, cipher })
    }

    fn header_protection_key(
        &self,
        key: rustls::crypto::cipher::AeadKey,
    ) -> Box<dyn rustls::quic::HeaderProtectionKey> {
        self.inner_hp.header_protection_key(key)
    }

    fn aead_key_len(&self) -> usize {
        self.inner_hp.aead_key_len()
    }
}

/// Builds a 100% pure-Rust `rustls::crypto::CryptoProvider` backed by RustCrypto (`rustls-pq-rustcrypto`)
/// with RFC 9001 + QUIC Multipath packet/header-protection algorithms attached to every TLS 1.3 suite.
fn pure_rust_crypto_provider() -> Arc<rustls::crypto::CryptoProvider> {
    static PROVIDER: OnceLock<Arc<rustls::crypto::CryptoProvider>> = OnceLock::new();
    Arc::clone(PROVIDER.get_or_init(|| {
        let mut base = rustls_pq_rustcrypto::provider();

        let patch_tls13 = |suite: &'static rustls::Tls13CipherSuite,
                           kind: QuicSuiteKind,
                           make_hp: fn(
            &'static rustls::Tls13CipherSuite,
        )
            -> rustls_pq_rustcrypto::quic::KeyBuilder|
         -> rustls::SupportedCipherSuite {
            let kb: &'static MultipathQuicKeyBuilder = Box::leak(Box::new(MultipathQuicKeyBuilder {
                kind,
                inner_hp: make_hp(suite),
            }));
            let patched: &'static rustls::Tls13CipherSuite =
                Box::leak(Box::new(rustls::Tls13CipherSuite {
                    common: rustls::CipherSuiteCommon {
                        suite: suite.common.suite,
                        hash_provider: suite.common.hash_provider,
                        confidentiality_limit: suite.common.confidentiality_limit,
                    },
                    hkdf_provider: suite.hkdf_provider,
                    aead_alg: suite.aead_alg,
                    quic: Some(kb),
                }));
            rustls::SupportedCipherSuite::Tls13(patched)
        };

        for s in &mut base.cipher_suites {
            if let rustls::SupportedCipherSuite::Tls13(t) = *s {
                *s = match t.common.suite {
                    rustls::CipherSuite::TLS13_AES_128_GCM_SHA256 => patch_tls13(
                        t,
                        QuicSuiteKind::Aes128Gcm,
                        rustls_pq_rustcrypto::quic::KeyBuilder::new_aes128,
                    ),
                    rustls::CipherSuite::TLS13_AES_256_GCM_SHA384 => patch_tls13(
                        t,
                        QuicSuiteKind::Aes256Gcm,
                        rustls_pq_rustcrypto::quic::KeyBuilder::new_aes256,
                    ),
                    rustls::CipherSuite::TLS13_CHACHA20_POLY1305_SHA256 => patch_tls13(
                        t,
                        QuicSuiteKind::ChaCha20Poly1305,
                        rustls_pq_rustcrypto::quic::KeyBuilder::new_chacha20,
                    ),
                    _ => *s,
                };
            }
        }

        let arc = Arc::new(base);
        // Install process-wide default so `reqwest` (rustls-no-provider) inside `iroh-relay` / `iroh-dns` uses it.
        let _ = rustls::crypto::CryptoProvider::install_default((*arc).clone());
        arc
    }))
}

fn build_endpoint_builder(
    secret_key: Option<SecretKey>,
    alpns: Vec<Vec<u8>>,
    publish_dns: bool,
) -> iroh::endpoint::Builder {
    let provider = pure_rust_crypto_provider();
    let transport_config = QuicTransportConfig::builder()
        .keep_alive_interval(QUIC_KEEP_ALIVE_INTERVAL)
        .max_idle_timeout(Some(
            QUIC_MAX_IDLE_TIMEOUT
                .try_into()
                .expect("QUIC_MAX_IDLE_TIMEOUT fits in IdleTimeout"),
        ))
        .stream_receive_window(VarInt::from_u32(QUIC_STREAM_RECEIVE_WINDOW))
        .receive_window(VarInt::from_u32(QUIC_RECEIVE_WINDOW))
        .send_window(QUIC_SEND_WINDOW)
        .build();
    // RelayMode::Default already includes NA east/west, EU, and APAC Singapore
    // (aps1-1.relay.n0.iroh.link.) in a BTreeMap-backed RelayMap and probes all
    // relays for lowest RTT via net_report with hysteresis.
    let mut builder = Endpoint::builder(presets::Empty)
        .crypto_provider(provider)
        .transport_config(transport_config)
        .alpns(alpns)
        .relay_mode(RelayMode::Default)
        .address_lookup(PkarrResolver::n0_dns())
        .address_lookup(DnsAddressLookup::n0_dns());

    if publish_dns {
        builder = builder.address_lookup(PkarrPublisher::n0_dns());
    }
    if let Some(sk) = secret_key {
        builder = builder.secret_key(sk);
    }
    builder
}

/// Derives a deterministic Ed25519 `iroh::SecretKey` from RustyZip Link's `secret_bytes`.
pub fn derive_p2p_secret_key(secret_bytes: &[u8]) -> SecretKey {
    let key_bytes = blake3::derive_key(P2P_KEY_CONTEXT, secret_bytes);
    SecretKey::from_bytes(&key_bytes)
}

/// Returns the deterministic 64-char lowercase hex `EndpointId` corresponding to `secret_bytes`.
pub fn derive_p2p_node_id(secret_bytes: &[u8]) -> String {
    derive_p2p_secret_key(secret_bytes).public().to_string()
}

/// Returns `true` if `addr` uses the `p2p://` URI scheme.
pub fn is_p2p_addr(addr: &str) -> bool {
    let trimmed = addr.trim();
    trimmed.len() >= 6 && trimmed[..6].eq_ignore_ascii_case("p2p://")
}

/// Formats a peer address as `p2p://<node_id_hex>` or `p2p://<node_id_hex>?relay=<url_encoded_relay_url>`.
pub fn format_p2p_addr(node_id: &str, relay_url: Option<&str>) -> String {
    let id = node_id.trim();
    match relay_url.map(str::trim).filter(|s| !s.is_empty()) {
        Some(relay) => format!("p2p://{}?relay={}", id, percent_encode(relay)),
        None => format!("p2p://{}", id),
    }
}

#[derive(Debug, Clone)]
pub struct ParsedP2pAddr {
    pub endpoint_id: EndpointId,
    pub relay_url: Option<RelayUrl>,
    pub direct_addrs: Vec<SocketAddr>,
}

/// Parses `p2p://<node_id_hex>`, `p2p://<node_id_hex>?relay=<url_encoded>`, and optional `&addr=<socket_addr>`.
pub fn parse_p2p_addr(addr: &str) -> Result<ParsedP2pAddr> {
    let trimmed = addr.trim();
    if !is_p2p_addr(trimmed) {
        anyhow::bail!("Bukan alamat P2P yang valid (harus diawali p2p://): {}", addr);
    }
    let rest = &trimmed[6..];
    let (id_part, query_part) = match rest.split_once('?') {
        Some((h, q)) => (h.trim().trim_end_matches('/'), Some(q)),
        None => (rest.trim().trim_end_matches('/'), None),
    };
    if id_part.is_empty() {
        anyhow::bail!("Node ID pada alamat P2P kosong");
    }
    let endpoint_id: EndpointId = id_part
        .parse()
        .with_context(|| format!("Node ID P2P tidak valid: {}", id_part))?;

    let mut relay_url: Option<RelayUrl> = None;
    let mut direct_addrs: Vec<SocketAddr> = Vec::new();

    if let Some(query) = query_part {
        for pair in query.split('&') {
            if pair.is_empty() {
                continue;
            }
            let (k, v) = match pair.split_once('=') {
                Some((k, v)) => (k.trim(), v.trim()),
                None => continue,
            };
            let decoded = percent_decode(v)?;
            if k.eq_ignore_ascii_case("relay") && !decoded.is_empty() {
                let parsed: RelayUrl = decoded
                    .parse()
                    .with_context(|| format!("Relay URL P2P tidak valid: {}", decoded))?;
                relay_url = Some(parsed);
            } else if k.eq_ignore_ascii_case("addr") && !decoded.is_empty() {
                let sa: SocketAddr = decoded
                    .parse()
                    .with_context(|| format!("Alamat langsung P2P tidak valid: {}", decoded))?;
                direct_addrs.push(sa);
            }
        }
    }

    Ok(ParsedP2pAddr {
        endpoint_id,
        relay_url,
        direct_addrs,
    })
}

fn percent_encode(input: &str) -> String {
    const HEX: &[u8; 16] = b"0123456789ABCDEF";
    let mut out = String::with_capacity(input.len() + 12);
    for &b in input.as_bytes() {
        if b.is_ascii_alphanumeric() || matches!(b, b'-' | b'_' | b'.' | b'~') {
            out.push(b as char);
        } else {
            out.push('%');
            out.push(HEX[(b >> 4) as usize] as char);
            out.push(HEX[(b & 0x0F) as usize] as char);
        }
    }
    out
}

fn percent_decode(input: &str) -> Result<String> {
    let bytes = input.as_bytes();
    let mut out = Vec::with_capacity(bytes.len());
    let mut i = 0;
    while i < bytes.len() {
        match bytes[i] {
            b'%' => {
                if i + 2 >= bytes.len() {
                    anyhow::bail!("Percent-encoding tidak lengkap pada URL P2P");
                }
                let hi = from_hex_digit(bytes[i + 1])
                    .ok_or_else(|| anyhow!("Karakter hex tidak valid pada URL P2P"))?;
                let lo = from_hex_digit(bytes[i + 2])
                    .ok_or_else(|| anyhow!("Karakter hex tidak valid pada URL P2P"))?;
                out.push((hi << 4) | lo);
                i += 3;
            }
            b'+' => {
                out.push(b' ');
                i += 1;
            }
            b => {
                out.push(b);
                i += 1;
            }
        }
    }
    String::from_utf8(out).context("Nilai query URL P2P bukan UTF-8 valid")
}

fn from_hex_digit(b: u8) -> Option<u8> {
    match b {
        b'0'..=b'9' => Some(b - b'0'),
        b'a'..=b'f' => Some(b - b'a' + 10),
        b'A'..=b'F' => Some(b - b'A' + 10),
        _ => None,
    }
}

fn client_state_slot() -> &'static Mutex<ClientEndpointState> {
    CLIENT_STATE.get_or_init(|| {
        Mutex::new(ClientEndpointState {
            endpoint: None,
            connections: HashMap::new(),
            last_used: Instant::now(),
            generation: 0,
        })
    })
}

fn get_or_create_client_endpoint(timeout: Duration) -> Result<(Endpoint, u64)> {
    let stale_conns = {
        let mut guard = client_state_slot().lock().unwrap();
        let existing_live = guard.endpoint.as_ref().and_then(|ep| {
            if !ep.is_closed() {
                Some((ep.clone(), guard.generation))
            } else {
                None
            }
        });
        if let Some(res) = existing_live {
            guard.last_used = Instant::now();
            return Ok(res);
        }
        guard.endpoint = None;
        guard
            .connections
            .drain()
            .map(|(_, c)| c)
            .collect::<Vec<_>>()
    };
    for conn in stale_conns {
        conn.close(0u32.into(), b"stale_ep");
    }

    let rt = shared_runtime();
    let new_ep = rt.block_on(async {
        tokio::time::timeout(
            timeout,
            build_endpoint_builder(None, Vec::new(), false).bind(),
        )
        .await
        .map_err(|_| anyhow!("Timeout saat inisialisasi endpoint P2P client"))?
        .map_err(|e| anyhow!("Gagal bind endpoint P2P client: {}", e))
    })?;

    let mut installed_gen = None;
    let chosen = {
        let mut guard = client_state_slot().lock().unwrap();
        let existing_live = guard.endpoint.as_ref().and_then(|existing| {
            if !existing.is_closed() {
                Some((existing.clone(), guard.generation))
            } else {
                None
            }
        });
        if let Some(res) = existing_live {
            guard.last_used = Instant::now();
            res
        } else {
            guard.generation = guard.generation.wrapping_add(1);
            let g = guard.generation;
            guard.endpoint = Some(new_ep.clone());
            guard.last_used = Instant::now();
            installed_gen = Some(g);
            (new_ep.clone(), g)
        }
    };

    if let Some(my_gen) = installed_gen {
        spawn_idle_reaper(my_gen);
    } else {
        // Another thread won the race; close our extra endpoint cleanly.
        rt.spawn(async move {
            let _ = tokio::time::timeout(SERVER_CLOSE_TIMEOUT, new_ep.close()).await;
        });
    }

    Ok(chosen)
}

fn get_pooled_connection(expected_gen: u64, endpoint_id: EndpointId) -> Option<Connection> {
    let mut guard = client_state_slot().lock().unwrap();
    if guard.generation != expected_gen {
        return None;
    }
    let ep_live = guard.endpoint.as_ref().is_some_and(|ep| !ep.is_closed());
    if !ep_live {
        return None;
    }
    if let Some(conn) = guard.connections.get(&endpoint_id).cloned() {
        if conn.close_reason().is_none() {
            guard.last_used = Instant::now();
            return Some(conn);
        }
        guard.connections.remove(&endpoint_id);
    }
    None
}

fn store_pooled_connection(expected_gen: u64, endpoint_id: EndpointId, conn: Connection) {
    let mut close_incoming = false;
    let mut replaced = None;
    {
        let mut guard = client_state_slot().lock().unwrap();
        let ep_live = guard.endpoint.as_ref().is_some_and(|ep| !ep.is_closed());
        if guard.generation != expected_gen || !ep_live || conn.close_reason().is_some() {
            close_incoming = true;
        } else {
            guard.last_used = Instant::now();
            replaced = guard.connections.insert(endpoint_id, conn.clone());
        }
    }
    if close_incoming {
        conn.close(0u32.into(), b"reset");
    } else if let Some(prev) = replaced {
        if prev.stable_id() != conn.stable_id() {
            prev.close(0u32.into(), b"replaced");
        }
    }
}

fn evict_pooled_connection(expected_gen: u64, endpoint_id: EndpointId, bad_conn: &Connection) {
    {
        let mut guard = client_state_slot().lock().unwrap();
        if guard.generation == expected_gen {
            let matches = guard
                .connections
                .get(&endpoint_id)
                .is_some_and(|cur| cur.stable_id() == bad_conn.stable_id());
            if matches {
                guard.connections.remove(&endpoint_id);
            }
        }
    }
    bad_conn.close(0u32.into(), b"stale");
}

fn spawn_idle_reaper(my_gen: u64) {
    shared_runtime().spawn(async move {
        loop {
            tokio::time::sleep(CLIENT_REAP_INTERVAL).await;
            let (ep_to_close, conns_to_close) = {
                let mut guard = client_state_slot().lock().unwrap();
                if guard.generation != my_gen {
                    return;
                }
                match &guard.endpoint {
                    None => return,
                    Some(ep) if ep.is_closed() => {
                        guard.endpoint = None;
                        let conns: Vec<Connection> =
                            guard.connections.drain().map(|(_, c)| c).collect();
                        (None, conns)
                    }
                    Some(_) if guard.last_used.elapsed() >= CLIENT_IDLE_TIMEOUT => {
                        guard.generation = guard.generation.wrapping_add(1);
                        let ep = guard.endpoint.take();
                        let conns: Vec<Connection> =
                            guard.connections.drain().map(|(_, c)| c).collect();
                        (ep, conns)
                    }
                    Some(_) => continue,
                }
            };
            for conn in conns_to_close {
                conn.close(0u32.into(), b"idle");
            }
            if let Some(ep) = ep_to_close {
                let _ = tokio::time::timeout(SERVER_CLOSE_TIMEOUT, ep.close()).await;
            }
            return;
        }
    });
}

fn touch_client_endpoint() {
    if let Some(slot) = CLIENT_STATE.get() {
        if let Ok(mut guard) = slot.lock() {
            if guard.endpoint.is_some() {
                guard.last_used = Instant::now();
            }
        }
    }
}

/// Immediately drops the cached P2P client endpoint and all pooled QUIC connections so stale sockets
/// are released on Wi-Fi ↔ cellular transitions (called from Android `NetworkCallback` or tests).
pub fn reset_p2p_client() {
    let (old_ep, old_conns) = {
        let mut guard = client_state_slot().lock().unwrap();
        guard.generation = guard.generation.wrapping_add(1);
        let conns: Vec<Connection> = guard.connections.drain().map(|(_, c)| c).collect();
        (guard.endpoint.take(), conns)
    };
    for conn in old_conns {
        conn.close(0u32.into(), b"reset");
    }
    if let Some(ep) = old_ep {
        shared_runtime().spawn(async move {
            let _ = tokio::time::timeout(SERVER_CLOSE_TIMEOUT, ep.close()).await;
        });
    }
}

/// Synchronous `Read` + `Write` wrapper around an `iroh` bidirectional QUIC stream.
pub struct P2pStream {
    conn: Connection,
    send: SendStream,
    recv: RecvStream,
    read_timeout: Option<Duration>,
    write_timeout: Option<Duration>,
    close_conn_on_drop: bool,
    finished: bool,
}

impl P2pStream {
    pub(crate) fn from_server(conn: Connection, send: SendStream, recv: RecvStream) -> Self {
        Self {
            conn,
            send,
            recv,
            read_timeout: Some(DEFAULT_STREAM_TIMEOUT),
            write_timeout: Some(DEFAULT_STREAM_TIMEOUT),
            close_conn_on_drop: false,
            finished: false,
        }
    }

    pub fn set_read_timeout(&mut self, timeout: Option<Duration>) {
        self.read_timeout = timeout;
    }

    pub fn set_write_timeout(&mut self, timeout: Option<Duration>) {
        self.write_timeout = timeout;
    }

    pub fn peer_node_id(&self) -> String {
        self.conn.remote_id().to_string()
    }

    pub fn connection_handle(&self) -> Connection {
        self.conn.clone()
    }
}

impl Read for P2pStream {
    fn read(&mut self, buf: &mut [u8]) -> io::Result<usize> {
        let rt = shared_runtime();
        let recv = &mut self.recv;
        let res = match self.read_timeout {
            Some(dur) => rt
                .block_on(async { tokio::time::timeout(dur, recv.read(buf)).await })
                .map_err(|_| io::Error::new(io::ErrorKind::TimedOut, "P2P read timeout"))?,
            None => rt.block_on(recv.read(buf)),
        };
        touch_client_endpoint();
        match res {
            Ok(Some(n)) => Ok(n),
            Ok(None) => Ok(0),
            Err(e) => Err(io::Error::new(io::ErrorKind::BrokenPipe, e.to_string())),
        }
    }
}

impl Write for P2pStream {
    fn write(&mut self, buf: &[u8]) -> io::Result<usize> {
        let rt = shared_runtime();
        let send = &mut self.send;
        let res = match self.write_timeout {
            Some(dur) => rt
                .block_on(async { tokio::time::timeout(dur, send.write(buf)).await })
                .map_err(|_| io::Error::new(io::ErrorKind::TimedOut, "P2P write timeout"))?,
            None => rt.block_on(send.write(buf)),
        };
        touch_client_endpoint();
        res.map_err(|e| io::Error::new(io::ErrorKind::BrokenPipe, e.to_string()))
    }

    fn write_all(&mut self, buf: &[u8]) -> io::Result<()> {
        let rt = shared_runtime();
        let send = &mut self.send;
        let res = match self.write_timeout {
            Some(dur) => rt
                .block_on(async { tokio::time::timeout(dur, send.write_all(buf)).await })
                .map_err(|_| io::Error::new(io::ErrorKind::TimedOut, "P2P write timeout"))?,
            None => rt.block_on(send.write_all(buf)),
        };
        touch_client_endpoint();
        res.map_err(|e| io::Error::new(io::ErrorKind::BrokenPipe, e.to_string()))
    }

    fn flush(&mut self) -> io::Result<()> {
        Ok(())
    }
}

impl Drop for P2pStream {
    fn drop(&mut self) {
        if !self.finished {
            let _ = self.send.finish();
            self.finished = true;
        }
        if self.close_conn_on_drop {
            self.conn.close(0u32.into(), b"done");
        }
    }
}

/// Dials a peer over `p2p://<node_id_hex>[?relay=<url_encoded>][&addr=<ip:port>]` using `P2P_ALPN`,
/// reusing a live pooled QUIC `Connection` for 0-RTT bidirectional stream multiplexing whenever possible.
pub fn p2p_connect(addr: &str, timeout: Duration) -> Result<P2pStream> {
    let parsed = parse_p2p_addr(addr)?;
    let (endpoint, endpoint_gen) = get_or_create_client_endpoint(timeout)?;

    if let Some(cached_conn) = get_pooled_connection(endpoint_gen, parsed.endpoint_id) {
        let cached_res = shared_runtime()
            .block_on(async { tokio::time::timeout(timeout, cached_conn.open_bi()).await });
        match cached_res {
            Ok(Ok((send, recv))) => {
                touch_client_endpoint();
                return Ok(P2pStream {
                    conn: cached_conn,
                    send,
                    recv,
                    read_timeout: Some(timeout),
                    write_timeout: Some(timeout),
                    close_conn_on_drop: false,
                    finished: false,
                });
            }
            _ => {
                // Stale/dropped connection (e.g. cell tower switch); evict and reconnect once below.
                evict_pooled_connection(endpoint_gen, parsed.endpoint_id, &cached_conn);
            }
        }
    }

    let mut transport_addrs = Vec::with_capacity(parsed.direct_addrs.len() + 1);
    for ip_addr in parsed.direct_addrs {
        transport_addrs.push(TransportAddr::Ip(ip_addr));
    }
    if let Some(relay) = parsed.relay_url {
        transport_addrs.push(TransportAddr::Relay(relay));
    }
    let endpoint_addr = EndpointAddr::from_parts(parsed.endpoint_id, transport_addrs);

    let (conn, send, recv) = shared_runtime().block_on(async {
        let conn = tokio::time::timeout(timeout, endpoint.connect(endpoint_addr, P2P_ALPN))
            .await
            .map_err(|_| anyhow!("Timeout saat koneksi P2P ke {}", parsed.endpoint_id))?
            .map_err(|e| anyhow!("Gagal koneksi P2P ke {}: {}", parsed.endpoint_id, e))?;

        match tokio::time::timeout(timeout, conn.open_bi()).await {
            Ok(Ok((send, recv))) => Ok::<_, anyhow::Error>((conn, send, recv)),
            Ok(Err(e)) => {
                conn.close(0u32.into(), b"open_bi_err");
                Err(anyhow!("Gagal membuka stream bi-direksional P2P: {}", e))
            }
            Err(_) => {
                conn.close(0u32.into(), b"open_bi_timeout");
                Err(anyhow!("Timeout saat membuka stream bi-direksional P2P"))
            }
        }
    })?;

    store_pooled_connection(endpoint_gen, parsed.endpoint_id, conn.clone());
    touch_client_endpoint();

    Ok(P2pStream {
        conn,
        send,
        recv,
        read_timeout: Some(timeout),
        write_timeout: Some(timeout),
        close_conn_on_drop: false,
        finished: false,
    })
}

/// Handle managing a running server-side `iroh::Endpoint` bound to `P2P_ALPN`.
pub struct P2pServerHandle {
    node_id: String,
    endpoint: Endpoint,
    stop_tx: watch::Sender<bool>,
}

impl P2pServerHandle {
    /// Starts a P2P accept loop for `secret_bytes`, calling `on_stream(stream, peer_node_id)` on a dedicated OS thread
    /// for each incoming bidirectional stream, and calling `on_relay_url(relay)` whenever the home relay URL updates.
    pub fn start(
        secret_bytes: &[u8],
        on_stream: Arc<dyn Fn(P2pStream, String) + Send + Sync>,
        on_relay_url: Arc<dyn Fn(String) + Send + Sync>,
    ) -> Result<Self> {
        let secret_key = derive_p2p_secret_key(secret_bytes);
        let node_id = secret_key.public().to_string();
        let endpoint = shared_runtime().block_on(async {
            tokio::time::timeout(
                Duration::from_secs(10),
                build_endpoint_builder(Some(secret_key), vec![P2P_ALPN.to_vec()], true).bind(),
            )
            .await
            .map_err(|_| anyhow!("Timeout saat bind endpoint P2P server"))?
            .map_err(|e| anyhow!("Gagal bind endpoint P2P server: {}", e))
        })?;

        let (stop_tx, stop_rx) = watch::channel(false);

        // Background task reporting home relay URL as soon as the endpoint connects to a relay.
        {
            let ep = endpoint.clone();
            let mut rx = stop_rx.clone();
            let cb = Arc::clone(&on_relay_url);
            shared_runtime().spawn(async move {
                let mut last_relay = String::new();
                loop {
                    let current = ep
                        .addr()
                        .relay_urls()
                        .next()
                        .map(|u| u.to_string())
                        .unwrap_or_default();
                    if current != last_relay {
                        last_relay = current.clone();
                        cb(current);
                    }
                    let wait = if last_relay.is_empty() {
                        RELAY_POLL_INITIAL
                    } else {
                        RELAY_POLL_STEADY
                    };
                    tokio::select! {
                        _ = rx.changed() => {
                            if *rx.borrow() {
                                return;
                            }
                        }
                        _ = tokio::time::sleep(wait) => {}
                    }
                }
            });
        }

        // Accept task spawning one OS thread per stream so synchronous `EncryptedChannel` never blocks Tokio workers.
        {
            let ep = endpoint.clone();
            let mut rx = stop_rx;
            shared_runtime().spawn(async move {
                loop {
                    let incoming = tokio::select! {
                        _ = rx.changed() => {
                            if *rx.borrow() {
                                break;
                            }
                            continue;
                        }
                        inc = ep.accept() => match inc {
                            Some(i) => i,
                            None => break,
                        }
                    };

                    let handler = Arc::clone(&on_stream);
                    tokio::spawn(async move {
                        let conn = match incoming.await {
                            Ok(c) => c,
                            Err(_) => return,
                        };
                        let peer_id = conn.remote_id().to_string();
                        loop {
                            match conn.accept_bi().await {
                                Ok((send, recv)) => {
                                    let stream = P2pStream::from_server(conn.clone(), send, recv);
                                    let h = Arc::clone(&handler);
                                    let pid = peer_id.clone();
                                    let _ = std::thread::Builder::new()
                                        .name("rzy-p2p-conn".to_string())
                                        .spawn(move || {
                                            h(stream, pid);
                                        });
                                }
                                Err(_) => break,
                            }
                        }
                    });
                }
            });
        }

        Ok(Self {
            node_id,
            endpoint,
            stop_tx,
        })
    }

    pub fn node_id(&self) -> &str {
        &self.node_id
    }

    pub fn local_addrs(&self) -> Vec<SocketAddr> {
        self.endpoint.addr().ip_addrs().copied().collect()
    }

    pub fn relay_url(&self) -> Option<String> {
        self.endpoint
            .addr()
            .relay_urls()
            .next()
            .map(|u| u.to_string())
    }

    pub fn stop(&self) {
        let _ = self.stop_tx.send(true);
        let ep = self.endpoint.clone();
        let _ = shared_runtime().block_on(async move {
            let _ = tokio::time::timeout(SERVER_CLOSE_TIMEOUT, ep.close()).await;
        });
    }
}

impl Drop for P2pServerHandle {
    fn drop(&mut self) {
        let _ = self.stop_tx.send(true);
        if !self.endpoint.is_closed() {
            let ep = self.endpoint.clone();
            shared_runtime().spawn(async move {
                let _ = tokio::time::timeout(SERVER_CLOSE_TIMEOUT, ep.close()).await;
            });
        }
    }
}
