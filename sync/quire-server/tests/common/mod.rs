//! Test harness: a quire-server in-process on a temp dir, or an external one via `QUIRE_URL` +
//! `QUIRE_ADMIN_TOKEN` (e.g. the Docker container), with `QUIRE_WEB_URL` for the web UI if it lives elsewhere. Talks to it only over HTTP.
#![allow(dead_code)]

use quire_server::{AppState, Config, Shared};
use quire_sync_core::protocol::{SyncRequest, SyncResponse};
use quire_sync_core::sim::Transport;
use serde_json::Value;
use std::collections::HashMap;

pub const ADMIN: &str = "test-admin-token-0123456789";

pub struct Server {
    pub url: String,
    pub admin: String,
    /// `None` when testing an external server.
    pub state: Option<Shared>,
    _dir: Option<tempfile::TempDir>,
}

pub fn start() -> Server {
    let dir = tempfile::tempdir().unwrap();
    let state = AppState::open(Config { data: dir.path().into(), admin_token: Some(ADMIN.into()) }).unwrap();
    let listener = std::net::TcpListener::bind("127.0.0.1:0").unwrap();
    let url = format!("http://{}", listener.local_addr().unwrap());
    listener.set_nonblocking(true).unwrap();
    let s = state.clone();
    std::thread::spawn(move || {
        tokio::runtime::Runtime::new().unwrap().block_on(async move {
            let l = tokio::net::TcpListener::from_std(listener).unwrap();
            quire_server::serve(l, s, std::future::pending()).await.unwrap();
        })
    });
    Server { url, admin: ADMIN.into(), state: Some(state), _dir: Some(dir) }
}

/// `QUIRE_URL` if set, else an in-process server.
pub fn start_or_external() -> Server {
    match std::env::var("QUIRE_URL") {
        Ok(url) => Server { url: url.trim_end_matches('/').into(), admin: std::env::var("QUIRE_ADMIN_TOKEN").expect("QUIRE_ADMIN_TOKEN"), state: None, _dir: None },
        Err(_) => start(),
    }
}

fn agent() -> ureq::Agent {
    ureq::AgentBuilder::new().redirects(0).build()
}

/// Send a request; returns (status, body as JSON or as a string).
pub fn call(method: &str, url: &str, token: Option<&str>, body: Option<&Value>) -> (u16, Value) {
    let mut r = agent().request(method, url);
    if let Some(t) = token {
        r = r.set("Authorization", &format!("Bearer {t}"));
    }
    let res = match body {
        Some(b) => r.send_json(b.clone()),
        None => r.call(),
    };
    let res = match res {
        Ok(r) | Err(ureq::Error::Status(_, r)) => r,
        Err(e) => panic!("{method} {url}: {e}"),
    };
    let status = res.status();
    let text = res.into_string().unwrap_or_default();
    (status, serde_json::from_str(&text).unwrap_or(Value::String(text)))
}

pub fn bytes(method: &str, url: &str, token: &str, body: &[u8], headers: &[(&str, &str)]) -> (u16, Vec<u8>, HashMap<String, String>) {
    let mut r = agent().request(method, url).set("Authorization", &format!("Bearer {token}"));
    for (k, v) in headers {
        r = r.set(k, v);
    }
    let res = match if method == "GET" { r.call() } else { r.send_bytes(body) } {
        Ok(r) | Err(ureq::Error::Status(_, r)) => r,
        Err(e) => panic!("{method} {url}: {e}"),
    };
    let hs = res.headers_names().into_iter().map(|h| (h.clone(), res.header(&h).unwrap_or_default().to_string())).collect();
    let status = res.status();
    let mut out = vec![];
    std::io::Read::read_to_end(&mut res.into_reader(), &mut out).unwrap();
    (status, out, hs)
}

impl Server {
    /// The web UI's base: `QUIRE_WEB_URL` when the public host puts the web UI behind Cloudflare Access.
    fn web(&self) -> String {
        std::env::var("QUIRE_WEB_URL").map_or_else(|_| self.url.clone(), |u| u.trim_end_matches('/').into())
    }

    /// Sign in to the web UI; returns the session cookie.
    pub fn login(&self) -> String {
        let res = agent().post(&format!("{}/login", self.web())).send_form(&[("token", &self.admin)]).unwrap();
        assert_eq!(res.status(), 303);
        res.header("set-cookie").unwrap().split(';').next().unwrap().to_string()
    }

    /// Get a pairing code from the web UI, as a person would.
    pub fn pairing_code(&self) -> String {
        let html = agent().post(&format!("{}/pairing-codes", self.web())).set("Cookie", &self.login()).call().unwrap().into_string().unwrap();
        let at = html.find(r#"class="code">"#).expect("code on page") + 13;
        html[at..at + 9].to_string()
    }

    /// Pair a Device: `(device_id, token)`.
    pub fn pair(&self, name: &str) -> (String, String) {
        let (st, v) = call("POST", &format!("{}/api/v1/pair", self.url), None, Some(&serde_json::json!({"code": self.pairing_code(), "device_name": name, "kind": "desktop"})));
        assert_eq!(st, 200, "{v}");
        (v["device_id"].as_str().unwrap().into(), v["token"].as_str().unwrap().into())
    }

    pub fn sync(&self, token: &str, req: &SyncRequest) -> Result<SyncResponse, String> {
        let (st, v) = call("POST", &format!("{}/api/v1/sync", self.url), Some(token), Some(&serde_json::to_value(req).unwrap()));
        if st != 200 {
            return Err(format!("sync: HTTP {st} {v}"));
        }
        serde_json::from_value(v).map_err(|e| e.to_string())
    }

    /// Upload a file in chunks; returns the Book ID.
    pub fn upload(&self, token: &str, data: &[u8], title: &str) -> String {
        let sha = quire_server::sha256_hex(data);
        let (st, v) = call("POST", &format!("{}/api/v1/uploads", self.url), Some(token), Some(&serde_json::json!({"sha256": sha, "size": data.len(), "metadata": {"title": title}})));
        assert_eq!(st, 200, "{v}");
        if let Some(b) = v["book_id"].as_str() {
            return b.into();
        }
        let id = v["upload_id"].as_str().unwrap().to_string();
        let cs = v["chunk_size"].as_u64().unwrap() as usize;
        for (n, c) in data.chunks(cs).enumerate() {
            let (st, _, _) = bytes("PUT", &format!("{}/api/v1/uploads/{id}/chunks/{n}", self.url), token, c, &[]);
            assert_eq!(st, 204);
        }
        let (st, v) = call("POST", &format!("{}/api/v1/uploads/{id}/complete", self.url), Some(token), None);
        assert_eq!(st, 200, "{v}");
        v["book_id"].as_str().unwrap().into()
    }
}

/// The convergence simulator's transport over real HTTP.
pub struct Http<'a> {
    pub server: &'a Server,
    pub tokens: HashMap<String, String>,
}

impl Transport for Http<'_> {
    fn sync(&mut self, device: &str, _t: u64, req: &SyncRequest) -> Result<SyncResponse, String> {
        self.server.sync(&self.tokens[device], req)
    }
}

/// A tiny file that sniffs as a PDF (unique per `tag`).
pub fn pdf(tag: &str, pad: usize) -> Vec<u8> {
    let mut b = format!("%PDF-1.7\n% {tag}\n").into_bytes();
    b.resize(b.len() + pad, b'\n');
    b
}
