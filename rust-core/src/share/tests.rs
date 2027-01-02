use super::*;
use std::io::Write;
use std::net::TcpStream;
use std::path::Path;

struct TestDir(PathBuf);

impl TestDir {
    fn new() -> Self {
        let dir = std::env::temp_dir().join(format!("rzy-share-{}", random_token().unwrap()));
        std::fs::create_dir_all(&dir).unwrap();
        Self(dir)
    }

    fn file(&self, name: &str, data: &[u8]) -> String {
        let path = self.0.join(name);
        std::fs::write(&path, data).unwrap();
        path.to_string_lossy().into_owned()
    }
}

impl Drop for TestDir {
    fn drop(&mut self) {
        let _ = std::fs::remove_dir_all(&self.0);
    }
}

fn share(paths: Vec<String>, password: Option<&str>) -> Arc<Share> {
    Arc::new(Share {
        token: random_token().unwrap(),
        files: resolve_files(&paths).unwrap(),
        expires_at_ms: now_ms() + 60_000,
        password: password.map(|p| SharePassword::new(p).unwrap()),
        stopped: AtomicBool::new(false),
        active: AtomicU32::new(0),
        completed: AtomicU32::new(0),
        bytes_sent: AtomicU64::new(0),
    })
}

fn serve(shares: &[&Arc<Share>]) -> (u16, ShareMap) {
    let map = ShareMap::default();
    for s in shares {
        map.lock().unwrap().insert(s.token.clone(), (*s).clone());
    }
    (start_server(map.clone()).unwrap(), map)
}

fn connect(port: u16, method: &str, path: &str, extra: &str, body: &str) -> TcpStream {
    let mut stream = TcpStream::connect(("127.0.0.1", port)).unwrap();
    stream
        .set_read_timeout(Some(Duration::from_secs(10)))
        .unwrap();
    write!(
        stream,
        "{method} {path} HTTP/1.1\r\nHost: x\r\nConnection: close\r\nContent-Length: {}\r\n{extra}\r\n{body}",
        body.len()
    )
    .unwrap();
    stream
}

/// Returns (status, lower-cased head, body).
fn request(port: u16, method: &str, path: &str, extra: &str, body: &str) -> (u16, String, Vec<u8>) {
    let mut raw = Vec::new();
    let _ = connect(port, method, path, extra, body).read_to_end(&mut raw);
    let split = raw.windows(4).position(|w| w == b"\r\n\r\n").unwrap();
    let head = String::from_utf8_lossy(&raw[..split]).into_owned();
    let status = head.split(' ').nth(1).unwrap().parse().unwrap();
    (status, head, raw[split + 4..].to_vec())
}

fn get_path(port: u16, path: &str, extra: &str) -> (u16, String, Vec<u8>) {
    request(port, "GET", path, extra, "")
}

#[test]
fn downloads_and_resumes() {
    let dir = TestDir::new();
    let data: Vec<u8> = (0..1_000_000u32).map(|i| (i % 251) as u8).collect();
    let s = share(vec![dir.file("film é.bin", &data)], None);
    let (port, _) = serve(&[&s]);
    let url = format!("/s/{}/f/0", s.token);

    let (status, head, body) = get_path(port, &url, "");
    assert_eq!((status, body == data), (200, true));
    assert!(head.contains("filename*=UTF-8''film%20%C3%A9.bin"));
    assert_eq!(s.completed.load(Ordering::SeqCst), 1);
    let etag = head
        .lines()
        .find_map(|l| l.strip_prefix("etag: "))
        .unwrap()
        .to_string();

    let resume = format!("Range: bytes=400000-\r\nIf-Range: {etag}\r\n");
    let (status, head, body) = get_path(port, &url, &resume);
    assert_eq!((status, body == data[400_000..]), (206, true));
    assert!(head.contains("content-range: bytes 400000-999999/1000000"));

    // A file that changed since the first part must be sent again in full.
    let stale = "Range: bytes=400000-\r\nIf-Range: \"old\"\r\n";
    assert_eq!(get_path(port, &url, stale).0, 200);
    assert_eq!(get_path(port, &url, "Range: bytes=1000000-\r\n").0, 416);

    let before = s.completed.load(Ordering::SeqCst);
    let (status, head, body) = request(port, "HEAD", &url, "", "");
    assert_eq!((status, body.len()), (200, 0));
    assert!(head.contains("content-length: 1000000"));
    assert_eq!(s.completed.load(Ordering::SeqCst), before);
}

#[test]
fn only_picked_files_are_reachable() {
    let dir = TestDir::new();
    dir.file("secret.txt", b"CLASSIFIED");
    let s = share(vec![dir.file("ok.txt", b"ok")], None);
    let (port, _) = serve(&[&s]);
    let t = &s.token;
    for path in [
        "/".to_string(),
        "/s/".to_string(),
        "/s/0000".to_string(),
        format!("/s/{t}/f/1"),
        format!("/s/{t}/f/../../secret.txt"),
        format!("/s/{t}/f/..%2Fsecret.txt"),
        format!("/s/{t}/f/secret.txt"),
    ] {
        let (status, _, body) = get_path(port, &path, "");
        assert_eq!(status, 404, "{path}");
        assert!(!body.windows(10).any(|w| w == b"CLASSIFIED"), "{path} leaked");
    }
    assert!(resolve_files(&[dir.0.to_string_lossy().into_owned()]).is_err());
}

#[test]
fn password_is_required_and_throttled() {
    let dir = TestDir::new();
    let s = share(vec![dir.file("rahasia.txt", b"isi")], Some("kopi123"));
    let (port, _) = serve(&[&s]);
    let page = format!("/s/{}", s.token);
    let file = format!("{page}/f/0");
    let unlock = format!("{page}/unlock");
    let form = "Content-Type: application/x-www-form-urlencoded\r\n";

    assert_eq!(get_path(port, &file, "").0, 401);
    let (_, _, body) = get_path(port, &page, "");
    assert!(!String::from_utf8_lossy(&body).contains("rahasia.txt"));

    let (status, head, _) = request(port, "POST", &unlock, form, "password=kopi123");
    assert_eq!(status, 303);
    let cookie = head
        .lines()
        .find_map(|l| l.strip_prefix("set-cookie: "))
        .and_then(|c| c.split(';').next())
        .unwrap();
    let (status, _, body) = get_path(port, &file, &format!("Cookie: a=b; {cookie}\r\n"));
    assert_eq!((status, body.as_slice()), (200, b"isi".as_slice()));

    for _ in 1..MAX_PASSWORD_FAILURES {
        assert_eq!(request(port, "POST", &unlock, form, "password=x").0, 401);
    }
    assert_eq!(request(port, "POST", &unlock, form, "password=x").0, 429);
    // Even the right password waits out the lock.
    assert_eq!(
        request(port, "POST", &unlock, form, "password=kopi123").0,
        429
    );
}

#[test]
fn stop_cuts_a_running_download_but_expiry_does_not() {
    let dir = TestDir::new();
    let path = dir.0.join("big.bin");
    let size = 64 * 1024 * 1024;
    std::fs::File::create(&path).unwrap().set_len(size).unwrap();
    let path = path.to_string_lossy().into_owned();

    for stop in [true, false] {
        let mut s = share(vec![path.clone()], None);
        Arc::get_mut(&mut s).unwrap().expires_at_ms = now_ms() + 700;
        let (port, _) = serve(&[&s]);
        let url = format!("/s/{}/f/0", s.token);
        let mut stream = connect(port, "GET", &url, "", "");
        let mut first = [0u8; 1024];
        stream.read_exact(&mut first).unwrap();
        if stop {
            s.stopped.store(true, Ordering::SeqCst);
            assert!(s.is_finished());
        } else {
            std::thread::sleep(Duration::from_millis(900));
            assert!(!s.is_finished());
        }
        assert_eq!(get_path(port, &url, "").0, 404);
        let mut rest = Vec::new();
        let _ = stream.read_to_end(&mut rest);
        assert_eq!(rest.len() as u64 > size - 1024, !stop);
    }
}

#[test]
fn page_escapes_file_names() {
    let s = Share {
        files: vec![SharedFile {
            path: PathBuf::new(),
            name: "<img src=x>&\"'.zip".to_string(),
            size: 10 * 1024 * 1024 * 1024,
        }],
        ..Arc::into_inner(share(vec![TestDir::new().file("a", b"")], None)).unwrap()
    };
    let html = files_page(Lang::Id, &s);
    assert!(!html.contains("<img"));
    assert!(html.contains("&lt;img src=x&gt;&amp;&quot;&#39;.zip"));
    assert!(html.contains("10.0 GB"));
    assert_eq!(
        content_disposition("a\"\r\n.zip"),
        "attachment; filename=\"a___.zip\"; filename*=UTF-8''a%22%0D%0A.zip"
    );
}

#[test]
fn range_parsing() {
    let partial = |start, end| RangeSpec::Partial { start, end };
    for (value, size, expected) in [
        (None, 10, RangeSpec::Full),
        (Some("bytes=2-4"), 10, partial(2, 4)),
        (Some("bytes=2-99"), 10, partial(2, 9)),
        (Some("bytes=-3"), 10, partial(7, 9)),
        (Some("bytes=-99"), 10, partial(0, 9)),
        (Some("bytes=-0"), 10, RangeSpec::Unsatisfiable),
        (Some("bytes=10-"), 10, RangeSpec::Unsatisfiable),
        (Some("bytes=0-"), 0, RangeSpec::Unsatisfiable),
        (Some("bytes=4-2"), 10, RangeSpec::Full),
        (Some("bytes=0-1,4-5"), 10, RangeSpec::Full),
        (Some("items=0-1"), 10, RangeSpec::Full),
    ] {
        assert_eq!(parse_range(value, size), expected, "{value:?}");
    }
}

#[test]
fn funnel_output_and_ports() {
    let mut out = FunnelOutput::default();
    let setup = "         https://login.tailscale.com/f/funnel?node=abc123";
    assert_eq!(out.feed("Funnel is not enabled on your tailnet."), None);
    assert_eq!(
        out.feed(setup),
        Some(FunnelEvent::NeedsSetup(setup.trim().to_string()))
    );
    assert_eq!(out.feed("https://x.com/?a=1&calc"), None);
    assert_eq!(out.feed("Success."), Some(FunnelEvent::Starting));
    assert_eq!(out.feed("Available on the internet:"), None);
    assert_eq!(
        out.feed("https://pc.tail1.ts.net:8443/"),
        Some(FunnelEvent::Online("https://pc.tail1.ts.net:8443".into()))
    );
    assert_eq!(out.feed("|-- proxy http://127.0.0.1:5000"), None);

    assert_eq!(pick_funnel_port("{}"), Some(443));
    assert_eq!(pick_funnel_port("not json"), Some(443));
    let busy = r#"{"TCP":{"443":{"HTTPS":true}},"Foreground":{"s":{"TCP":{"8443":{}}}}}"#;
    assert_eq!(pick_funnel_port(busy), Some(10000));
}

/// A stand-in for the Tailscale CLI that goes online at once and writes its pid to `pid`.
#[cfg(unix)]
fn fake_tailscale(dir: &TestDir) -> TunnelCommandFactory {
    let script = dir.file(
        "fake.sh",
        b"[ \"$1\" = serve ] && { echo '{}'; exit 0; }\n\
          echo $$ > \"$(dirname \"$0\")/pid\"\necho 'Available on the internet:'\n\
          echo\necho 'https://pc.tail1.ts.net/'\nexec sleep 60\n",
    );
    Arc::new(move || {
        let mut cmd = Command::new("sh");
        cmd.arg(&script);
        Ok(cmd)
    })
}

#[cfg(unix)]
#[test]
fn manager_runs_and_stops_the_tunnel() {
    let dir = TestDir::new();
    let manager = ShareManager::new(fake_tailscale(&dir));
    let request = |password: Option<&str>| CreateShareRequest {
        paths: vec![dir.file("a.txt", b"a")],
        expires_in_secs: 3600,
        password: password.map(str::to_string),
    };
    assert!(manager.create(request(Some("abc"))).is_err());
    assert_eq!(manager.status().tunnel, TunnelState::Off);

    let id = manager.create(request(None)).unwrap().id;
    let wait = |done: &dyn Fn() -> bool| {
        let end = Instant::now() + Duration::from_secs(10);
        while !done() {
            assert!(Instant::now() < end, "timed out: {:?}", manager.status());
            std::thread::sleep(Duration::from_millis(20));
        }
    };
    let online = || matches!(manager.status().tunnel, TunnelState::Online { .. });
    wait(&online);
    assert_eq!(
        manager.status().shares[0].url.as_deref(),
        Some(format!("https://pc.tail1.ts.net/s/{id}").as_str())
    );
    let pid = std::fs::read_to_string(dir.0.join("pid")).unwrap();
    let alive = || Path::new("/proc").join(pid.trim()).exists();
    assert!(alive());

    manager.stop(&id);
    assert!(manager.status().shares.is_empty());
    assert_eq!(manager.status().tunnel, TunnelState::Off);
    assert!(!alive());
}

#[cfg(unix)]
#[test]
fn a_failed_tunnel_reports_why() {
    let dir = TestDir::new();
    let manager = ShareManager::new(Arc::new(|| {
        let mut cmd = Command::new("sh");
        cmd.args(["-c", "echo 'Tailscale is stopped.' >&2; exit 1"]);
        Ok(cmd)
    }));
    manager
        .create(CreateShareRequest {
            paths: vec![dir.file("a.txt", b"a")],
            expires_in_secs: 3600,
            password: None,
        })
        .unwrap();
    std::thread::sleep(MONITOR_INTERVAL * 2);
    assert_eq!(
        manager.status().tunnel,
        TunnelState::Error {
            message: "Tailscale is stopped.".to_string()
        }
    );
}

/// A paired phone asks over the encrypted link, as the Android app does.
#[cfg(unix)]
#[test]
fn a_phone_can_create_links() {
    use crate::link::{remote_create_share_link, LinkConfig, LinkServer};

    let dir = TestDir::new();
    let private = TestDir::new();
    let uploaded = dir.file("from-phone.txt", b"hello");
    let outside = private.file("private.txt", b"secret");

    let manager = Arc::new(ShareManager::new(fake_tailscale(&dir)));
    allow_phone_links(manager.clone());
    let mut config = LinkConfig {
        save_dir: dir.0.to_string_lossy().into_owned(),
        allow_full_browse: false,
        allow_p2p: false,
        ..LinkConfig::default()
    };
    let server = LinkServer::start(config.clone(), 0, None).unwrap();
    let addr = format!("127.0.0.1:{}", server.local_port());
    let secret = server.pairing_info().secret_hex;
    let ask = |path: &str, password| {
        remote_create_share_link(&addr, &secret, &[path.to_string()], 3600, password)
    };

    assert!(ask(&outside, None).unwrap_err().to_string().contains("Akses ditolak"));
    assert!(ask(&dir.0.to_string_lossy(), None).is_err());
    assert!(ask(&uploaded, Some("abc")).is_err());
    assert!(manager.status().shares.is_empty());

    let url = ask(&uploaded, Some("rahasia")).unwrap();
    let share = manager.status().shares.remove(0);
    assert_eq!(share.url.as_deref(), Some(url.as_str()));
    assert_eq!(share.files[0].name, "from-phone.txt");
    assert!(share.has_password);

    config.allow_full_browse = true;
    server.update_config(config);
    ask(&outside, None).unwrap();
    assert_eq!(manager.status().shares.len(), 2);
    manager.stop_all();
}
