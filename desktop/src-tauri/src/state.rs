use std::fs;
use std::path::{Path, PathBuf};
use std::sync::atomic::AtomicBool;
use std::sync::{Arc, Mutex};

use rpr_core::link::{
    LinkConfig, LinkEvent, LinkServer, PairingInfo, TransferRecord, TrustedPeer,
    DEFAULT_LINK_PORT, DEFAULT_USB_REVERSE_PORT,
};
use rpr_core::share::ShareManager;
use serde::de::DeserializeOwned;
use serde::Serialize;
use tauri::{AppHandle, Emitter, Manager};

use crate::commands::share_commands;
use crate::models::{DesktopSettings, LinkStatusResponse, StartupAction};

pub struct AppState {
    pub app_handle: AppHandle,
    pub config_dir: PathBuf,
    pub link_server: Mutex<Option<LinkServer>>,
    pub link_config: Mutex<LinkConfig>,
    pub trusted_peers: Mutex<Vec<TrustedPeer>>,
    pub outgoing_transfers: Mutex<Vec<TransferRecord>>,
    pub settings: Mutex<DesktopSettings>,
    pub cancel_flag: Arc<AtomicBool>,
    pub startup_action: Mutex<Option<StartupAction>>,
    pub frontend_ready: AtomicBool,
    pub quitting: AtomicBool,
    pub start_minimized: AtomicBool,
    pub mirror_child: Mutex<Option<std::process::Child>>,
    pub shares: Arc<ShareManager>,
}

impl AppState {
    pub fn init(
        app_handle: AppHandle,
        startup_action: Option<StartupAction>,
        start_minimized: bool,
    ) -> Self {
        let config_dir = app_handle
            .path()
            .app_config_dir()
            .unwrap_or_else(|_| std::env::temp_dir().join("rustyzip-desktop"));
        let _ = fs::create_dir_all(&config_dir);

        let link_cfg_path = config_dir.join("link_config.json");
        let mut link_cfg: LinkConfig = load_json(&link_cfg_path);
        if link_cfg.device_name.trim().is_empty() || link_cfg.device_name == "RustyZip Device" {
            link_cfg.device_name = default_device_name();
        }
        if link_cfg.save_dir.trim().is_empty() {
            link_cfg.save_dir = default_save_dir(&app_handle);
        }

        let trusted_peers: Vec<TrustedPeer> = load_json(&config_dir.join("trusted_peers.json"));
        let settings_path = config_dir.join("desktop_settings.json");
        let mut settings: DesktopSettings = load_json(&settings_path);
        if !settings.p2p_migrated_v3 {
            if !link_cfg.allow_p2p {
                link_cfg.allow_p2p = true;
                save_json(&link_cfg_path, &link_cfg);
            }
            settings.p2p_migrated_v3 = true;
            save_json(&settings_path, &settings);
        }

        let shares = Arc::new(ShareManager::new(Arc::new(share_commands::tailscale_command)));
        rpr_core::share::allow_phone_links(shares.clone());

        Self {
            app_handle,
            config_dir,
            link_server: Mutex::new(None),
            link_config: Mutex::new(link_cfg),
            trusted_peers: Mutex::new(trusted_peers),
            outgoing_transfers: Mutex::new(Vec::new()),
            settings: Mutex::new(settings),
            cancel_flag: Arc::new(AtomicBool::new(false)),
            startup_action: Mutex::new(startup_action),
            frontend_ready: AtomicBool::new(false),
            quitting: AtomicBool::new(false),
            start_minimized: AtomicBool::new(start_minimized),
            mirror_child: Mutex::new(None),
            shares,
        }
    }

    pub fn is_mirror_running_internal(&self) -> bool {
        let mut guard = self.mirror_child.lock().unwrap();
        if let Some(child) = guard.as_mut() {
            match child.try_wait() {
                Ok(Some(_)) => {
                    *guard = None;
                    false
                }
                Ok(None) => true,
                Err(_) => {
                    *guard = None;
                    false
                }
            }
        } else {
            false
        }
    }

    pub fn stop_mirror_internal(&self) -> bool {
        let mut guard = self.mirror_child.lock().unwrap();
        if let Some(mut child) = guard.take() {
            let _ = child.kill();
            let _ = child.wait();
            true
        } else {
            false
        }
    }

    pub fn take_startup_action(&self) -> Option<StartupAction> {
        let mut guard = self.startup_action.lock().unwrap();
        self.frontend_ready
            .store(true, std::sync::atomic::Ordering::SeqCst);
        guard.take()
    }

    pub fn push_instance_action(&self, incoming: StartupAction) {
        let mut guard = self.startup_action.lock().unwrap();
        if self.frontend_ready.load(std::sync::atomic::Ordering::SeqCst) {
            drop(guard);
            let _ = self.app_handle.emit("single-instance-action", &incoming);
            return;
        }
        match guard.as_mut() {
            Some(existing) if existing.action == incoming.action => {
                for p in incoming.paths {
                    if !existing.paths.iter().any(|e| e.eq_ignore_ascii_case(&p)) {
                        existing.paths.push(p);
                    }
                }
            }
            _ => {
                *guard = Some(incoming);
            }
        }
    }

    pub fn save_link_config(&self, cfg: &LinkConfig) {
        save_json(&self.config_dir.join("link_config.json"), cfg);
    }

    pub fn save_trusted_peers(&self, peers: &[TrustedPeer]) {
        save_json(&self.config_dir.join("trusted_peers.json"), peers);
    }

    pub fn save_settings(&self, settings: &DesktopSettings) {
        save_json(&self.config_dir.join("desktop_settings.json"), settings);
    }

    pub fn upsert_trusted_peer(&self, peer: TrustedPeer) {
        let mut guard = self.trusted_peers.lock().unwrap();
        if let Some(existing) = guard.iter_mut().find(|p| p.device_id == peer.device_id) {
            *existing = peer;
        } else {
            guard.push(peer);
        }
        self.save_trusted_peers(&guard);
    }

    pub fn remove_trusted_peer(&self, device_id: &str) {
        let mut guard = self.trusted_peers.lock().unwrap();
        guard.retain(|p| p.device_id != device_id);
        self.save_trusted_peers(&guard);
    }

    pub fn record_outgoing_transfers(&self, records: Vec<TransferRecord>) {
        let mut guard = self.outgoing_transfers.lock().unwrap();
        guard.extend(records);
        if guard.len() > 200 {
            let overflow = guard.len() - 200;
            guard.drain(0..overflow);
        }
    }

    pub fn add_recent_archive(&self, archive_path: &str) {
        let mut guard = self.settings.lock().unwrap();
        guard.recent_archives.retain(|p| !p.eq_ignore_ascii_case(archive_path));
        guard.recent_archives.insert(0, archive_path.to_string());
        if guard.recent_archives.len() > 16 {
            guard.recent_archives.truncate(16);
        }
        self.save_settings(&guard);
    }

    pub fn start_link_server_internal(
        &self,
        override_cfg: Option<LinkConfig>,
    ) -> Result<LinkStatusResponse, String> {
        let mut cfg = match override_cfg {
            Some(c) => c,
            None => self.link_config.lock().unwrap().clone(),
        };
        if cfg.device_name.trim().is_empty() {
            cfg.device_name = default_device_name();
        }
        if cfg.save_dir.trim().is_empty() {
            cfg.save_dir = default_save_dir(&self.app_handle);
        }

        // Stop any existing server cleanly before starting a new one
        {
            let mut srv_guard = self.link_server.lock().unwrap();
            if let Some(old) = srv_guard.take() {
                old.stop();
            }
        }

        let app_for_ev = self.app_handle.clone();
        let cb: Arc<dyn Fn(LinkEvent) + Send + Sync> = Arc::new(move |evt| {
            if let LinkEvent::PeerPaired(ref peer) = evt {
                if let Some(st) = app_for_ev.try_state::<AppState>() {
                    st.upsert_trusted_peer(peer.clone());
                }
            }
            let _ = app_for_ev.emit("link-event", &evt);
        });

        let server = match LinkServer::start(cfg.clone(), DEFAULT_LINK_PORT, Some(cb.clone())) {
            Ok(s) => s,
            Err(_) => LinkServer::start(cfg.clone(), 0, Some(cb))
                .map_err(|e| format!("Failed to start LinkServer: {}", e))?,
        };

        let pairing = server.pairing_info();
        cfg.pin = pairing.pin.clone();
        cfg.secret_hex = pairing.secret_hex.clone();

        *self.link_config.lock().unwrap() = cfg.clone();
        self.save_link_config(&cfg);
        *self.link_server.lock().unwrap() = Some(server);

        let snap = self.link_status_snapshot();
        let _ = self.app_handle.emit("link-event", ());
        Ok(snap)
    }

    pub fn stop_link_server_internal(&self) -> LinkStatusResponse {
        let mut srv_guard = self.link_server.lock().unwrap();
        if let Some(srv) = srv_guard.take() {
            srv.stop();
        }
        drop(srv_guard);
        self.link_status_snapshot()
    }

    pub fn link_status_snapshot(&self) -> LinkStatusResponse {
        let cfg = self.link_config.lock().unwrap().clone();
        let persisted_peers = self.trusted_peers.lock().unwrap().clone();
        let outgoing = self.outgoing_transfers.lock().unwrap().clone();

        let srv_guard = self.link_server.lock().unwrap();
        if let Some(srv) = srv_guard.as_ref() {
            let snap = srv.status();
            let mut merged_peers = persisted_peers;
            for p in snap.trusted_peers {
                if let Some(existing) = merged_peers.iter_mut().find(|e| e.device_id == p.device_id) {
                    *existing = p;
                } else {
                    merged_peers.push(p);
                }
            }
            let mut transfers = snap.transfers;
            transfers.extend(outgoing);
            transfers.sort_by(|a, b| b.timestamp_ms.cmp(&a.timestamp_ms));
            transfers.truncate(200);

            LinkStatusResponse {
                running: snap.running,
                port: snap.port,
                config: cfg,
                pairing_info: snap.pairing_info,
                trusted_peers: merged_peers,
                transfers,
            }
        } else {
            let mut transfers = outgoing;
            transfers.sort_by(|a, b| b.timestamp_ms.cmp(&a.timestamp_ms));
            LinkStatusResponse {
                running: false,
                port: 0,
                pairing_info: PairingInfo {
                    version: 1,
                    device_id: String::new(),
                    device_name: cfg.device_name.clone(),
                    lan_addrs: rpr_core::link::get_local_lan_ips(),
                    usb_addr: format!("127.0.0.1:{}", DEFAULT_USB_REVERSE_PORT),
                    tailscale_ip: rpr_core::link::detect_tailscale_ip(),
                    port: DEFAULT_LINK_PORT,
                    pin: cfg.pin.clone(),
                    secret_hex: cfg.secret_hex.clone(),
                    p2p_enabled: cfg.allow_p2p,
                    p2p_node_id: String::new(),
                    p2p_relay_url: String::new(),
                },
                config: cfg,
                trusted_peers: persisted_peers,
                transfers,
            }
        }
    }
}

pub fn default_device_name() -> String {
    if let Some(host) = sysinfo::System::host_name() {
        let trimmed = host.trim();
        if !trimmed.is_empty() {
            return trimmed.to_string();
        }
    }
    std::env::var("COMPUTERNAME")
        .ok()
        .filter(|s| !s.trim().is_empty())
        .unwrap_or_else(|| "RustyZip PC".to_string())
}

pub fn default_save_dir(app: &AppHandle) -> String {
    let base = app
        .path()
        .download_dir()
        .ok()
        .or_else(|| {
            std::env::var_os("USERPROFILE").map(|p| PathBuf::from(p).join("Downloads"))
        })
        .unwrap_or_else(std::env::temp_dir);
    base.join("RustyZip").to_string_lossy().into_owned()
}

fn load_json<T: DeserializeOwned + Default>(path: &Path) -> T {
    fs::read_to_string(path)
        .ok()
        .and_then(|s| serde_json::from_str(&s).ok())
        .unwrap_or_default()
}

fn save_json<T: Serialize + ?Sized>(path: &Path, val: &T) {
    if let Some(parent) = path.parent() {
        let _ = fs::create_dir_all(parent);
    }
    if let Ok(json) = serde_json::to_string_pretty(val) {
        let _ = fs::write(path, json);
    }
}
