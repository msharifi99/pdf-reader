//! Quire Server: the Remote Library hub (docs/sync/PRD.md). HTTP API v1, content-addressed file store,
//! pairing and Device tokens, and a minimal web UI.

pub mod api;
pub mod db;
pub mod files;
pub mod library;
pub mod sniff;
pub mod web;

use axum::extract::{DefaultBodyLimit, FromRequestParts};
use axum::http::{header, request::Parts, StatusCode};
use axum::response::{IntoResponse, Response};
use axum::routing::{get, post, put};
use axum::{Json, Router};
use quire_sync_core::protocol::{ApiError, CHUNK_SIZE};
use rand::RngCore;
use rusqlite::{params, Connection, OptionalExtension};
use sha2::{Digest, Sha256};
use std::collections::HashMap;
use std::net::SocketAddr;
use std::path::PathBuf;
use std::sync::{Arc, Mutex, MutexGuard};

pub struct Config {
    /// Holds `db/`, `files/` and `covers/` (bind-mounted in Docker).
    pub data: PathBuf,
    /// Password for the web UI. Without it the web UI (and so pairing) is off.
    pub admin_token: Option<String>,
}

pub struct AppState {
    pub cfg: Config,
    db: Mutex<Connection>,
    pub(crate) sessions: Mutex<HashMap<String, u64>>,
    pub(crate) attempts: Mutex<HashMap<String, Vec<u64>>>,
    /// User ids whose Remote Library just changed; `GET /api/v1/events` turns these into `changed` pings.
    pub(crate) events: tokio::sync::broadcast::Sender<String>,
}

pub type Shared = Arc<AppState>;

pub fn now_ms() -> u64 {
    std::time::SystemTime::now().duration_since(std::time::UNIX_EPOCH).map_or(0, |d| d.as_millis() as u64)
}

pub fn sha256_hex(b: &[u8]) -> String {
    hex::encode(Sha256::digest(b))
}

pub fn random_hex(bytes: usize) -> String {
    let mut b = vec![0u8; bytes];
    rand::rng().fill_bytes(&mut b);
    hex::encode(b)
}

fn lock<T>(m: &Mutex<T>) -> MutexGuard<'_, T> {
    m.lock().unwrap_or_else(|e| e.into_inner())
}

impl AppState {
    pub fn open(cfg: Config) -> std::io::Result<Shared> {
        for d in ["db", "files/.uploads", "covers"] {
            std::fs::create_dir_all(cfg.data.join(d))?;
        }
        let db = db::open(&cfg.data.join("db/quire.db")).map_err(std::io::Error::other)?;
        Ok(Arc::new(AppState { cfg, db: Mutex::new(db), sessions: Mutex::default(), attempts: Mutex::default(), events: tokio::sync::broadcast::channel(64).0 }))
    }

    /// Run blocking SQLite work off the async threads, holding the one connection.
    pub async fn db<T: Send + 'static>(self: &Arc<Self>, f: impl FnOnce(&mut Connection) -> Result<T, Error> + Send + 'static) -> Result<T, Error> {
        let s = self.clone();
        tokio::task::spawn_blocking(move || f(&mut lock(&s.db))).await.map_err(|e| Error::internal(e.to_string()))?
    }

    /// Wake this user's Devices listening on `GET /api/v1/events`.
    pub(crate) fn changed(&self, user: &str) {
        let _ = self.events.send(user.to_string());
    }

    pub fn file_path(&self, sha256: &str) -> PathBuf {
        self.cfg.data.join("files").join(&sha256[..2]).join(sha256)
    }

    /// Sliding one-minute window per `scope`: `per_key` attempts per key (client IP) and `global` in total.
    /// With `record` false it only checks, so callers can count failures alone.
    pub(crate) fn rate_limit(&self, scope: &str, key: &str, per_key: usize, global: usize, record: bool) -> Result<(), Error> {
        let now = now_ms();
        let (key, all) = (format!("{scope}:{key}"), format!("{scope}:*"));
        let mut a = lock(&self.attempts);
        a.retain(|_, v| {
            v.retain(|t| now - t < 60_000);
            !v.is_empty()
        });
        if a.get(&key).map_or(0, Vec::len) >= per_key || a.get(&all).map_or(0, Vec::len) >= global {
            return Err(Error(StatusCode::TOO_MANY_REQUESTS, "rate_limited", "Too many attempts; wait a minute.".into()));
        }
        if record {
            a.entry(key).or_default().push(now);
            a.entry(all).or_default().push(now);
        }
        Ok(())
    }
}

/// An API error: `{error, message}` with an HTTP status.
#[derive(Debug)]
pub struct Error(pub StatusCode, pub &'static str, pub String);

impl Error {
    pub fn bad(code: &'static str, msg: impl Into<String>) -> Self {
        Error(StatusCode::BAD_REQUEST, code, msg.into())
    }
    pub fn not_found() -> Self {
        Error(StatusCode::NOT_FOUND, "not_found", "Not found.".into())
    }
    pub fn unauthorized() -> Self {
        Error(StatusCode::UNAUTHORIZED, "unauthorized", "Missing, unknown or revoked Device token.".into())
    }
    pub fn internal(msg: impl Into<String>) -> Self {
        let msg = msg.into();
        eprintln!("internal error: {msg}");
        Error(StatusCode::INTERNAL_SERVER_ERROR, "internal", msg)
    }
}

impl From<rusqlite::Error> for Error {
    fn from(e: rusqlite::Error) -> Self {
        Error::internal(format!("database: {e}"))
    }
}

impl From<std::io::Error> for Error {
    fn from(e: std::io::Error) -> Self {
        Error::internal(format!("io: {e}"))
    }
}

impl IntoResponse for Error {
    fn into_response(self) -> Response {
        (self.0, Json(ApiError { error: self.1.into(), message: Some(self.2) })).into_response()
    }
}

/// A paired, unrevoked Device, from `Authorization: Bearer <token>`.
pub struct DeviceAuth {
    pub id: String,
    pub user: String,
}

impl FromRequestParts<Shared> for DeviceAuth {
    type Rejection = Error;
    async fn from_request_parts(parts: &mut Parts, s: &Shared) -> Result<Self, Error> {
        let token = parts.headers.get(header::AUTHORIZATION).and_then(|v| v.to_str().ok()).and_then(|v| v.strip_prefix("Bearer ")).ok_or_else(Error::unauthorized)?;
        let h = sha256_hex(token.trim().as_bytes());
        s.db(move |c| {
            let dev = c
                .query_row("SELECT id, user_id FROM devices WHERE token_sha256 = ?1 AND revoked_at IS NULL", params![h], |r| Ok(DeviceAuth { id: r.get(0)?, user: r.get(1)? }))
                .optional()?
                .ok_or_else(Error::unauthorized)?;
            c.execute("UPDATE devices SET last_seen_at = ?1 WHERE id = ?2", params![now_ms() as i64, dev.id])?;
            Ok(dev)
        })
        .await
    }
}

/// The client address for rate limiting: the first `X-Forwarded-For` hop (set by Caddy), else the peer.
pub(crate) fn client_ip(headers: &axum::http::HeaderMap, peer: Option<SocketAddr>) -> String {
    headers
        .get("x-forwarded-for")
        .and_then(|v| v.to_str().ok())
        .and_then(|v| v.split(',').next())
        .map(|v| v.trim().to_string())
        .or_else(|| peer.map(|p| p.ip().to_string()))
        .unwrap_or_default()
}

async fn healthz(axum::extract::State(s): axum::extract::State<Shared>) -> Result<&'static str, Error> {
    s.db(|c| Ok(c.query_row("SELECT 1", [], |_| Ok(()))?)).await?;
    Ok("ok")
}

pub fn router(s: Shared) -> Router {
    const MB: usize = 1024 * 1024;
    Router::new()
        .route("/healthz", get(healthz))
        .route("/api/v1/pair", post(api::pair))
        .route("/api/v1/events", get(api::events))
        .route("/api/v1/sync", post(api::sync).layer(DefaultBodyLimit::max(16 * MB)))
        .route("/api/v1/downloads", put(api::downloads).layer(DefaultBodyLimit::max(8 * MB)))
        .route("/api/v1/uploads", post(files::start))
        .route("/api/v1/uploads/{id}/chunks/{n}", put(files::chunk).layer(DefaultBodyLimit::max(CHUNK_SIZE as usize + MB)))
        .route("/api/v1/uploads/{id}/complete", post(files::complete))
        .route("/api/v1/books/{id}/file", get(files::download))
        .route("/api/v1/books/{id}/cover", get(files::cover).put(files::put_cover).layer(DefaultBodyLimit::max(10 * MB)))
        .merge(web::routes())
        .merge(library::routes())
        .with_state(s)
}

const BACKUPS_KEPT: usize = 7;

/// Nightly backup (PRD "Operations"): a `VACUUM INTO` snapshot of the database, one per UTC day, in `data/db/backups/`,
/// the last 7 kept. `files/` and `covers/` are content-addressed and never rewritten, so a plain rsync of them alongside is consistent.
pub async fn backup(s: &Shared, now: u64) -> Result<Option<PathBuf>, Error> {
    let dir = s.cfg.data.join("db").join("backups");
    std::fs::create_dir_all(&dir)?;
    let (y, m, d) = library::ymd(now);
    let path = dir.join(format!("quire-{y:04}-{m:02}-{d:02}.db"));
    if path.exists() {
        return Ok(None);
    }
    let tmp = dir.join(".partial.db");
    let _ = std::fs::remove_file(&tmp);
    let t = tmp.to_string_lossy().into_owned();
    s.db(move |c| Ok(c.execute("VACUUM INTO ?1", params![t])?)).await?;
    std::fs::rename(&tmp, &path)?;
    let mut all: Vec<PathBuf> = std::fs::read_dir(&dir)?.flatten().map(|e| e.path()).filter(|p| p.file_name().is_some_and(|n| n.to_string_lossy().starts_with("quire-"))).collect();
    all.sort();
    for old in all.iter().rev().skip(BACKUPS_KEPT) {
        let _ = std::fs::remove_file(old);
    }
    Ok(Some(path))
}

/// Serve until the future `shutdown` resolves. Hourly maintenance (Trash purge, stale uploads, the nightly backup) runs alongside.
pub async fn serve(listener: tokio::net::TcpListener, s: Shared, shutdown: impl std::future::Future<Output = ()> + Send + 'static) -> std::io::Result<()> {
    let m = s.clone();
    tokio::spawn(async move {
        loop {
            if let Err(e) = files::maintenance(&m, now_ms()).await {
                eprintln!("maintenance failed: {}", e.2);
            }
            if let Err(e) = backup(&m, now_ms()).await {
                eprintln!("backup failed: {}", e.2);
            }
            tokio::time::sleep(std::time::Duration::from_secs(3600)).await;
        }
    });
    axum::serve(listener, router(s).into_make_service_with_connect_info::<SocketAddr>()).with_graceful_shutdown(shutdown).await
}
