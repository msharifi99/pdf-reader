//! Book files and covers: chunked uploads with SHA-256 dedupe, Range downloads, covers, and the
//! hourly maintenance (30-day Trash purge, stale uploads, expired pairing codes).
//! Files are content-addressed and immutable at `files/<sha256[0:2]>/<sha256>`; client filenames are never used.

use crate::db::{self, SqlStore};
use crate::{now_ms, sniff, DeviceAuth, Error, Shared};
use axum::body::{Body, Bytes};
use axum::extract::{Path, Query, Request, State};
use axum::http::{header, StatusCode};
use axum::response::{IntoResponse, Response};
use axum::Json;
use quire_sync_core::merge::server_write;
use quire_sync_core::protocol::{UploadDone, UploadStart, UploadStarted, CHUNK_SIZE};
use quire_sync_core::schema::{self, Writer, BOOK};
use rusqlite::{params, OptionalExtension};
use serde_json::Value;
use sha2::{Digest, Sha256};
use std::io::{Read, Seek, SeekFrom, Write};
use tower::ServiceExt;

pub const MAX_FILE: u64 = 16 * 1024 * 1024 * 1024;
const UPLOAD_TTL_MS: u64 = 7 * 86_400_000;
pub const TRASH_MS: u64 = 30 * 86_400_000;

pub(crate) fn upload_path(s: &Shared, id: &str) -> std::path::PathBuf {
    s.cfg.data.join("files/.uploads").join(id)
}

fn check_upload_id(id: &str) -> Result<(), Error> {
    uuid::Uuid::parse_str(id).map(|_| ()).map_err(|_| Error::not_found())
}

fn chunks(size: u64) -> u64 {
    size.div_ceil(CHUNK_SIZE)
}

fn live_book(c: &rusqlite::Connection, user: &str, sha: &str) -> rusqlite::Result<Option<String>> {
    c.query_row("SELECT id FROM books WHERE user_id = ?1 AND sha256 = ?2 AND coalesce(purged, 0) = 0", params![user, sha], |r| r.get(0)).optional()
}

pub async fn start(State(s): State<Shared>, dev: DeviceAuth, Json(req): Json<UploadStart>) -> Result<Json<UploadStarted>, Error> {
    if req.sha256.len() != 64 || !req.sha256.bytes().all(|b| b.is_ascii_digit() || (b'a'..=b'f').contains(&b)) {
        return Err(Error::bad("bad_sha256", "sha256 must be 64 lowercase hex characters."));
    }
    if req.size == 0 || req.size > MAX_FILE {
        return Err(Error::bad("bad_size", "File size out of range."));
    }
    let book = schema::entity(BOOK).expect("book entity");
    for (k, v) in &req.metadata {
        let f = book.field(k).filter(|f| f.writer == Writer::Device).ok_or_else(|| Error::bad("bad_metadata", format!("Unknown book field {k}.")))?;
        f.check(v).map_err(|e| Error::bad("bad_metadata", e))?;
    }
    let meta = serde_json::to_string(&req.metadata).expect("json");
    let res = s
        .db(move |c| {
            if let Some(book_id) = live_book(c, &dev.user, &req.sha256)? {
                return Ok(UploadStarted { book_id: Some(book_id), ..Default::default() });
            }
            let now = now_ms() as i64;
            let resume: Option<(String, String)> = c
                .query_row(
                    "SELECT id, received FROM uploads WHERE user_id = ?1 AND sha256 = ?2 AND size = ?3 AND expires_at > ?4",
                    params![dev.user, req.sha256, req.size as i64, now],
                    |r| Ok((r.get(0)?, r.get(1)?)),
                )
                .optional()?;
            if let Some((id, received)) = resume {
                c.execute("UPDATE uploads SET metadata = ?1 WHERE id = ?2", params![meta, id])?;
                return Ok(UploadStarted { upload_id: Some(id), chunk_size: Some(CHUNK_SIZE), received: serde_json::from_str(&received).unwrap_or_default(), ..Default::default() });
            }
            let id = uuid::Uuid::now_v7().to_string();
            c.execute(
                "INSERT INTO uploads(id, user_id, device_id, sha256, size, metadata, expires_at) VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7)",
                params![id, dev.user, dev.id, req.sha256, req.size as i64, meta, now + UPLOAD_TTL_MS as i64],
            )?;
            Ok(UploadStarted { upload_id: Some(id), chunk_size: Some(CHUNK_SIZE), ..Default::default() })
        })
        .await?;
    if let (Some(id), true) = (&res.upload_id, res.received.is_empty()) {
        let f = std::fs::OpenOptions::new().create(true).truncate(false).write(true).open(upload_path(&s, id))?;
        f.set_len(req.size)?;
    }
    Ok(Json(res))
}

pub async fn chunk(State(s): State<Shared>, dev: DeviceAuth, Path((id, n)): Path<(String, u64)>, body: Bytes) -> Result<StatusCode, Error> {
    write_chunk(&s, dev.user, id, n, body).await?;
    Ok(StatusCode::NO_CONTENT)
}

/// Store chunk `n` of upload `id` (any chunk may be re-sent). Shared by the API and the web UI.
pub(crate) async fn write_chunk(s: &Shared, user: String, id: String, n: u64, body: Bytes) -> Result<(), Error> {
    check_upload_id(&id)?;
    let uid = id.clone();
    let size: u64 = s
        .db(move |c| Ok(c.query_row("SELECT size FROM uploads WHERE id = ?1 AND user_id = ?2", params![uid, user], |r| r.get::<_, i64>(0)).optional()?))
        .await?
        .ok_or_else(Error::not_found)? as u64;
    if n >= chunks(size) {
        return Err(Error::bad("bad_chunk", "Chunk index out of range."));
    }
    let expect = CHUNK_SIZE.min(size - n * CHUNK_SIZE);
    if body.len() as u64 != expect {
        return Err(Error::bad("bad_chunk", format!("Chunk {n} must be {expect} bytes, got {}.", body.len())));
    }
    let path = upload_path(s, &id);
    tokio::task::spawn_blocking(move || -> std::io::Result<()> {
        let mut f = std::fs::OpenOptions::new().write(true).open(path)?;
        f.seek(SeekFrom::Start(n * CHUNK_SIZE))?;
        f.write_all(&body)?;
        f.sync_data()
    })
    .await
    .map_err(|e| Error::internal(e.to_string()))??;
    s.db(move |c| {
        let received: String = c.query_row("SELECT received FROM uploads WHERE id = ?1", params![id], |r| r.get(0))?;
        let mut got: Vec<u64> = serde_json::from_str(&received).unwrap_or_default();
        if !got.contains(&n) {
            got.push(n);
            got.sort_unstable();
        }
        c.execute("UPDATE uploads SET received = ?1 WHERE id = ?2", params![serde_json::to_string(&got).expect("json"), id])?;
        Ok(())
    })
    .await
}

struct Pending {
    sha256: String,
    size: u64,
    metadata: String,
    received: Vec<u64>,
    device: String,
}

/// Hash the whole file and read the bytes the sniffer needs.
fn hash_file(path: &std::path::Path) -> std::io::Result<(String, u64, Vec<u8>, Vec<u8>)> {
    let mut f = std::fs::File::open(path)?;
    let mut h = Sha256::new();
    let mut buf = vec![0u8; 1024 * 1024];
    let mut head = Vec::new();
    let mut len = 0u64;
    loop {
        let n = f.read(&mut buf)?;
        if n == 0 {
            break;
        }
        if head.len() < sniff::HEAD {
            head.extend_from_slice(&buf[..n.min(sniff::HEAD - head.len())]);
        }
        h.update(&buf[..n]);
        len += n as u64;
    }
    let mut tail = vec![];
    f.seek(SeekFrom::Start(len.saturating_sub(sniff::TAIL as u64)))?;
    f.read_to_end(&mut tail)?;
    Ok((hex::encode(h.finalize()), len, head, tail))
}

pub async fn complete(State(s): State<Shared>, dev: DeviceAuth, Path(id): Path<String>) -> Result<Json<UploadDone>, Error> {
    Ok(Json(UploadDone { book_id: finish(&s, dev.user, id).await? }))
}

/// Check the received file and create the book (or link to the one with the same SHA-256). An upload started
/// from the web UI declares no hash (browsers can't hash a large file incrementally), so only its size is checked.
pub(crate) async fn finish(s: &Shared, user: String, id: String) -> Result<String, Error> {
    check_upload_id(&id)?;
    let owner = user.clone();
    let uid = id.clone();
    let u = user.clone();
    let p: Pending = s
        .db(move |c| {
            Ok(c.query_row("SELECT sha256, size, metadata, received, device_id FROM uploads WHERE id = ?1 AND user_id = ?2", params![uid, u], |r| {
                Ok(Pending {
                    sha256: r.get(0)?,
                    size: r.get::<_, i64>(1)? as u64,
                    metadata: r.get(2)?,
                    received: serde_json::from_str(&r.get::<_, String>(3)?).unwrap_or_default(),
                    device: r.get(4)?,
                })
            })
            .optional()?)
        })
        .await?
        .ok_or_else(Error::not_found)?;
    let missing: Vec<u64> = (0..chunks(p.size)).filter(|n| !p.received.contains(n)).collect();
    if !missing.is_empty() {
        return Err(Error(StatusCode::CONFLICT, "incomplete", format!("Missing chunks {missing:?}.")));
    }
    let tmp = upload_path(s, &id);
    let t = tmp.clone();
    let (sha, len, head, tail) = tokio::task::spawn_blocking(move || hash_file(&t)).await.map_err(|e| Error::internal(e.to_string()))??;
    let fail = |e: Error| {
        let (s, id, tmp) = (s.clone(), id.clone(), tmp.clone());
        async move {
            let _ = std::fs::remove_file(&tmp);
            let _ = s.db(move |c| Ok(c.execute("DELETE FROM uploads WHERE id = ?1", params![id])?)).await;
            Err(e)
        }
    };
    if (!p.sha256.is_empty() && sha != p.sha256) || len != p.size {
        return fail(Error(StatusCode::UNPROCESSABLE_ENTITY, "hash_mismatch", "The received file does not match the declared SHA-256 and size; upload it again.".into())).await;
    }
    let Some(format) = sniff::format(&head, &tail) else {
        return fail(Error(StatusCode::UNSUPPORTED_MEDIA_TYPE, "unsupported_format", "Not a book format Quire opens.".into())).await;
    };
    let dest = s.file_path(&sha);
    std::fs::create_dir_all(dest.parent().expect("parent"))?;
    if dest.exists() {
        std::fs::remove_file(&tmp)?;
    } else {
        std::fs::rename(&tmp, &dest)?;
    }
    let book_id = s
        .db(move |c| {
            let tx = c.transaction()?;
            if let Some(existing) = live_book(&tx, &user, &sha)? {
                tx.execute("DELETE FROM uploads WHERE id = ?1", params![id])?;
                tx.commit()?;
                return Ok(existing);
            }
            let now = now_ms();
            let book_id = uuid::Uuid::now_v7().to_string();
            let mut vals: Vec<(&str, Value)> = vec![
                ("sha256", sha.clone().into()),
                ("size", (len as i64).into()),
                ("format", format.into()),
                ("added_by_device", p.device.clone().into()),
                ("added_at", (now as i64).into()),
                ("deleted", false.into()),
            ];
            let meta: serde_json::Map<String, Value> = serde_json::from_str(&p.metadata).unwrap_or_default();
            let book = schema::entity(BOOK).expect("book entity");
            for (k, v) in &meta {
                if let Some(f) = book.field(k).filter(|f| f.writer == Writer::Device && f.name != "deleted") {
                    vals.push((f.name, v.clone()));
                }
            }
            let mut clock = db::load_clock(&tx)?;
            server_write(&mut SqlStore { c: &tx, user: &user }, &mut clock, now, BOOK, &book_id, &vals)?;
            db::save_clock(&tx, &clock)?;
            tx.execute("DELETE FROM uploads WHERE id = ?1", params![id])?;
            tx.commit()?;
            Ok(book_id)
        })
        .await?;
    s.changed(&owner);
    Ok(book_id)
}

/// `GET /api/v1/books/{id}/file`, with `Range` support so interrupted downloads resume.
pub async fn download(State(s): State<Shared>, dev: DeviceAuth, Path(id): Path<String>, req: Request) -> Result<Response, Error> {
    serve_file(&s, dev.user, id, req).await
}

pub(crate) async fn serve_file(s: &Shared, user: String, id: String, req: Request) -> Result<Response, Error> {
    let sha: String = s
        .db(move |c| Ok(c.query_row("SELECT sha256 FROM books WHERE user_id = ?1 AND id = ?2 AND coalesce(purged, 0) = 0", params![user, id], |r| r.get(0)).optional()?))
        .await?
        .ok_or_else(Error::not_found)?;
    let res = tower_http::services::ServeFile::new(s.file_path(&sha)).oneshot(req).await.unwrap_or_else(|e| match e {});
    Ok(res.map(Body::new))
}

#[derive(serde::Deserialize)]
pub struct Rev {
    rev: Option<i64>,
}

fn cover_path(s: &Shared, book: &str, rev: i64) -> std::path::PathBuf {
    s.cfg.data.join("covers").join(format!("{book}.{rev}"))
}

fn book_cover_rev(c: &rusqlite::Connection, user: &str, id: &str) -> Result<Option<i64>, Error> {
    c.query_row("SELECT cover_rev FROM books WHERE user_id = ?1 AND id = ?2 AND coalesce(purged, 0) = 0", params![user, id], |r| r.get(0))
        .optional()?
        .ok_or_else(Error::not_found)
}

/// `GET /api/v1/books/{id}/cover?rev=`: immutable per revision.
pub async fn cover(State(s): State<Shared>, dev: DeviceAuth, Path(id): Path<String>, Query(q): Query<Rev>) -> Result<Response, Error> {
    get_cover(&s, dev.user, id, q.rev).await
}

pub(crate) async fn get_cover(s: &Shared, user: String, id: String, rev: Option<i64>) -> Result<Response, Error> {
    let q = Rev { rev };
    let bid = id.clone();
    let cur = s.db(move |c| book_cover_rev(c, &user, &bid)).await?;
    let rev = q.rev.or(cur).ok_or_else(Error::not_found)?;
    let bytes = tokio::fs::read(cover_path(s, &id, rev)).await.map_err(|_| Error::not_found())?;
    let mime = sniff::image(&bytes).unwrap_or("application/octet-stream");
    let cache = if q.rev.is_some() { "private, max-age=31536000, immutable" } else { "no-cache" };
    Ok(([(header::CONTENT_TYPE, mime), (header::CACHE_CONTROL, cache)], bytes).into_response())
}

/// `PUT /api/v1/books/{id}/cover`: an edited cover (PNG, JPEG, GIF, WebP or AVIF bytes).
pub async fn put_cover(State(s): State<Shared>, dev: DeviceAuth, Path(id): Path<String>, body: Bytes) -> Result<Json<Value>, Error> {
    Ok(Json(serde_json::json!({ "cover_rev": set_cover(&s, dev.user, id, body).await? })))
}

pub(crate) async fn set_cover(s: &Shared, user: String, id: String, body: Bytes) -> Result<i64, Error> {
    if sniff::image(&body).is_none() {
        return Err(Error(StatusCode::UNSUPPORTED_MEDIA_TYPE, "unsupported_format", "Covers must be PNG, JPEG, GIF, WebP or AVIF.".into()));
    }
    let owner = user.clone();
    let (bid, u) = (id.clone(), user.clone());
    let rev = s.db(move |c| book_cover_rev(c, &u, &bid)).await?.unwrap_or(0) + 1;
    tokio::fs::write(cover_path(s, &id, rev), &body).await?;
    let bid = id.clone();
    s.db(move |c| {
        let tx = c.transaction()?;
        let mut clock = db::load_clock(&tx)?;
        server_write(&mut SqlStore { c: &tx, user: &user }, &mut clock, now_ms(), BOOK, &bid, &[("cover_rev", rev.into())])?;
        db::save_clock(&tx, &clock)?;
        tx.commit()?;
        Ok(())
    })
    .await?;
    s.changed(&owner);
    let _ = tokio::fs::remove_file(cover_path(s, &id, rev - 1)).await;
    Ok(rev)
}

/// Purge Books trashed more than 30 days before `now` (by the HLC of their delete), drop stale uploads and
/// codes. `now` is a parameter so tests can look 31 days ahead; changes are still stamped with the real clock.
pub async fn maintenance(s: &Shared, now: u64) -> Result<usize, Error> {
    let cutoff = format!("{:016}", now.saturating_sub(TRASH_MS));
    let (purged, stale) = s
        .db(move |c| {
            let tx = c.transaction()?;
            let books: Vec<(String, String, String)> = tx
                .prepare("SELECT user_id, id, sha256 FROM books WHERE deleted = 1 AND coalesce(purged, 0) = 0 AND deleted_hlc < ?1")?
                .query_map(params![cutoff], |r| Ok((r.get(0)?, r.get(1)?, r.get(2)?)))?
                .collect::<Result<_, _>>()?;
            let mut clock = db::load_clock(&tx)?;
            for (user, id, _) in &books {
                server_write(&mut SqlStore { c: &tx, user }, &mut clock, now_ms(), BOOK, id, &[("purged", true.into())])?;
            }
            db::save_clock(&tx, &clock)?;
            let stale: Vec<String> = tx.prepare("SELECT id FROM uploads WHERE expires_at < ?1")?.query_map(params![now as i64], |r| r.get(0))?.collect::<Result<_, _>>()?;
            tx.execute("DELETE FROM uploads WHERE expires_at < ?1", params![now as i64])?;
            tx.execute("DELETE FROM pairing_codes WHERE expires_at < ?1", params![now as i64])?;
            tx.commit()?;
            Ok((books, stale))
        })
        .await?;
    for (user, id, sha) in &purged {
        s.changed(user);
        let _ = std::fs::remove_file(s.file_path(sha));
        for e in std::fs::read_dir(s.cfg.data.join("covers"))?.flatten() {
            if e.file_name().to_string_lossy().starts_with(&format!("{id}.")) {
                let _ = std::fs::remove_file(e.path());
            }
        }
    }
    for id in stale {
        let _ = std::fs::remove_file(upload_path(s, &id));
    }
    Ok(purged.len())
}
