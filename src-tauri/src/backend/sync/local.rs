//! The database side of sync: the outbox and per-field clocks written in the same transaction as each domain write,
//! and incoming server records applied with per-field last-writer-wins (PRD "Device-side changes", ADR 0003).
//!
//! Ids on the wire: a book is its server Book ID (`books.sync_id`); progress uses the Book ID; annotations and
//! collections keep their local UUIDs; a membership is `<collection_id>:<book sync_id>`; a reading session its `uuid`.

use quire_sync_core::schema::{ANNOTATION, BOOK, COLLECTION, COLLECTION_BOOK, PROGRESS, READING_SESSION};
use quire_sync_core::{Clock, Hlc, Record};
use rusqlite::{params, Connection, OptionalExtension};
use serde_json::{json, Map, Value};

use super::convert;
use crate::backend::db::anchor_pos;
use crate::backend::error::Res;
use crate::backend::model::{now_ms, Format};

pub const MIGRATION: &str = r#"
ALTER TABLE books ADD COLUMN sync_id TEXT;
ALTER TABLE books ADD COLUMN sha256 TEXT;
ALTER TABLE books ADD COLUMN download_state TEXT NOT NULL DEFAULT 'local';
ALTER TABLE books ADD COLUMN kept INTEGER NOT NULL DEFAULT 0;
ALTER TABLE books ADD COLUMN owned_file INTEGER NOT NULL DEFAULT 1;
ALTER TABLE books ADD COLUMN trashed INTEGER NOT NULL DEFAULT 0;
ALTER TABLE books ADD COLUMN upload_state TEXT;
ALTER TABLE books ADD COLUMN server_cover_rev INTEGER NOT NULL DEFAULT 0;
ALTER TABLE books ADD COLUMN local_cover_rev INTEGER NOT NULL DEFAULT 0;
CREATE UNIQUE INDEX books_sync_id ON books(sync_id) WHERE sync_id IS NOT NULL;
CREATE INDEX books_sha256 ON books(sha256);
ALTER TABLE reading_sessions ADD COLUMN uuid TEXT;
CREATE UNIQUE INDEX reading_sessions_uuid ON reading_sessions(uuid) WHERE uuid IS NOT NULL;
CREATE TABLE sync_state(key TEXT PRIMARY KEY, value TEXT NOT NULL);
CREATE TABLE sync_meta(entity TEXT NOT NULL, entity_id TEXT NOT NULL, field TEXT NOT NULL, hlc TEXT NOT NULL,
  PRIMARY KEY(entity, entity_id, field));
CREATE TABLE sync_outbox(seq INTEGER PRIMARY KEY AUTOINCREMENT, op_id TEXT NOT NULL UNIQUE, entity TEXT NOT NULL,
  entity_id TEXT NOT NULL, fields TEXT NOT NULL, UNIQUE(entity, entity_id));
CREATE TABLE sync_pending(entity TEXT NOT NULL, entity_id TEXT NOT NULL, record TEXT NOT NULL, PRIMARY KEY(entity, entity_id));
"#;

// ---- sync_state ---------------------------------------------------------------------------------

pub fn state(c: &Connection, key: &str) -> Res<Option<String>> {
    Ok(c.query_row("SELECT value FROM sync_state WHERE key=?1", [key], |r| r.get(0)).optional()?)
}

pub fn set_state(c: &Connection, key: &str, value: Option<&str>) -> Res<()> {
    match value {
        Some(v) => c.execute("INSERT INTO sync_state(key,value) VALUES(?1,?2) ON CONFLICT(key) DO UPDATE SET value=?2", params![key, v])?,
        None => c.execute("DELETE FROM sync_state WHERE key=?1", [key])?,
    };
    Ok(())
}

/// This Device's id once paired.
pub fn device(c: &Connection) -> Res<Option<String>> {
    state(c, "device_id")
}

pub fn load_clock(c: &Connection) -> Res<Option<Clock>> {
    let Some(dev) = device(c)? else { return Ok(None) };
    let last = state(c, "clock_last")?.and_then(|s| s.parse::<Hlc>().ok());
    let offset = state(c, "clock_offset")?.and_then(|s| s.parse::<i64>().ok()).unwrap_or(0);
    Ok(Some(Clock::new(dev, last, offset)))
}

pub fn save_clock(c: &Connection, clock: &Clock) -> Res<()> {
    set_state(c, "clock_last", Some(&clock.last().to_string()))?;
    set_state(c, "clock_offset", Some(&clock.offset_ms().to_string()))
}

fn local_ms() -> u64 {
    now_ms() as u64
}

// ---- recording local changes --------------------------------------------------------------------

/// Record changed fields of one synced entity: stamp them with a fresh HLC, remember the HLC per field, and add (or
/// fold into) the outbox op. A no-op while not paired. Call inside the transaction that made the change.
pub fn record(c: &Connection, entity: &str, id: &str, vals: &[(&str, Value)]) -> Res<()> {
    record_at(c, entity, id, vals, None)
}

/// `at`: stamp with this past time instead of now (a change made before this Device was paired competes by when it
/// really happened).
fn record_at(c: &Connection, entity: &str, id: &str, vals: &[(&str, Value)], at: Option<u64>) -> Res<()> {
    let Some(mut clock) = load_clock(c)? else { return Ok(()) };
    if vals.is_empty() {
        return Ok(());
    }
    let hlc = match at {
        Some(ms) => Hlc::new(ms, 0, clock.device()),
        None => {
            let h = clock.now(local_ms());
            save_clock(c, &clock)?;
            h
        }
    };
    let h = hlc.to_string();
    let mut fields = Map::new();
    for (k, v) in vals {
        c.execute(
            "INSERT INTO sync_meta(entity,entity_id,field,hlc) VALUES(?1,?2,?3,?4) ON CONFLICT DO UPDATE SET hlc=?4",
            params![entity, id, k, h],
        )?;
        fields.insert((*k).to_string(), json!({ "value": v, "hlc": h }));
    }
    let existing: Option<String> = c
        .query_row("SELECT fields FROM sync_outbox WHERE entity=?1 AND entity_id=?2", params![entity, id], |r| r.get(0))
        .optional()?;
    // A fresh op_id when folding: if the old op is in flight, the server must not treat the new one as its retry.
    let op_id = uuid::Uuid::new_v4().to_string();
    match existing {
        Some(old) => {
            let mut merged: Map<String, Value> = serde_json::from_str(&old).unwrap_or_default();
            merged.extend(fields);
            c.execute(
                "UPDATE sync_outbox SET fields=?3, op_id=?4 WHERE entity=?1 AND entity_id=?2",
                params![entity, id, Value::Object(merged).to_string(), op_id],
            )?;
        }
        None => {
            c.execute(
                "INSERT INTO sync_outbox(op_id,entity,entity_id,fields) VALUES(?1,?2,?3,?4)",
                params![op_id, entity, id, Value::Object(fields).to_string()],
            )?;
        }
    }
    c.execute("UPDATE sync_state SET value=value+1 WHERE key='dirty'", [])?;
    Ok(())
}

/// The server Book ID of a local book, when it is a Synced Book.
pub fn book_sync_id(c: &Connection, book_id: &str) -> Res<Option<String>> {
    Ok(c.query_row("SELECT sync_id FROM books WHERE id=?1", [book_id], |r| r.get::<_, Option<String>>(0)).optional()?.flatten())
}

fn local_book_of(c: &Connection, sync_id: &str) -> Res<Option<(String, Format, Option<i32>)>> {
    Ok(c.query_row("SELECT id, format, page_count FROM books WHERE sync_id=?1", [sync_id], |r| {
        Ok((r.get::<_, String>(0)?, Format::parse(&r.get::<_, String>(1)?).unwrap_or(Format::Pdf), r.get(2)?))
    })
    .optional()?)
}

pub fn device_name(c: &Connection) -> String {
    state(c, "device_name").ok().flatten().unwrap_or_else(|| "Desktop".into())
}

/// Progress of a synced book changed locally.
pub fn record_progress(c: &Connection, book_id: &str, locator: &Value, fraction: f64) -> Res<()> {
    record_progress_at(c, book_id, locator, fraction, None)
}

fn record_progress_at(c: &Connection, book_id: &str, locator: &Value, fraction: f64, at: Option<u64>) -> Res<()> {
    let Some(sid) = book_sync_id(c, book_id)? else { return Ok(()) };
    let mut p = convert::to_portable(locator, fraction);
    p["device_id"] = json!(device(c)?);
    p["device_name"] = json!(device_name(c));
    record_at(c, PROGRESS, &sid, &[("position", p)], at)
}

pub fn record_book_fields(c: &Connection, book_id: &str, vals: &[(&str, Value)]) -> Res<()> {
    match book_sync_id(c, book_id)? {
        Some(sid) => record(c, BOOK, &sid, vals),
        None => Ok(()),
    }
}

/// All synced fields of one local annotation, as stored now.
fn annotation_fields(c: &Connection, id: &str) -> Res<Option<Vec<(&'static str, Value)>>> {
    let row = c
        .query_row(
            "SELECT a.book_id, a.type, a.color, a.anchor, a.note, a.label, a.created_at, a.deleted_at, b.sync_id, b.page_count \
             FROM annotations a JOIN books b ON b.id=a.book_id WHERE a.id=?1",
            [id],
            |r| {
                Ok((
                    r.get::<_, String>(1)?,
                    r.get::<_, Option<String>>(2)?,
                    r.get::<_, String>(3)?,
                    r.get::<_, Option<String>>(4)?,
                    r.get::<_, Option<String>>(5)?,
                    r.get::<_, f64>(6)?,
                    r.get::<_, Option<f64>>(7)?,
                    r.get::<_, Option<String>>(8)?,
                    r.get::<_, Option<i32>>(9)?,
                ))
            },
        )
        .optional()?;
    let Some((kind, color, anchor, note, label, created, deleted, Some(sid), pages)) = row else { return Ok(None) };
    let anchor: Value = serde_json::from_str(&anchor).unwrap_or(Value::Null);
    let fraction = convert::anchor_fraction(&anchor, pages);
    Ok(Some(vec![
        ("book_id", json!(sid)),
        ("kind", json!(kind)),
        ("color", json!(color)),
        ("anchor", convert::anchor_to_portable(&anchor, fraction)),
        ("note", json!(note)),
        ("label", json!(label)),
        ("created_at", json!(created as i64)),
        ("deleted", json!(deleted.is_some())),
    ]))
}

/// An annotation was created (`fields` None = all) or some of its fields changed.
pub fn record_annotation(c: &Connection, id: &str, only: Option<&[&str]>) -> Res<()> {
    let Some(all) = annotation_fields(c, id)? else { return Ok(()) };
    let vals: Vec<(&str, Value)> = all.into_iter().filter(|(k, _)| only.is_none_or(|o| o.contains(k))).collect();
    record(c, ANNOTATION, id, &vals)
}

pub fn record_collection(c: &Connection, id: &str, name: Option<&str>, deleted: bool) -> Res<()> {
    let mut vals = vec![("deleted", json!(deleted))];
    if let Some(n) = name {
        vals.push(("name", json!(n)));
    }
    record(c, COLLECTION, id, &vals)
}

pub fn record_membership(c: &Connection, collection_id: &str, book_id: &str, member: bool) -> Res<()> {
    match book_sync_id(c, book_id)? {
        Some(sid) => record(c, COLLECTION_BOOK, &format!("{collection_id}:{sid}"), &[("member", json!(member))]),
        None => Ok(()),
    }
}

/// A finished reading session of a synced book.
pub fn record_session(c: &Connection, session_id: i32) -> Res<()> {
    let row = c
        .query_row(
            "SELECT s.uuid, b.sync_id, s.started_at, s.ended_at, s.amount, s.unit FROM reading_sessions s JOIN books b ON b.id=s.book_id WHERE s.id=?1",
            [session_id],
            |r| Ok((r.get::<_, Option<String>>(0)?, r.get::<_, Option<String>>(1)?, r.get::<_, f64>(2)?, r.get::<_, Option<f64>>(3)?, r.get::<_, Option<f64>>(4)?, r.get::<_, Option<String>>(5)?)),
        )
        .optional()?;
    let Some((Some(uuid), Some(sid), started, ended, amount, unit)) = row else { return Ok(()) };
    let dev = device(c)?;
    record(
        c,
        READING_SESSION,
        &uuid,
        &[
            ("book_id", json!(sid)),
            ("device_id", json!(dev)),
            ("started_at", json!(started as i64)),
            ("ended_at", json!(ended.map(|e| e as i64))),
            ("amount", json!(amount)),
            ("unit", json!(unit)),
        ],
    )
}

/// Everything a book carries, recorded when it joins the Remote Library (Add to Library, or matched at pairing):
/// its edited metadata and status, progress, annotations, collection memberships and reading sessions.
pub fn record_book_snapshot(c: &Connection, book_id: &str) -> Res<()> {
    let Some(sid) = book_sync_id(c, book_id)? else { return Ok(()) };
    let (title, author, status, meta_user): (String, String, String, bool) =
        c.query_row("SELECT title, author, status, meta_user FROM books WHERE id=?1", [book_id], |r| Ok((r.get(0)?, r.get(1)?, r.get(2)?, r.get(3)?)))?;
    let mut vals = vec![("status", json!(status)), ("deleted", json!(false))];
    if meta_user {
        vals.push(("title", json!(title)));
        vals.push(("author", json!(author)));
    }
    record(c, BOOK, &sid, &vals)?;
    // Stamped with when it was read, so the more recent reading wins against what the server already has.
    let p: Option<(String, f64, f64)> =
        c.query_row("SELECT locator, fraction, updated_at FROM progress WHERE book_id=?1", [book_id], |r| Ok((r.get(0)?, r.get(1)?, r.get(2)?))).optional()?;
    if let Some((loc, f, at)) = p {
        record_progress_at(c, book_id, &serde_json::from_str(&loc).unwrap_or(Value::Null), f, Some(at as u64))?;
    }
    let anns: Vec<String> = c.prepare("SELECT id FROM annotations WHERE book_id=?1 AND deleted_at IS NULL")?.query_map([book_id], |r| r.get(0))?.collect::<Result<_, _>>()?;
    for a in anns {
        record_annotation(c, &a, None)?;
    }
    let cols: Vec<(String, String)> = c
        .prepare("SELECT c.id, c.name FROM book_collections bc JOIN collections c ON c.id=bc.collection_id WHERE bc.book_id=?1")?
        .query_map([book_id], |r| Ok((r.get(0)?, r.get(1)?)))?
        .collect::<Result<_, _>>()?;
    for (cid, name) in cols {
        let known: bool = c.query_row("SELECT 1 FROM sync_meta WHERE entity=?1 AND entity_id=?2 LIMIT 1", params![COLLECTION, cid], |_| Ok(())).optional()?.is_some();
        if !known {
            record_collection(c, &cid, Some(&name), false)?;
        }
        record_membership(c, &cid, book_id, true)?;
    }
    let sessions: Vec<i32> = c
        .prepare("SELECT id FROM reading_sessions WHERE book_id=?1 AND ended_at IS NOT NULL")?
        .query_map([book_id], |r| r.get(0))?
        .collect::<Result<_, _>>()?;
    for s in sessions {
        c.execute("UPDATE reading_sessions SET uuid=?2 WHERE id=?1 AND uuid IS NULL", params![s, uuid::Uuid::new_v4().to_string()])?;
        record_session(c, s)?;
    }
    Ok(())
}

/// At pairing: every collection (they're small and belong to the whole library).
pub fn record_all_collections(c: &Connection) -> Res<()> {
    let cols: Vec<(String, String)> = c.prepare("SELECT id, name FROM collections")?.query_map([], |r| Ok((r.get(0)?, r.get(1)?)))?.collect::<Result<_, _>>()?;
    for (id, name) in cols {
        record_collection(c, &id, Some(&name), false)?;
    }
    Ok(())
}

// ---- applying server records --------------------------------------------------------------------

/// What applying a page changed, for events.
#[derive(Default, Debug)]
pub struct Effects {
    pub books: Vec<String>,
    /// Progress another Device moved: (local book id, its Device name, new locator, new fraction).
    pub moved: Vec<(String, String, Value, f64)>,
    /// Books whose cover the server has a newer revision of.
    pub covers: bool,
    /// Books that should start downloading ("books I'm reading elsewhere").
    pub read_elsewhere: Vec<String>,
}

impl Effects {
    fn book(&mut self, id: &str) {
        if !self.books.iter().any(|b| b == id) {
            self.books.push(id.to_string());
        }
    }
}

fn meta(c: &Connection, entity: &str, id: &str, field: &str) -> Res<Option<String>> {
    Ok(c.query_row("SELECT hlc FROM sync_meta WHERE entity=?1 AND entity_id=?2 AND field=?3", params![entity, id, field], |r| r.get(0)).optional()?)
}

/// The incoming registers that beat what this Device holds; their HLCs are stored as the new per-field clocks.
fn winners(c: &Connection, rec: &Record) -> Res<Map<String, Value>> {
    let mut out = Map::new();
    for (k, reg) in &rec.fields {
        let h = reg.hlc.to_string();
        let newer = meta(c, &rec.entity, &rec.id, k)?.is_none_or(|old| h > old);
        if newer {
            c.execute(
                "INSERT INTO sync_meta(entity,entity_id,field,hlc) VALUES(?1,?2,?3,?4) ON CONFLICT DO UPDATE SET hlc=?4",
                params![rec.entity, rec.id, k, h],
            )?;
            out.insert(k.clone(), reg.value.clone());
        }
    }
    Ok(out)
}

fn val<'a>(rec: &'a Record, k: &str) -> &'a Value {
    rec.fields.get(k).map_or(&Value::Null, |r| &r.value)
}

fn defer(c: &Connection, rec: &Record) -> Res<()> {
    c.execute(
        "INSERT INTO sync_pending(entity,entity_id,record) VALUES(?1,?2,?3) ON CONFLICT DO UPDATE SET record=?3",
        params![rec.entity, rec.id, serde_json::to_string(rec)?],
    )?;
    Ok(())
}

/// Apply one server record. Returns false when it had to wait for another record (kept in `sync_pending`).
pub fn apply(c: &Connection, rec: &Record, fx: &mut Effects, files_dir: &std::path::Path) -> Res<bool> {
    match rec.entity.as_str() {
        BOOK => apply_book(c, rec, fx, files_dir),
        PROGRESS => apply_progress(c, rec, fx),
        ANNOTATION => apply_annotation(c, rec, fx),
        COLLECTION => apply_collection(c, rec, fx),
        COLLECTION_BOOK => apply_membership(c, rec, fx),
        READING_SESSION => apply_session(c, rec),
        _ => Ok(true),
    }
}

/// Retry deferred records (after a page was applied). Returns how many are still waiting.
pub fn retry_pending(c: &Connection, fx: &mut Effects, files_dir: &std::path::Path) -> Res<usize> {
    let rows: Vec<String> = c.prepare("SELECT record FROM sync_pending")?.query_map([], |r| r.get(0))?.collect::<Result<_, _>>()?;
    let mut left = 0;
    for raw in rows {
        let Ok(rec) = serde_json::from_str::<Record>(&raw) else { continue };
        c.execute("DELETE FROM sync_pending WHERE entity=?1 AND entity_id=?2", params![rec.entity, rec.id])?;
        // A record is deferred before its winners are stored, so it still wins when retried.
        if !apply(c, &rec, fx, files_dir)? {
            left += 1;
        }
    }
    Ok(left)
}

fn apply_book(c: &Connection, rec: &Record, fx: &mut Effects, files_dir: &std::path::Path) -> Res<bool> {
    let local = local_book_of(c, &rec.id)?;
    if local.is_none() {
        if val(rec, "purged") == &json!(true) {
            return Ok(true);
        }
        // A Local Book with the same content (its SHA-256 was computed before this page): it becomes this Synced
        // Book, and its annotations and collections join it (PRD user story 5). Progress merges in apply_progress.
        let sha = val(rec, "sha256").as_str().unwrap_or("");
        let matched: Option<String> = c
            .query_row("SELECT id FROM books WHERE sync_id IS NULL AND sha256=?1 AND removed=0 LIMIT 1", [sha], |r| r.get(0))
            .optional()?;
        if let Some(local_id) = matched {
            c.execute("UPDATE books SET sync_id=?2, download_state='downloaded', owned_file=1 WHERE id=?1", params![local_id, rec.id])?;
            let w = winners(c, rec)?;
            apply_book_fields(c, &local_id, &w, files_dir)?;
            record_book_snapshot(c, &local_id)?;
            fx.book(&local_id);
            fx.covers |= w.contains_key("cover_rev");
            return Ok(true);
        }
        let format = val(rec, "format").as_str().and_then(Format::parse).unwrap_or(Format::Pdf);
        let title = val(rec, "title").as_str().filter(|t| !t.trim().is_empty()).unwrap_or("Untitled").to_string();
        c.execute(
            "INSERT INTO books(id,fingerprint,format,title,author,needs_cover,added_at,file_size,status,sync_id,sha256,download_state,owned_file) \
             VALUES(?1,?2,?3,?4,?5,0,?6,?7,'unread',?1,?8,'none',0)",
            params![
                rec.id,
                format!("sync:{}", rec.id),
                format.as_str(),
                title,
                val(rec, "author").as_str().unwrap_or(""),
                val(rec, "added_at").as_f64().unwrap_or_else(now_ms),
                val(rec, "size").as_f64().unwrap_or(0.0),
                val(rec, "sha256").as_str(),
            ],
        )?;
    }
    let local_id = local_book_of(c, &rec.id)?.map(|l| l.0).unwrap_or_default();
    let w = winners(c, rec)?;
    fx.covers |= w.contains_key("cover_rev");
    if apply_book_fields(c, &local_id, &w, files_dir)? {
        fx.book(&local_id);
    }
    Ok(true)
}

/// Returns true when anything visible changed.
fn apply_book_fields(c: &Connection, id: &str, w: &Map<String, Value>, files_dir: &std::path::Path) -> Res<bool> {
    let mut changed = false;
    for (k, v) in w {
        match k.as_str() {
            "title" => {
                if let Some(t) = v.as_str().filter(|t| !t.trim().is_empty()) {
                    changed |= c.execute("UPDATE books SET title=?2, meta_user=1 WHERE id=?1 AND title<>?2", params![id, t])? > 0;
                }
            }
            "author" => changed |= c.execute("UPDATE books SET author=?2, meta_user=1 WHERE id=?1 AND author<>?2", params![id, v.as_str().unwrap_or("")])? > 0,
            "status" => {
                if let Some(s) = v.as_str() {
                    changed |= c.execute("UPDATE books SET status=?2 WHERE id=?1 AND status<>?2", params![id, s])? > 0;
                }
            }
            "cover_rev" => {
                c.execute("UPDATE books SET server_cover_rev=?2 WHERE id=?1", params![id, v.as_i64().unwrap_or(0)])?;
            }
            "size" => {
                c.execute("UPDATE books SET file_size=?2 WHERE id=?1 AND download_state<>'downloaded'", params![id, v.as_f64().unwrap_or(0.0)])?;
            }
            "deleted" => changed |= set_trashed(c, id, v.as_bool().unwrap_or(false), files_dir)?,
            "purged" if v.as_bool() == Some(true) => {
                purge(c, id, files_dir)?;
                changed = true;
            }
            _ => {}
        }
    }
    Ok(changed)
}

/// Move a synced book in or out of the Trash on this Device. Quire's own downloads are deleted; a file in one of the
/// user's folders is never touched (the book shows as a Local Book there meanwhile).
pub fn set_trashed(c: &Connection, id: &str, trashed: bool, files_dir: &std::path::Path) -> Res<bool> {
    let n = c.execute("UPDATE books SET trashed=?2 WHERE id=?1 AND trashed<>?2", params![id, trashed])?;
    if trashed && n > 0 {
        drop_download(c, id, files_dir)?;
    }
    Ok(n > 0)
}

/// Delete a Quire-owned download of a book (never a file in the user's folders). Keeps the book row.
pub fn drop_download(c: &Connection, id: &str, files_dir: &std::path::Path) -> Res<()> {
    let owned: Option<bool> = c.query_row("SELECT owned_file FROM books WHERE id=?1", [id], |r| r.get(0)).optional()?;
    if owned != Some(false) {
        return Ok(());
    }
    let paths: Vec<String> = c.prepare("SELECT path FROM book_paths WHERE book_id=?1")?.query_map([id], |r| r.get(0))?.collect::<Result<_, _>>()?;
    for p in paths {
        if std::path::Path::new(&p).starts_with(files_dir) {
            let _ = std::fs::remove_file(&p);
            c.execute("DELETE FROM book_paths WHERE path=?1", [&p])?;
        }
    }
    c.execute("UPDATE books SET download_state='none' WHERE id=?1", [id])?;
    Ok(())
}

fn purge(c: &Connection, id: &str, files_dir: &std::path::Path) -> Res<()> {
    let owned: bool = c.query_row("SELECT owned_file FROM books WHERE id=?1", [id], |r| r.get(0))?;
    if owned {
        // The file is the user's: it simply stays a Local Book.
        c.execute("UPDATE books SET sync_id=NULL, trashed=0, download_state='local', upload_state=NULL WHERE id=?1", [id])?;
    } else {
        drop_download(c, id, files_dir)?;
        c.execute("DELETE FROM books WHERE id=?1", [id])?;
    }
    Ok(())
}

fn apply_progress(c: &Connection, rec: &Record, fx: &mut Effects) -> Res<bool> {
    let Some((book, format, _)) = local_book_of(c, &rec.id)? else { return defer(c, rec).map(|_| false) };
    let w = winners(c, rec)?;
    let Some(p) = w.get("position") else { return Ok(true) };
    let loc = convert::from_portable(p, format);
    let fraction = p["fraction"].as_f64().unwrap_or(0.0).clamp(0.0, 1.0);
    // Already there (another Device echoing a position it got from here): nothing moved.
    let here: Option<f64> = c.query_row("SELECT fraction FROM progress WHERE book_id=?1", [&book], |r| r.get(0)).optional()?;
    let moved = here.is_none_or(|h| (h - fraction).abs() > 0.0005);
    c.execute(
        "INSERT INTO progress(book_id,locator,fraction,updated_at) VALUES(?1,?2,?3,?4) \
         ON CONFLICT(book_id) DO UPDATE SET locator=?2, fraction=?3, updated_at=?4",
        params![book, loc.to_string(), fraction, now_ms()],
    )?;
    fx.book(&book);
    let mine = device(c)?;
    if moved && p["device_id"].as_str() != mine.as_deref() {
        fx.moved.push((book.clone(), p["device_name"].as_str().unwrap_or("another Device").to_string(), loc, fraction));
        fx.read_elsewhere.push(book);
    }
    Ok(true)
}

fn apply_annotation(c: &Connection, rec: &Record, fx: &mut Effects) -> Res<bool> {
    let exists: Option<String> = c.query_row("SELECT book_id FROM annotations WHERE id=?1", [&rec.id], |r| r.get(0)).optional()?;
    let book_sid = val(rec, "book_id").as_str().unwrap_or("");
    let gone = val(rec, "deleted") == &json!(true) || val(rec, "merged_into").is_string();
    let book = match &exists {
        Some(b) => {
            let format: String = c.query_row("SELECT format FROM books WHERE id=?1", [b], |r| r.get(0))?;
            (b.clone(), Format::parse(&format).unwrap_or(Format::Pdf))
        }
        None => match local_book_of(c, book_sid)? {
            Some((b, f, _)) => (b, f),
            None if gone => {
                winners(c, rec)?;
                return Ok(true);
            }
            None => return defer(c, rec).map(|_| false),
        },
    };
    let w = winners(c, rec)?;
    if w.is_empty() {
        return Ok(true);
    }
    if exists.is_none() {
        if gone {
            return Ok(true);
        }
        let anchor = convert::anchor_from_portable(val(rec, "anchor"), book.1);
        c.execute(
            "INSERT INTO annotations(id,book_id,type,color,anchor,pos,note,label,created_at,updated_at) VALUES(?1,?2,?3,?4,?5,?6,?7,?8,?9,?10)",
            params![
                rec.id,
                book.0,
                val(rec, "kind").as_str().unwrap_or("highlight"),
                val(rec, "color").as_str(),
                anchor.to_string(),
                anchor_pos(&anchor),
                val(rec, "note").as_str(),
                val(rec, "label").as_str(),
                val(rec, "created_at").as_f64().unwrap_or_else(now_ms),
                now_ms(),
            ],
        )?;
        fx.book(&book.0);
        return Ok(true);
    }
    for (k, v) in &w {
        let n = match k.as_str() {
            "kind" => c.execute("UPDATE annotations SET type=?2 WHERE id=?1", params![rec.id, v.as_str().unwrap_or("highlight")])?,
            "color" => c.execute("UPDATE annotations SET color=?2 WHERE id=?1", params![rec.id, v.as_str()])?,
            "note" => c.execute("UPDATE annotations SET note=?2 WHERE id=?1", params![rec.id, v.as_str()])?,
            "label" => c.execute("UPDATE annotations SET label=?2 WHERE id=?1", params![rec.id, v.as_str()])?,
            "anchor" => {
                let a = convert::anchor_from_portable(v, book.1);
                c.execute("UPDATE annotations SET anchor=?2, pos=?3 WHERE id=?1", params![rec.id, a.to_string(), anchor_pos(&a)])?
            }
            "deleted" => {
                if v.as_bool() == Some(true) {
                    c.execute("UPDATE annotations SET deleted_at=?2 WHERE id=?1 AND deleted_at IS NULL", params![rec.id, now_ms()])?
                } else {
                    c.execute("UPDATE annotations SET deleted_at=NULL WHERE id=?1", [&rec.id])?
                }
            }
            "merged_into" if v.is_string() => c.execute("UPDATE annotations SET deleted_at=?2 WHERE id=?1 AND deleted_at IS NULL", params![rec.id, now_ms()])?,
            _ => 0,
        };
        if n > 0 {
            c.execute("UPDATE annotations SET updated_at=?2 WHERE id=?1", params![rec.id, now_ms()])?;
            fx.book(&book.0);
        }
    }
    Ok(true)
}

fn apply_collection(c: &Connection, rec: &Record, fx: &mut Effects) -> Res<bool> {
    let exists: bool = c.query_row("SELECT 1 FROM collections WHERE id=?1", [&rec.id], |_| Ok(())).optional()?.is_some();
    let gone = val(rec, "deleted") == &json!(true) || val(rec, "merged_into").is_string();
    if gone {
        winners(c, rec)?;
        if exists {
            let books: Vec<String> = c.prepare("SELECT book_id FROM book_collections WHERE collection_id=?1")?.query_map([&rec.id], |r| r.get(0))?.collect::<Result<_, _>>()?;
            c.execute("DELETE FROM collections WHERE id=?1", [&rec.id])?;
            books.iter().for_each(|b| fx.book(b));
        }
        return Ok(true);
    }
    let name = val(rec, "name").as_str().unwrap_or("").trim().to_string();
    if name.is_empty() {
        return Ok(true);
    }
    // Same name as another local collection: the server merges them (D14); wait for its merge record.
    let clash: bool = c.query_row("SELECT 1 FROM collections WHERE name=?1 AND id<>?2", params![name, rec.id], |_| Ok(())).optional()?.is_some();
    if clash {
        return defer(c, rec).map(|_| false);
    }
    let w = winners(c, rec)?;
    if !exists {
        c.execute("INSERT INTO collections(id,name,created_at) VALUES(?1,?2,?3)", params![rec.id, name, now_ms()])?;
    } else if w.contains_key("name") {
        c.execute("UPDATE collections SET name=?2 WHERE id=?1", params![rec.id, name])?;
    }
    if let Some(set) = w.get("keep_offline_devices").or_else(|| (!exists).then(|| val(rec, "keep_offline_devices"))) {
        let set = set.is_array().then(|| set.to_string());
        c.execute("UPDATE collections SET keep_offline=?2 WHERE id=?1", params![rec.id, set])?;
        let books: Vec<String> = c.prepare("SELECT book_id FROM book_collections WHERE collection_id=?1")?.query_map([&rec.id], |r| r.get(0))?.collect::<Result<_, _>>()?;
        books.iter().for_each(|b| fx.book(b));
    }
    Ok(true)
}

fn apply_membership(c: &Connection, rec: &Record, fx: &mut Effects) -> Res<bool> {
    let Some((cid, bsid)) = rec.id.split_once(':') else { return Ok(true) };
    let Some((book, _, _)) = local_book_of(c, bsid)? else { return defer(c, rec).map(|_| false) };
    let col: bool = c.query_row("SELECT 1 FROM collections WHERE id=?1", [cid], |_| Ok(())).optional()?.is_some();
    if !col {
        let deleted = meta(c, COLLECTION, cid, "deleted")?.is_some();
        return if deleted { Ok(true) } else { defer(c, rec).map(|_| false) };
    }
    let w = winners(c, rec)?;
    if let Some(m) = w.get("member") {
        let n = if m.as_bool() == Some(true) {
            c.execute("INSERT OR IGNORE INTO book_collections(book_id,collection_id) VALUES(?1,?2)", params![book, cid])?
        } else {
            c.execute("DELETE FROM book_collections WHERE book_id=?1 AND collection_id=?2", params![book, cid])?
        };
        if n > 0 {
            fx.book(&book);
        }
    }
    Ok(true)
}

fn apply_session(c: &Connection, rec: &Record) -> Res<bool> {
    let known: bool = c.query_row("SELECT 1 FROM reading_sessions WHERE uuid=?1", [&rec.id], |_| Ok(())).optional()?.is_some();
    let Some((book, _, _)) = local_book_of(c, val(rec, "book_id").as_str().unwrap_or(""))? else { return defer(c, rec).map(|_| false) };
    winners(c, rec)?;
    let unit = val(rec, "unit").as_str().filter(|u| *u == "words" || *u == "pages");
    if known || unit.is_none() {
        return Ok(true);
    }
    c.execute(
        "INSERT INTO reading_sessions(book_id,started_at,ended_at,amount,unit,uuid) VALUES(?1,?2,?3,?4,?5,?6)",
        params![book, val(rec, "started_at").as_f64().unwrap_or(0.0), val(rec, "ended_at").as_f64(), val(rec, "amount").as_f64(), unit, rec.id],
    )?;
    Ok(true)
}
