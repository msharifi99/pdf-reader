//! HTTP API v1 client (blocking, on the sync threads) and the Device token's home in the OS keychain.

use std::io::{Read, Write};
use std::path::Path;
use std::sync::atomic::{AtomicBool, Ordering};
use std::time::Duration;

use quire_sync_core::protocol::{ApiError, PairRequest, PairResponse, SyncRequest, SyncResponse, UploadDone, UploadStart, UploadStarted};

/// Why a call failed.
#[derive(Debug, Clone)]
pub enum NetError {
    /// No connection (DNS, refused, timeout, TLS): the Device is offline as far as sync goes.
    Offline(String),
    /// The token was revoked (or never valid).
    Unauthorized,
    /// The server answered with an error.
    Server(u16, String),
    Cancelled,
}

impl std::fmt::Display for NetError {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        match self {
            NetError::Offline(m) => write!(f, "Can't reach the server ({m})."),
            NetError::Unauthorized => write!(f, "This Device was revoked on the server."),
            NetError::Server(s, m) => write!(f, "The server said {m} ({s})."),
            NetError::Cancelled => write!(f, "Cancelled."),
        }
    }
}

pub type NetRes<T> = Result<T, NetError>;

fn agent(read_timeout: Duration) -> ureq::Agent {
    ureq::AgentBuilder::new().timeout_connect(Duration::from_secs(8)).timeout_read(read_timeout).timeout_write(Duration::from_secs(120)).build()
}

fn map_err(e: ureq::Error) -> NetError {
    match e {
        ureq::Error::Status(401, _) => NetError::Unauthorized,
        ureq::Error::Status(code, r) => {
            let msg = r.into_json::<ApiError>().ok().map(|e| e.message.unwrap_or(e.error)).unwrap_or_else(|| "an error".into());
            NetError::Server(code, msg)
        }
        ureq::Error::Transport(t) => NetError::Offline(t.to_string()),
    }
}

/// True when `base/healthz` answers quickly (used to prefer the LAN hostname).
pub fn reachable(base: &str) -> bool {
    agent(Duration::from_millis(1500))
        .get(&format!("{base}/healthz"))
        .timeout(Duration::from_millis(1500))
        .call()
        .is_ok_and(|r| r.status() == 200)
}

pub fn pair(base: &str, code: &str, device_name: &str) -> NetRes<PairResponse> {
    agent(Duration::from_secs(30))
        .post(&format!("{base}/api/v1/pair"))
        .send_json(PairRequest { code: code.into(), device_name: device_name.into(), kind: "desktop".into() })
        .map_err(map_err)?
        .into_json()
        .map_err(|e| NetError::Offline(e.to_string()))
}

#[derive(Clone)]
pub struct Client {
    pub base: String,
    token: String,
    agent: ureq::Agent,
}

impl Client {
    pub fn new(base: &str, token: &str) -> Client {
        Client { base: base.trim_end_matches('/').to_string(), token: token.to_string(), agent: agent(Duration::from_secs(60)) }
    }

    fn auth(&self) -> String {
        format!("Bearer {}", self.token)
    }

    pub fn sync(&self, req: &SyncRequest) -> NetRes<SyncResponse> {
        self.agent
            .post(&format!("{}/api/v1/sync", self.base))
            .set("Authorization", &self.auth())
            .send_json(req)
            .map_err(map_err)?
            .into_json()
            .map_err(|e| NetError::Offline(e.to_string()))
    }

    pub fn upload_start(&self, req: &UploadStart) -> NetRes<UploadStarted> {
        self.agent
            .post(&format!("{}/api/v1/uploads", self.base))
            .set("Authorization", &self.auth())
            .send_json(req)
            .map_err(map_err)?
            .into_json()
            .map_err(|e| NetError::Offline(e.to_string()))
    }

    pub fn upload_chunk(&self, upload: &str, n: u64, bytes: &[u8]) -> NetRes<()> {
        self.agent
            .put(&format!("{}/api/v1/uploads/{upload}/chunks/{n}", self.base))
            .set("Authorization", &self.auth())
            .set("Content-Type", "application/octet-stream")
            .send_bytes(bytes)
            .map_err(map_err)?;
        Ok(())
    }

    pub fn upload_complete(&self, upload: &str) -> NetRes<UploadDone> {
        self.agent
            .post(&format!("{}/api/v1/uploads/{upload}/complete", self.base))
            .set("Authorization", &self.auth())
            .call()
            .map_err(map_err)?
            .into_json()
            .map_err(|e| NetError::Offline(e.to_string()))
    }

    /// Tell the server which Synced Books this Device holds a Download of (story 3).
    pub fn put_downloads(&self, book_ids: &[String]) -> NetRes<()> {
        self.agent
            .put(&format!("{}/api/v1/downloads", self.base))
            .set("Authorization", &self.auth())
            .send_json(serde_json::json!({ "book_ids": book_ids }))
            .map_err(map_err)?;
        Ok(())
    }

    /// Download a book into `part`, resuming from its current length (`Range`). `progress(done, total)`.
    pub fn download(&self, book_id: &str, part: &Path, cancel: &AtomicBool, progress: &mut dyn FnMut(u64, u64)) -> NetRes<()> {
        let have = std::fs::metadata(part).map(|m| m.len()).unwrap_or(0);
        let mut req = self.agent.get(&format!("{}/api/v1/books/{book_id}/file", self.base)).set("Authorization", &self.auth());
        if have > 0 {
            req = req.set("Range", &format!("bytes={have}-"));
        }
        let res = req.call().map_err(map_err)?;
        let resumed = res.status() == 206;
        let len: u64 = res.header("Content-Length").and_then(|v| v.parse().ok()).unwrap_or(0);
        let total = if resumed { have + len } else { len };
        let mut f = std::fs::OpenOptions::new().create(true).write(true).append(resumed).truncate(!resumed).open(part).map_err(|e| NetError::Offline(e.to_string()))?;
        let mut done = if resumed { have } else { 0 };
        let mut r = res.into_reader();
        let mut buf = vec![0u8; 256 * 1024];
        loop {
            if cancel.load(Ordering::Relaxed) {
                return Err(NetError::Cancelled);
            }
            let n = r.read(&mut buf).map_err(|e| NetError::Offline(e.to_string()))?;
            if n == 0 {
                break;
            }
            f.write_all(&buf[..n]).map_err(|e| NetError::Offline(e.to_string()))?;
            done += n as u64;
            progress(done, total);
        }
        f.sync_all().map_err(|e| NetError::Offline(e.to_string()))?;
        if total > 0 && done != total {
            return Err(NetError::Offline("the download was cut short".into()));
        }
        Ok(())
    }

    pub fn cover(&self, book_id: &str, rev: i64) -> NetRes<Vec<u8>> {
        let res = self.agent.get(&format!("{}/api/v1/books/{book_id}/cover?rev={rev}", self.base)).set("Authorization", &self.auth()).call().map_err(map_err)?;
        let mut out = vec![];
        res.into_reader().take(16 * 1024 * 1024).read_to_end(&mut out).map_err(|e| NetError::Offline(e.to_string()))?;
        Ok(out)
    }

    pub fn put_cover(&self, book_id: &str, bytes: &[u8]) -> NetRes<()> {
        self.agent
            .put(&format!("{}/api/v1/books/{book_id}/cover", self.base))
            .set("Authorization", &self.auth())
            .send_bytes(bytes)
            .map_err(map_err)?;
        Ok(())
    }

    /// Block on `GET /api/v1/events`, calling `on_change` for every `changed` event, until the stream ends or
    /// `stop` is set. The server sends a heartbeat every 30 s, so a 75 s read timeout spots a dead connection.
    pub fn events(&self, stop: &AtomicBool, on_change: &mut dyn FnMut()) -> NetRes<()> {
        use std::io::BufRead;
        let res = agent(Duration::from_secs(75))
            .get(&format!("{}/api/v1/events", self.base))
            .set("Authorization", &self.auth())
            .set("Accept", "text/event-stream")
            .call()
            .map_err(map_err)?;
        for line in std::io::BufReader::new(res.into_reader()).lines() {
            if stop.load(Ordering::Relaxed) {
                return Ok(());
            }
            let line = line.map_err(|e| NetError::Offline(e.to_string()))?;
            if line == "event: changed" {
                on_change();
            }
        }
        Ok(())
    }
}

// ---- token storage --------------------------------------------------------------------------------

#[cfg_attr(target_os = "android", allow(dead_code))]
const SERVICE: &str = "app.quire.reader.sync";

/// The Device token lives in the OS keychain (Windows Credential Manager, Secret Service on Linux), never in the
/// database. `QUIRE_SYNC_TOKEN_FILE=1` keeps it in a file in the data folder instead (tests, headless runs); Android has
/// no keyring, so there it is always that file, in the app-private data dir.
pub struct Tokens {
    file: Option<std::path::PathBuf>,
}

#[cfg(not(target_os = "android"))]
mod keychain {
    pub fn get(device: &str) -> Option<String> {
        keyring::Entry::new(super::SERVICE, device).ok()?.get_password().ok()
    }
    pub fn set(device: &str, token: &str) -> Result<(), String> {
        keyring::Entry::new(super::SERVICE, device).and_then(|e| e.set_password(token)).map_err(|e| e.to_string())
    }
    pub fn delete(device: &str) {
        if let Ok(e) = keyring::Entry::new(super::SERVICE, device) {
            let _ = e.delete_credential();
        }
    }
}

#[cfg(target_os = "android")]
mod keychain {
    pub fn get(_: &str) -> Option<String> {
        None
    }
    pub fn set(_: &str, _: &str) -> Result<(), String> {
        Err("no keychain on Android".into())
    }
    pub fn delete(_: &str) {}
}

impl Tokens {
    pub fn new(data_dir: &Path) -> Tokens {
        let file = cfg!(target_os = "android") || std::env::var_os("QUIRE_SYNC_TOKEN_FILE").is_some();
        Tokens { file: file.then(|| data_dir.join("sync-token")) }
    }

    pub fn get(&self, device: &str) -> Option<String> {
        match &self.file {
            Some(f) => std::fs::read_to_string(f).ok().filter(|t| !t.is_empty()),
            None => keychain::get(device),
        }
    }

    pub fn set(&self, device: &str, token: &str) -> Result<(), String> {
        match &self.file {
            Some(f) => std::fs::write(f, token).map_err(|e| e.to_string()),
            None => keychain::set(device, token),
        }
    }

    pub fn delete(&self, device: &str) {
        match &self.file {
            Some(f) => {
                let _ = std::fs::remove_file(f);
            }
            None => keychain::delete(device),
        }
    }
}
