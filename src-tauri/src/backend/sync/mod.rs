//! Desktop sync client (PRD phase 2): pairing, the outbox and sync loop, the events stream, Add to Library uploads,
//! Downloads with their rules, covers, and eviction under a storage limit. Runs on its own threads; the UI talks to it
//! through commands and the `SyncStatus`, `ProgressMoved` and `DownloadProgress` events.
//!
//! Triggers (D12): a `changed` event from the server, window focus (`sync_now` from the UI), 5 s after a local change,
//! app start, and every 10 minutes as a fallback.

pub mod client;
pub mod convert;
pub mod local;

use std::collections::HashMap;
use std::io::Read;
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicBool, AtomicU64, Ordering};
use std::sync::{Arc, Condvar, Mutex};
use std::time::{Duration, Instant};

use quire_sync_core::protocol::{Op, SyncRequest, UploadStart, MAX_OPS};
use rusqlite::{params, OptionalExtension};
use serde::{Deserialize, Serialize};
use serde_json::{json, Map, Value};
use sha2::{Digest, Sha256};
use specta::Type;
use tauri_specta::Event;

use self::client::{Client, NetError, Tokens};
use super::db::Db;
use super::error::{Error, ErrorCode, Res};
use super::model::{now_ms, Format, Json};
use super::{CoreEvent, Emitter};

const FALLBACK: Duration = Duration::from_secs(600);
const DEBOUNCE: Duration = Duration::from_secs(5);

/// Shown in the title bar and Settings › Sync.
#[derive(Debug, Clone, Serialize, Deserialize, Type, PartialEq, Event)]
#[serde(rename_all = "camelCase")]
pub struct SyncStatus {
    /// "off" (not paired), "idle", "syncing", "offline", "error" or "revoked".
    pub state: String,
    pub server_url: Option<String>,
    pub lan_url: Option<String>,
    pub device_name: Option<String>,
    #[specta(type = Option<specta_typescript::Number>)]
    pub last_sync: Option<f64>,
    pub message: Option<String>,
    /// Local changes not yet on the server.
    pub pending: u32,
    /// The server address the last sync used (LAN or public).
    pub via: Option<String>,
}

/// Sync moved the reading position of a book (Undo toast on the receiving Device).
#[derive(Debug, Clone, Serialize, Deserialize, Type, Event)]
#[serde(rename_all = "camelCase")]
pub struct ProgressMoved {
    pub book_id: String,
    pub device_name: String,
    pub locator: Json,
    #[specta(type = specta_typescript::Number)]
    pub fraction: f64,
}

#[derive(Debug, Clone, Serialize, Deserialize, Type, Event)]
#[serde(rename_all = "camelCase")]
pub struct DownloadProgress {
    pub book_id: String,
    #[specta(type = specta_typescript::Number)]
    pub done: f64,
    #[specta(type = specta_typescript::Number)]
    pub total: f64,
    /// "downloading", "done", "failed" or "cancelled".
    pub state: String,
    pub message: Option<String>,
}

#[derive(Default)]
struct Sched {
    now: bool,
    soon: Option<Instant>,
    last_dirty: i64,
    stop: bool,
}

pub struct Engine {
    db: Db,
    emit: Emitter,
    tokens: Tokens,
    files_dir: PathBuf,
    status: Mutex<SyncStatus>,
    sched: Mutex<Sched>,
    wake: Condvar,
    /// Bumped on pair/unpair: the events thread reconnects with the new token.
    generation: AtomicU64,
    downloads: Mutex<HashMap<String, Arc<AtomicBool>>>,
    /// Serializes sync rounds (the loop and `sync_blocking` in tests).
    round: Mutex<()>,
    /// The network is metered (Android reports it): with `sync.wifiOnly` no book files move, metadata and covers still sync.
    metered: AtomicBool,
}

pub fn sha256_file(path: &Path) -> std::io::Result<String> {
    let mut f = std::fs::File::open(path)?;
    let mut h = Sha256::new();
    let mut buf = vec![0u8; 1024 * 1024];
    loop {
        let n = f.read(&mut buf)?;
        if n == 0 {
            break;
        }
        h.update(&buf[..n]);
    }
    Ok(hex::encode(h.finalize()))
}

fn net_err(e: NetError) -> Error {
    Error::new(ErrorCode::Io, e.to_string())
}

impl Engine {
    pub fn new(db: Db, emit: Emitter) -> Engine {
        let files_dir = db.dir.join("library");
        let tokens = Tokens::new(&db.dir);
        Engine {
            db,
            emit,
            tokens,
            files_dir,
            status: Mutex::new(SyncStatus { state: "off".into(), server_url: None, lan_url: None, device_name: None, last_sync: None, message: None, pending: 0, via: None }),
            sched: Mutex::new(Sched::default()),
            wake: Condvar::new(),
            generation: AtomicU64::new(0),
            downloads: Mutex::new(HashMap::new()),
            round: Mutex::new(()),
            metered: AtomicBool::new(false),
        }
    }

    /// Start the sync loop and the events listener (app launch).
    pub fn start(self: &Arc<Self>) {
        self.refresh_status(None);
        let me = self.clone();
        std::thread::Builder::new().name("quire-sync".into()).spawn(move || me.run_loop()).ok();
        let me = self.clone();
        std::thread::Builder::new().name("quire-sync-events".into()).spawn(move || me.events_loop()).ok();
        self.sync_now();
    }

    pub fn stop(&self) {
        self.sched.lock().unwrap().stop = true;
        self.wake.notify_all();
    }

    fn state(&self, key: &str) -> Option<String> {
        self.db.with(|c| local::state(c, key)).ok().flatten()
    }

    fn paired(&self) -> Option<(String, String)> {
        let dev = self.state("device_id")?;
        let token = self.tokens.get(&dev)?;
        Some((dev, token))
    }

    pub fn status(&self) -> SyncStatus {
        self.status.lock().unwrap().clone()
    }

    /// Rebuild the status from the database, keeping the live state; emit when it changed.
    fn refresh_status(&self, set: Option<(&str, Option<String>)>) {
        let pending = self.db.with(|c| Ok(c.query_row("SELECT COUNT(*) FROM sync_outbox", [], |r| r.get::<_, u32>(0))?)).unwrap_or(0);
        let paired = self.state("device_id").is_some();
        let mut s = self.status.lock().unwrap();
        let before = s.clone();
        s.server_url = self.state("server_url");
        s.lan_url = self.state("lan_url");
        s.device_name = self.state("device_name");
        s.last_sync = self.state("last_sync").and_then(|v| v.parse().ok());
        s.pending = pending;
        if let Some((st, msg)) = set {
            s.state = st.into();
            s.message = msg;
        }
        if !paired {
            s.state = "off".into();
            s.message = None;
        } else if s.state == "off" {
            s.state = if self.state("revoked").is_some() { "revoked".into() } else { "idle".into() };
        }
        if *s != before {
            (self.emit)(CoreEvent::SyncStatus(s.clone()));
        }
    }

    /// Returns whether the state changed.
    pub fn set_metered(&self, metered: bool) -> bool {
        self.metered.swap(metered, Ordering::SeqCst) != metered
    }

    /// Automatic book downloads and uploads wait for an unmetered network when `sync.wifiOnly` is on (user-started downloads don't).
    fn files_blocked(&self) -> bool {
        self.metered.load(Ordering::SeqCst) && self.db.get_setting("sync.wifiOnly").ok().flatten().and_then(|v| v.as_bool()).unwrap_or(false)
    }

    /// `mobile.backgroundSync` (Android settings; the desktop never writes it): off = no timer, push or network-regain syncs.
    pub fn background_ok(&self) -> bool {
        self.db.get_setting("mobile").ok().flatten().and_then(|v| v.get("backgroundSync").and_then(|b| b.as_bool())).unwrap_or(true)
    }

    /// `sync_now` for triggers nobody asked for (network regained, server push): honours `background_ok`.
    pub fn sync_auto(&self) {
        if self.background_ok() {
            self.sync_now();
        }
    }

    /// Sync as soon as possible.
    pub fn sync_now(&self) {
        self.sched.lock().unwrap().now = true;
        self.wake.notify_all();
    }

    // ---- pairing ----------------------------------------------------------------------------------

    /// Pair with a one-time code from the server's web UI. `lan_url` is tried first when set.
    pub fn pair(&self, server_url: &str, lan_url: Option<&str>, code: &str, device_name: &str) -> Res<SyncStatus> {
        let server = normalize_url(server_url)?;
        let lan = lan_url.map(normalize_url).transpose()?.filter(|l| *l != server);
        let name = device_name.trim();
        if name.is_empty() {
            return Err(Error::invalid("Give this Device a name."));
        }
        let base = lan.as_deref().filter(|l| client::reachable(l)).unwrap_or(&server).to_string();
        let res = client::pair(&base, code.trim(), name).map_err(|e| match e {
            NetError::Unauthorized => Error::invalid("That pairing code isn't valid (they work once, for 10 minutes)."),
            e => net_err(e),
        })?;
        if let Some(old) = self.state("device_id") {
            self.tokens.delete(&old);
        }
        self.tokens.set(&res.device_id, &res.token).map_err(|e| Error::new(ErrorCode::Io, format!("Couldn't save the Device token in the system keychain ({e}).")))?;
        self.db.tx(|t| {
            t.execute_batch("DELETE FROM sync_state; DELETE FROM sync_meta; DELETE FROM sync_outbox; DELETE FROM sync_pending;")?;
            local::set_state(t, "device_id", Some(&res.device_id))?;
            local::set_state(t, "device_name", Some(name))?;
            local::set_state(t, "server_url", Some(&server))?;
            local::set_state(t, "lan_url", lan.as_deref())?;
            local::set_state(t, "cursor", Some("0"))?;
            local::set_state(t, "dirty", Some("0"))?;
            local::record_all_collections(t)
        })?;
        self.generation.fetch_add(1, Ordering::SeqCst);
        self.refresh_status(Some(("idle", None)));
        self.sync_now();
        Ok(self.status())
    }

    /// Forget the server. Synced Books stay on this Device as Local Books where a file exists.
    pub fn unpair(&self) -> Res<SyncStatus> {
        if let Some(dev) = self.state("device_id") {
            self.tokens.delete(&dev);
        }
        let files_dir = self.files_dir.clone();
        let ids = self.db.tx(|t| {
            t.execute_batch("DELETE FROM sync_state; DELETE FROM sync_meta; DELETE FROM sync_outbox; DELETE FROM sync_pending;")?;
            let ids: Vec<String> = t.prepare("SELECT id FROM books WHERE sync_id IS NOT NULL")?.query_map([], |r| r.get(0))?.collect::<Result<_, _>>()?;
            // Not downloaded: nothing to keep. Trashed Quire downloads were already deleted.
            t.execute("DELETE FROM books WHERE sync_id IS NOT NULL AND download_state<>'downloaded'", [])?;
            t.execute("DELETE FROM books WHERE sync_id IS NOT NULL AND trashed=1 AND owned_file=0", [])?;
            t.execute(
                "UPDATE books SET sync_id=NULL, download_state='local', trashed=0, upload_state=NULL, kept=0 WHERE sync_id IS NOT NULL",
                [],
            )?;
            let _ = &files_dir;
            Ok(ids)
        })?;
        self.generation.fetch_add(1, Ordering::SeqCst);
        self.refresh_status(Some(("off", None)));
        (self.emit)(CoreEvent::LibraryChanged(ids));
        Ok(self.status())
    }

    // ---- library actions --------------------------------------------------------------------------

    /// Add a Local Book to the Remote Library (uploads in the background; progress, annotations and collections
    /// come along once the server has the file).
    pub fn add_to_library(&self, book_id: &str) -> Res<()> {
        if self.state("device_id").is_none() {
            return Err(Error::invalid("Pair this Device with a Quire Server first (Settings › Sync)."));
        }
        let book = self.db.get_book(book_id)?;
        if book.format == Format::Image {
            return Err(Error::new(ErrorCode::Unsupported, "Folders of images can't be added to the Remote Library yet."));
        }
        if !book.available {
            return Err(Error::not_found("this book's file"));
        }
        self.db.tx(|t| {
            t.execute("UPDATE books SET upload_state='queued' WHERE id=?1 AND sync_id IS NULL", [book_id])?;
            Ok(())
        })?;
        (self.emit)(CoreEvent::LibraryChanged(vec![book_id.into()]));
        self.sync_now();
        Ok(())
    }

    /// "Remove from Library": the book goes to the server's Trash on every Device.
    pub fn remove_from_library(&self, book_id: &str, restore: bool) -> Res<()> {
        let files_dir = self.files_dir.clone();
        self.db.tx(|t| {
            if local::book_sync_id(t, book_id)?.is_none() {
                return Err(Error::invalid("That book isn't in the Remote Library."));
            }
            local::record_book_fields(t, book_id, &[("deleted", json!(!restore))])?;
            local::set_trashed(t, book_id, !restore, &files_dir)?;
            Ok(())
        })?;
        (self.emit)(CoreEvent::LibraryChanged(vec![book_id.into()]));
        self.sync_now();
        Ok(())
    }

    pub fn keep_on_device(&self, book_id: &str, keep: bool) -> Res<()> {
        self.db.tx(|t| {
            t.execute("UPDATE books SET kept=?2 WHERE id=?1", params![book_id, keep])?;
            if keep {
                t.execute("UPDATE books SET download_state='queued' WHERE id=?1 AND download_state='none'", [book_id])?;
            }
            Ok(())
        })?;
        (self.emit)(CoreEvent::LibraryChanged(vec![book_id.into()]));
        self.sync_now();
        Ok(())
    }

    /// "Keep offline on this Device" for a collection (story 15). The synced value is the set of Device IDs that
    /// keep it; its books are then downloaded here and protected from eviction.
    pub fn keep_collection_offline(&self, collection_id: &str, keep: bool) -> Res<()> {
        let device = self.state("device_id").ok_or_else(|| Error::invalid("Pair this Device with a Quire Server first (Settings › Sync)."))?;
        let books = self.db.tx(|t| {
            let cur: Option<String> = t.query_row("SELECT keep_offline FROM collections WHERE id=?1", [collection_id], |r| r.get(0)).optional()?.ok_or_else(|| Error::not_found("that collection"))?;
            let mut set: Vec<String> = cur.and_then(|s| serde_json::from_str(&s).ok()).unwrap_or_default();
            set.retain(|d| *d != device);
            if keep {
                set.push(device.clone());
            }
            set.sort();
            let v = json!(set);
            t.execute("UPDATE collections SET keep_offline=?2 WHERE id=?1", params![collection_id, v.to_string()])?;
            local::record(t, "collection", collection_id, &[("keep_offline_devices", v)])?;
            Ok(t.prepare("SELECT book_id FROM book_collections WHERE collection_id=?1")?.query_map([collection_id], |r| r.get(0))?.collect::<Result<Vec<String>, _>>()?)
        })?;
        (self.emit)(CoreEvent::LibraryChanged(books));
        self.sync_now();
        Ok(())
    }

    /// Free the space of a Download; the book stays in the Remote Library (and is no longer kept).
    pub fn remove_download(&self, book_id: &str) -> Res<()> {
        let files_dir = self.files_dir.clone();
        self.db.tx(|t| {
            let owned: bool = t.query_row("SELECT owned_file FROM books WHERE id=?1", [book_id], |r| r.get(0))?;
            if owned {
                return Err(Error::invalid("This book's file is in one of your folders; Quire never deletes those."));
            }
            t.execute("UPDATE books SET kept=0 WHERE id=?1", [book_id])?;
            local::drop_download(t, book_id, &files_dir)
        })?;
        // With "Download everything" on, it would come straight back: remember the choice.
        self.db.tx(|t| Ok(t.execute("UPDATE books SET download_state='removed' WHERE id=?1 AND download_state='none'", [book_id])?))?;
        (self.emit)(CoreEvent::LibraryChanged(vec![book_id.into()]));
        Ok(())
    }

    /// Download a book now (opening a book that isn't on this Device). Progress arrives as `DownloadProgress`.
    pub fn download(self: &Arc<Self>, book_id: &str) -> Res<()> {
        self.db.tx(|t| Ok(t.execute("UPDATE books SET download_state='queued' WHERE id=?1 AND download_state IN ('none','removed')", [book_id])?))?;
        let me = self.clone();
        let id = book_id.to_string();
        std::thread::spawn(move || {
            let _ = me.download_one(&id);
        });
        Ok(())
    }

    pub fn cancel_download(&self, book_id: &str) {
        if let Some(f) = self.downloads.lock().unwrap().get(book_id) {
            f.store(true, Ordering::SeqCst);
        }
    }

    // ---- loops ------------------------------------------------------------------------------------

    fn run_loop(self: Arc<Self>) {
        let mut next_fallback = Instant::now() + FALLBACK;
        loop {
            let due = {
                let mut s = self.sched.lock().unwrap();
                let (g, _) = self.wake.wait_timeout(s, Duration::from_secs(1)).unwrap();
                s = g;
                if s.stop {
                    return;
                }
                let dirty = self.db.with(|c| Ok(local::state(c, "dirty")?.and_then(|v| v.parse::<i64>().ok()).unwrap_or(0))).unwrap_or(0);
                if dirty != s.last_dirty {
                    s.last_dirty = dirty;
                    s.soon.get_or_insert(Instant::now() + DEBOUNCE);
                }
                let due = s.now || s.soon.is_some_and(|t| Instant::now() >= t) || (Instant::now() >= next_fallback && self.background_ok());
                if due {
                    s.now = false;
                    s.soon = None;
                }
                due
            };
            if due {
                next_fallback = Instant::now() + FALLBACK;
                let _ = self.round();
            }
        }
    }

    fn events_loop(self: Arc<Self>) {
        let mut backoff = Duration::from_secs(5);
        loop {
            if self.sched.lock().unwrap().stop {
                return;
            }
            let gen = self.generation.load(Ordering::SeqCst);
            let Some(cl) = self.client() else {
                std::thread::sleep(Duration::from_secs(3));
                continue;
            };
            let stop = AtomicBool::new(false);
            let started = Instant::now();
            let me = self.clone();
            let r = cl.events(&stop, &mut || {
                if me.generation.load(Ordering::SeqCst) != gen {
                    stop.store(true, Ordering::SeqCst);
                }
                me.sync_auto();
            });
            if started.elapsed() > Duration::from_secs(60) {
                backoff = Duration::from_secs(5);
            }
            if matches!(r, Err(NetError::Unauthorized)) {
                self.sync_now(); // the round records the revocation
                std::thread::sleep(Duration::from_secs(60));
            } else {
                // Reconnecting also means we may have missed pings.
                self.sync_auto();
                std::thread::sleep(backoff);
                backoff = (backoff * 2).min(Duration::from_secs(300));
            }
        }
    }

    /// A client for the LAN address when it answers, else the public one.
    fn client(&self) -> Option<Client> {
        let (_, token) = self.paired()?;
        if self.state("revoked").is_some() {
            return None;
        }
        let server = self.state("server_url")?;
        let base = self.state("lan_url").filter(|l| client::reachable(l)).unwrap_or(server);
        Some(Client::new(&base, &token))
    }

    /// One full sync: push and pull until both are drained, then uploads, covers, downloads and eviction.
    pub fn round(&self) -> Res<()> {
        let _g = self.round.lock().unwrap();
        if self.state("device_id").is_none() {
            self.refresh_status(None);
            return Ok(());
        }
        let Some(cl) = self.client() else {
            if self.state("revoked").is_none() {
                self.refresh_status(Some(("error", Some("The Device token is missing from the system keychain. Pair again.".into()))));
            }
            return Ok(());
        };
        self.refresh_status(Some(("syncing", None)));
        let _ = self.queue_send_folders();
        let r = self.exchange(&cl).and_then(|_| if self.files_blocked() { Ok(()) } else { self.uploads(&cl) }).and_then(|_| self.exchange(&cl)).and_then(|_| self.covers(&cl)).and_then(|_| if self.files_blocked() { Ok(()) } else { self.downloads(&cl) });
        match r {
            Ok(()) => {
                self.db.tx(|t| local::set_state(t, "last_sync", Some(&now_ms().to_string())))?;
                self.status.lock().unwrap().via = Some(cl.base.clone());
                self.refresh_status(Some(("idle", None)));
                let _ = self.evict();
                if let Err(e) = self.report_downloads(&cl) {
                    eprintln!("[sync] downloads report: {e}");
                }
            }
            Err(NetError::Unauthorized) => {
                self.db.tx(|t| local::set_state(t, "revoked", Some("1")))?;
                self.refresh_status(Some(("revoked", Some("This Device was revoked on the server. Your books and annotations stay here; pair again to resume syncing.".into()))));
            }
            Err(NetError::Offline(m)) => self.refresh_status(Some(("offline", Some(m)))),
            Err(e) => self.refresh_status(Some(("error", Some(e.to_string())))),
        }
        Ok(())
    }

    /// Push the outbox and pull changes, one page at a time, until neither has more.
    fn exchange(&self, cl: &Client) -> Result<(), NetError> {
        let db_err = |e: Error| NetError::Server(0, e.message);
        for _ in 0..1000 {
            let (ops, cursor, hlc) = self
                .db
                .with(|c| {
                    let mut s = c.prepare("SELECT op_id, entity, entity_id, fields FROM sync_outbox ORDER BY seq LIMIT ?1")?;
                    let ops: Vec<Op> = s
                        .query_map([MAX_OPS as i64], |r| Ok((r.get::<_, String>(0)?, r.get::<_, String>(1)?, r.get::<_, String>(2)?, r.get::<_, String>(3)?)))?
                        .filter_map(|r| r.ok())
                        .filter_map(|(op_id, entity, id, f)| Some(Op { op_id, entity, id, fields: serde_json::from_str(&f).ok()? }))
                        .collect();
                    let cursor = local::state(c, "cursor")?.and_then(|v| v.parse().ok()).unwrap_or(0u64);
                    Ok((ops, cursor, local::load_clock(c)?.map(|k| k.last().clone())))
                })
                .map_err(db_err)?;
            let sent = ops.len();
            let res = cl.sync(&SyncRequest { cursor, hlc, ops })?;
            self.prepare_matches(&res.changes);
            let files_dir = self.files_dir.clone();
            let mut fx = local::Effects::default();
            self.db
                .tx(|t| {
                    let mut clock = local::load_clock(t)?.ok_or_else(|| Error::invalid("not paired"))?;
                    clock.observe(&res.server_hlc);
                    clock.server_time(res.server_time, now_ms() as u64);
                    local::save_clock(t, &clock)?;
                    for a in &res.applied {
                        if !a.ok && a.error.as_deref() == Some("clock_ahead") {
                            // Our clock ran ahead of the server's: re-stamp with the corrected clock and resend.
                            let row: Option<(String, String, String)> = t
                                .query_row("SELECT entity, entity_id, fields FROM sync_outbox WHERE op_id=?1", [&a.op_id], |r| Ok((r.get(0)?, r.get(1)?, r.get(2)?)))
                                .optional()?;
                            t.execute("DELETE FROM sync_outbox WHERE op_id=?1", [&a.op_id])?;
                            if let Some((entity, id, f)) = row {
                                let f: Map<String, Value> = serde_json::from_str(&f).unwrap_or_default();
                                let vals: Vec<(&str, Value)> = f.iter().map(|(k, v)| (k.as_str(), v["value"].clone())).collect();
                                local::record(t, &entity, &id, &vals)?;
                            }
                        } else {
                            if !a.ok {
                                eprintln!("[sync] op {} rejected: {:?}", a.op_id, a.error);
                            }
                            t.execute("DELETE FROM sync_outbox WHERE op_id=?1", [&a.op_id])?;
                        }
                    }
                    for rec in &res.changes {
                        local::apply(t, rec, &mut fx, &files_dir)?;
                    }
                    local::retry_pending(t, &mut fx, &files_dir)?;
                    local::set_state(t, "cursor", Some(&res.next_cursor.to_string()))?;
                    // "Books I'm reading on another Device" (on by default).
                    if read_elsewhere(t) {
                        for b in &fx.read_elsewhere {
                            t.execute("UPDATE books SET download_state='queued' WHERE id=?1 AND download_state='none' AND trashed=0", [b])?;
                        }
                    }
                    Ok(())
                })
                .map_err(db_err)?;
            if !fx.books.is_empty() {
                (self.emit)(CoreEvent::LibraryChanged(fx.books.clone()));
            }
            for (book_id, device_name, locator, fraction) in fx.moved {
                (self.emit)(CoreEvent::ProgressMoved(ProgressMoved { book_id, device_name, locator: Json(locator), fraction }));
            }
            self.refresh_status(None);
            let outbox_left = self.db.with(|c| Ok(c.query_row("SELECT COUNT(*) FROM sync_outbox", [], |r| r.get::<_, i64>(0))?)).unwrap_or(0);
            if !res.more && (outbox_left == 0 || sent == 0) {
                return Ok(());
            }
        }
        Ok(())
    }

    /// Before applying a page: Local Books that might be the same file as a new Synced Book (same size and
    /// format) get their SHA-256 computed, so `apply` can link them instead of listing the book twice.
    fn prepare_matches(&self, changes: &[quire_sync_core::Record]) {
        for rec in changes.iter().filter(|r| r.entity == "book") {
            let size = rec.fields.get("size").and_then(|r| r.value.as_f64());
            let format = rec.fields.get("format").and_then(|r| r.value.as_str()).unwrap_or("");
            let Some(size) = size else { continue };
            let cands: Vec<(String, String)> = self
                .db
                .with(|c| {
                    if c.query_row("SELECT 1 FROM books WHERE sync_id=?1", [&rec.id], |_| Ok(())).optional()?.is_some() {
                        return Ok(vec![]);
                    }
                    let mut s = c.prepare(
                        "SELECT b.id, p.path FROM books b JOIN book_paths p ON p.book_id=b.id AND p.available=1 \
                         WHERE b.sync_id IS NULL AND b.sha256 IS NULL AND b.file_size=?1 AND b.format=?2 AND b.removed=0",
                    )?;
                    let v = s.query_map(params![size, format], |r| Ok((r.get(0)?, r.get(1)?)))?.collect::<Result<Vec<_>, _>>()?;
                    Ok(v)
                })
                .unwrap_or_default();
            for (id, path) in cands {
                if let Ok(sha) = sha256_file(Path::new(&path)) {
                    let _ = self.db.tx(|t| Ok(t.execute("UPDATE books SET sha256=?2 WHERE id=?1", params![id, sha])?));
                }
            }
        }
    }

    /// Story 7: watched folders marked "Send to Library" (setting `sync.sendFolders`, a list of folder paths) add
    /// every book in them, now and as files arrive. A book whose upload failed, or that was removed, isn't retried.
    fn queue_send_folders(&self) -> Res<()> {
        let folders: Vec<String> = self.db.get_setting("sync.sendFolders")?.and_then(|v| serde_json::from_value(v).ok()).unwrap_or_default();
        let mut queued = vec![];
        for f in folders {
            let prefix = format!("{}{}", f.trim_end_matches(['\\', '/']), std::path::MAIN_SEPARATOR);
            queued.extend(self.db.tx(|t| {
                let ids: Vec<String> = t
                    .prepare(
                        "SELECT b.id FROM books b WHERE b.sync_id IS NULL AND b.upload_state IS NULL AND b.removed=0 AND b.format<>'image' \
                         AND EXISTS (SELECT 1 FROM book_paths p WHERE p.book_id=b.id AND p.available=1 AND substr(p.path, 1, length(?1))=?1 COLLATE NOCASE)",
                    )?
                    .query_map([&prefix], |r| r.get(0))?
                    .collect::<Result<_, _>>()?;
                for id in &ids {
                    t.execute("UPDATE books SET upload_state='queued' WHERE id=?1", [id])?;
                }
                Ok(ids)
            })?);
        }
        if !queued.is_empty() {
            (self.emit)(CoreEvent::LibraryChanged(queued));
        }
        Ok(())
    }

    /// Story 3: report this Device's Downloads when they changed since the last report.
    fn report_downloads(&self, cl: &Client) -> Result<(), NetError> {
        let (ids, last) = self
            .db
            .with(|c| {
                let ids: Vec<String> = c
                    .prepare("SELECT sync_id FROM books WHERE sync_id IS NOT NULL AND download_state='downloaded' AND trashed=0 ORDER BY sync_id")?
                    .query_map([], |r| r.get(0))?
                    .collect::<Result<_, _>>()?;
                Ok((ids, local::state(c, "downloads_reported")?))
            })
            .map_err(|e| NetError::Server(0, e.message))?;
        let key = hex::encode(Sha256::digest(format!("{}|{}", self.state("device_id").unwrap_or_default(), ids.join(",")).as_bytes()));
        if last.as_deref() == Some(key.as_str()) {
            return Ok(());
        }
        cl.put_downloads(&ids)?;
        self.db.tx(|t| local::set_state(t, "downloads_reported", Some(&key))).map_err(|e| NetError::Server(0, e.message))
    }

    /// Upload books queued by Add to Library: dedupe by SHA-256, 32 MiB chunks (resumable), then link the book
    /// and record everything it carries.
    fn uploads(&self, cl: &Client) -> Result<(), NetError> {
        let queued: Vec<String> = self
            .db
            .with(|c| Ok(c.prepare("SELECT id FROM books WHERE upload_state='queued' AND sync_id IS NULL")?.query_map([], |r| r.get(0))?.collect::<Result<_, _>>()?))
            .unwrap_or_default();
        for id in queued {
            match self.upload_one(cl, &id) {
                Ok(()) => {}
                Err(NetError::Server(code, m)) if code != 0 => {
                    eprintln!("[sync] upload of {id} refused: {m}");
                    let _ = self.db.tx(|t| Ok(t.execute("UPDATE books SET upload_state='failed' WHERE id=?1", [&id])?));
                    (self.emit)(CoreEvent::LibraryChanged(vec![id]));
                }
                Err(e) => return Err(e),
            }
        }
        Ok(())
    }

    fn upload_one(&self, cl: &Client, id: &str) -> Result<(), NetError> {
        let book = self.db.get_book(id).map_err(|e| NetError::Server(400, e.message))?;
        let path = book.path.filter(|_| book.available).ok_or_else(|| NetError::Server(404, "the file is missing".into()))?;
        let sha = sha256_file(Path::new(&path)).map_err(|e| NetError::Server(400, e.to_string()))?;
        let size = std::fs::metadata(&path).map_err(|e| NetError::Server(400, e.to_string()))?.len();
        let mut metadata = std::collections::BTreeMap::new();
        metadata.insert("title".to_string(), json!(book.title));
        metadata.insert("author".to_string(), json!(book.author));
        metadata.insert("status".to_string(), json!(book.status.as_str()));
        let started = cl.upload_start(&UploadStart { sha256: sha.clone(), size, format: Some(book.format.as_str().into()), metadata })?;
        let server_id = match (started.book_id, started.upload_id) {
            (Some(b), _) => b,
            (None, Some(up)) => {
                let chunk = started.chunk_size.unwrap_or(quire_sync_core::protocol::CHUNK_SIZE);
                let n = size.div_ceil(chunk).max(1);
                let mut f = std::fs::File::open(&path).map_err(|e| NetError::Server(400, e.to_string()))?;
                let mut buf = vec![0u8; chunk as usize];
                for i in 0..n {
                    let len = chunk.min(size - i * chunk) as usize;
                    if started.received.contains(&i) {
                        std::io::Seek::seek(&mut f, std::io::SeekFrom::Current(len as i64)).map_err(|e| NetError::Server(400, e.to_string()))?;
                        continue;
                    }
                    std::io::Read::read_exact(&mut f, &mut buf[..len]).map_err(|e| NetError::Server(400, e.to_string()))?;
                    cl.upload_chunk(&up, i, &buf[..len])?;
                }
                cl.upload_complete(&up)?.book_id
            }
            _ => return Err(NetError::Server(500, "unexpected upload answer".into())),
        };
        // The server may already list this Book ID here (another Device added the same file): merge into ours.
        let files_dir = self.files_dir.clone();
        self.db
            .tx(|t| {
                if let Some(other) = t.query_row("SELECT id FROM books WHERE sync_id=?1 AND id<>?2", params![server_id, id], |r| r.get::<_, String>(0)).optional()? {
                    t.execute("UPDATE annotations SET book_id=?2 WHERE book_id=?1", params![other, id])?;
                    t.execute("INSERT OR IGNORE INTO book_collections(book_id,collection_id) SELECT ?2, collection_id FROM book_collections WHERE book_id=?1", params![other, id])?;
                    t.execute("INSERT OR IGNORE INTO progress SELECT ?2, locator, fraction, updated_at FROM progress WHERE book_id=?1", params![other, id])?;
                    local::drop_download(t, &other, &files_dir)?;
                    t.execute("DELETE FROM books WHERE id=?1", [&other])?;
                }
                t.execute(
                    "UPDATE books SET sync_id=?2, sha256=?3, upload_state=NULL, download_state='downloaded', owned_file=1 WHERE id=?1",
                    params![id, server_id, sha],
                )?;
                local::record_book_snapshot(t, id)
            })
            .map_err(|e| NetError::Server(0, e.message))?;
        if let Some(cover) = self.db.cover_file(id) {
            if let Ok(bytes) = std::fs::read(cover) {
                if cl.put_cover(&server_id, &bytes).is_ok() {
                    let _ = self.db.tx(|t| Ok(t.execute("UPDATE books SET local_cover_rev=server_cover_rev+1 WHERE id=?1", [id])?));
                }
            }
        }
        (self.emit)(CoreEvent::LibraryChanged(vec![id.to_string()]));
        Ok(())
    }

    /// Fetch covers the server has a newer revision of.
    fn covers(&self, cl: &Client) -> Result<(), NetError> {
        let want: Vec<(String, String, i64)> = self
            .db
            .with(|c| {
                Ok(c.prepare("SELECT id, sync_id, server_cover_rev FROM books WHERE sync_id IS NOT NULL AND server_cover_rev>local_cover_rev AND trashed=0")?
                    .query_map([], |r| Ok((r.get(0)?, r.get(1)?, r.get(2)?)))?
                    .collect::<Result<_, _>>()?)
            })
            .unwrap_or_default();
        for (id, sid, rev) in want {
            match cl.cover(&sid, rev) {
                Ok(bytes) => {
                    let ext = image_ext(&bytes);
                    if self.db.save_cover(&id, &bytes, ext).is_ok() {
                        let _ = self.db.tx(|t| Ok(t.execute("UPDATE books SET local_cover_rev=?2 WHERE id=?1", params![id, rev])?));
                        (self.emit)(CoreEvent::LibraryChanged(vec![id]));
                    }
                }
                Err(NetError::Server(404, _)) => {
                    let _ = self.db.tx(|t| Ok(t.execute("UPDATE books SET local_cover_rev=?2 WHERE id=?1", params![id, rev])?));
                }
                Err(e) => return Err(e),
            }
        }
        Ok(())
    }

    /// Download by rule: everything (desktop default), Kept books, books in collections kept offline here, and books
    /// read on another Device.
    fn downloads(&self, _cl: &Client) -> Result<(), NetError> {
        let everything = self.db.get_setting("sync.downloadEverything").ok().flatten().and_then(|v| v.as_bool()).unwrap_or(true);
        let ids: Vec<String> = self
            .db
            .tx(|t| {
                if everything {
                    t.execute("UPDATE books SET download_state='queued' WHERE sync_id IS NOT NULL AND download_state='none' AND trashed=0", [])?;
                }
                t.execute(&format!("UPDATE books SET download_state='queued' WHERE sync_id IS NOT NULL AND download_state='none' AND trashed=0 AND id IN ({KEPT_OFFLINE})"), [])?;
                Ok(t.prepare("SELECT id FROM books WHERE download_state='queued' AND trashed=0 ORDER BY kept DESC, last_opened_at DESC")?
                    .query_map([], |r| r.get(0))?
                    .collect::<Result<_, _>>()?)
            })
            .unwrap_or_default();
        for id in ids {
            match self.download_one(&id) {
                Err(NetError::Offline(m)) => return Err(NetError::Offline(m)),
                Err(NetError::Unauthorized) => return Err(NetError::Unauthorized),
                _ => {}
            }
        }
        Ok(())
    }

    fn progress(&self, book_id: &str, done: u64, total: u64, state: &str, message: Option<String>) {
        (self.emit)(CoreEvent::DownloadProgress(DownloadProgress { book_id: book_id.into(), done: done as f64, total: total as f64, state: state.into(), message }));
    }

    fn download_one(&self, id: &str) -> Result<(), NetError> {
        let cancel = {
            let mut d = self.downloads.lock().unwrap();
            if d.contains_key(id) {
                return Ok(()); // already running
            }
            let f = Arc::new(AtomicBool::new(false));
            d.insert(id.to_string(), f.clone());
            f
        };
        let r = self.download_inner(id, &cancel);
        self.downloads.lock().unwrap().remove(id);
        match &r {
            Ok(()) => {}
            Err(NetError::Cancelled) => {
                let _ = self.db.tx(|t| Ok(t.execute("UPDATE books SET download_state='none' WHERE id=?1 AND download_state='downloading'", [id])?));
                self.progress(id, 0, 0, "cancelled", None);
            }
            Err(e) => {
                let _ = self.db.tx(|t| Ok(t.execute("UPDATE books SET download_state='queued' WHERE id=?1 AND download_state='downloading'", [id])?));
                self.progress(id, 0, 0, "failed", Some(e.to_string()));
            }
        }
        (self.emit)(CoreEvent::LibraryChanged(vec![id.to_string()]));
        r
    }

    fn download_inner(&self, id: &str, cancel: &AtomicBool) -> Result<(), NetError> {
        let cl = self.client().ok_or_else(|| NetError::Offline("not paired".into()))?;
        let (sid, format): (String, String) = self
            .db
            .with(|c| Ok(c.query_row("SELECT sync_id, format FROM books WHERE id=?1 AND sync_id IS NOT NULL", [id], |r| Ok((r.get(0)?, r.get(1)?)))?))
            .map_err(|_| NetError::Server(404, "not a Synced Book".into()))?;
        self.db.tx(|t| Ok(t.execute("UPDATE books SET download_state='downloading' WHERE id=?1", [id])?)).map_err(|e| NetError::Server(0, e.message))?;
        (self.emit)(CoreEvent::LibraryChanged(vec![id.to_string()]));
        std::fs::create_dir_all(&self.files_dir).map_err(|e| NetError::Server(0, e.to_string()))?;
        let dest = self.files_dir.join(format!("{sid}.{format}"));
        let part = self.files_dir.join(format!("{sid}.{format}.part"));
        let mut last = Instant::now() - Duration::from_secs(1);
        cl.download(&sid, &part, cancel, &mut |done, total| {
            if last.elapsed() > Duration::from_millis(150) {
                last = Instant::now();
                self.progress(id, done, total, "downloading", None);
            }
        })?;
        std::fs::rename(&part, &dest).map_err(|e| NetError::Server(0, e.to_string()))?;
        let fp = super::files::fingerprint(&dest).map_err(|e| NetError::Server(0, e.message))?;
        let size = std::fs::metadata(&dest).map(|m| m.len()).unwrap_or(0);
        let path = super::db::strip_verbatim(&dest).to_string_lossy().into_owned();
        self.db
            .tx(|t| {
                let taken: bool = t.query_row("SELECT 1 FROM books WHERE fingerprint=?1 AND id<>?2", params![fp, id], |_| Ok(())).optional()?.is_some();
                if !taken {
                    t.execute("UPDATE books SET fingerprint=?2 WHERE id=?1", params![id, fp])?;
                }
                t.execute("UPDATE books SET download_state='downloaded', file_size=?2, needs_cover=(cover_path IS NULL) WHERE id=?1", params![id, size as f64])?;
                t.execute(
                    "INSERT INTO book_paths(book_id,path,last_seen_at,available) VALUES(?1,?2,?3,1) ON CONFLICT(path) DO UPDATE SET book_id=?1, available=1",
                    params![id, path, now_ms()],
                )?;
                Ok(())
            })
            .map_err(|e| NetError::Server(0, e.message))?;
        self.progress(id, size, size, "done", None);
        Ok(())
    }

    /// Keep Quire's own Downloads under the storage limit (MB; 0 = none) by evicting the least recently opened
    /// unkept ones. Files in the user's folders never count and are never touched.
    fn evict(&self) -> Res<()> {
        let limit_mb = self.db.get_setting("sync.storageLimitMb")?.and_then(|v| v.as_f64()).unwrap_or(0.0);
        if limit_mb <= 0.0 {
            return Ok(());
        }
        let limit = limit_mb * 1024.0 * 1024.0;
        let files_dir = self.files_dir.clone();
        let open: Vec<String> = self.downloads.lock().unwrap().keys().cloned().collect();
        let evicted = self.db.tx(|t| {
            let used: f64 = t.query_row("SELECT COALESCE(SUM(file_size),0) FROM books WHERE owned_file=0 AND download_state='downloaded'", [], |r| r.get(0))?;
            let mut over = used - limit;
            let mut out = vec![];
            if over <= 0.0 {
                return Ok(out);
            }
            let cands: Vec<(String, f64)> = t
                .prepare(&format!("SELECT id, file_size FROM books WHERE owned_file=0 AND download_state='downloaded' AND kept=0 AND id NOT IN ({KEPT_OFFLINE}) ORDER BY COALESCE(last_opened_at,0) ASC"))?
                .query_map([], |r| Ok((r.get(0)?, r.get(1)?)))?
                .collect::<Result<_, _>>()?;
            for (id, size) in cands {
                if over <= 0.0 {
                    break;
                }
                if open.contains(&id) {
                    continue;
                }
                local::drop_download(t, &id, &files_dir)?;
                t.execute("UPDATE books SET download_state='removed' WHERE id=?1", [&id])?;
                over -= size;
                out.push(id);
            }
            Ok(out)
        })?;
        if !evicted.is_empty() {
            (self.emit)(CoreEvent::LibraryChanged(evicted));
        }
        Ok(())
    }
}

/// Books in a collection this Device keeps offline.
const KEPT_OFFLINE: &str = "SELECT bc.book_id FROM book_collections bc JOIN collections c ON c.id=bc.collection_id \
    JOIN json_each(c.keep_offline) j JOIN sync_state s ON s.key='device_id' AND s.value=j.value";

fn read_elsewhere(c: &rusqlite::Connection) -> bool {
    c.query_row("SELECT value FROM settings WHERE key='sync.readElsewhere'", [], |r| r.get::<_, String>(0))
        .optional()
        .ok()
        .flatten()
        .map_or(true, |v| v != "false")
}

fn image_ext(b: &[u8]) -> &'static str {
    if b.starts_with(&[0xff, 0xd8]) {
        "jpg"
    } else if b.starts_with(&[0x89, b'P']) {
        "png"
    } else if b.starts_with(b"GIF8") {
        "gif"
    } else if b.get(4..12) == Some(b"ftypavif") {
        "avif"
    } else {
        "webp"
    }
}

/// `https://host[:port]` without a trailing slash; a bare host gets https.
pub fn normalize_url(u: &str) -> Res<String> {
    let u = u.trim().trim_end_matches('/');
    if u.is_empty() {
        return Err(Error::invalid("Enter the server address."));
    }
    let u = if u.starts_with("http://") || u.starts_with("https://") { u.to_string() } else { format!("https://{u}") };
    if u.contains(' ') {
        return Err(Error::invalid("That server address isn't valid."));
    }
    Ok(u)
}
