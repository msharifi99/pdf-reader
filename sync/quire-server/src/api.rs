//! `POST /api/v1/pair`, `POST /api/v1/sync` and `PUT /api/v1/downloads`.

use crate::db::{self, SqlStore};
use crate::{client_ip, now_ms, random_hex, sha256_hex, DeviceAuth, Error, Shared};
use axum::extract::{ConnectInfo, State};
use axum::http::{HeaderMap, StatusCode};
use axum::Json;
use quire_sync_core::merge::{self, ApplyError, Store, MAX_CLOCK_AHEAD_MS};
use quire_sync_core::protocol::{Applied, PairRequest, PairResponse, Record, SyncRequest, SyncResponse, MAX_OPS, PAGE};
use rusqlite::{params, Connection, OptionalExtension};
use serde::Deserialize;
use std::net::SocketAddr;

pub const DEVICE_KINDS: &[&str] = &["desktop", "eink", "phone", "web"];

/// Pairing codes are typed on an e-reader: upper case, no 0/O/1/I/L/U, dashes and spaces ignored.
pub fn normalize_code(code: &str) -> String {
    code.chars().filter(|c| c.is_ascii_alphanumeric()).map(|c| c.to_ascii_uppercase()).collect()
}

pub async fn pair(State(s): State<Shared>, ConnectInfo(peer): ConnectInfo<SocketAddr>, headers: HeaderMap, Json(req): Json<PairRequest>) -> Result<Json<PairResponse>, Error> {
    // Only wrong codes count toward the limit (5 per minute per IP, 30 in all): it stops guessing, not pairing.
    let ip = client_ip(&headers, Some(peer));
    s.rate_limit("pair", &ip, 5, 30, false)?;
    let name = req.device_name.trim().to_string();
    if name.is_empty() || name.chars().count() > 64 || !DEVICE_KINDS.contains(&req.kind.as_str()) {
        return Err(Error::bad("bad_request", "device_name must be 1-64 characters and kind one of desktop, eink, phone, web."));
    }
    let code_hash = sha256_hex(normalize_code(&req.code).as_bytes());
    let token = random_hex(32);
    let token_hash = sha256_hex(token.as_bytes());
    let id = uuid::Uuid::now_v7().to_string();
    let device_id = id.clone();
    s.db(move |c| {
        let tx = c.transaction()?;
        let now = now_ms() as i64;
        let user: String = tx
            .query_row(
                "UPDATE pairing_codes SET used_at = ?1 WHERE code_sha256 = ?2 AND used_at IS NULL AND expires_at > ?1 RETURNING user_id",
                params![now, code_hash],
                |r| r.get(0),
            )
            .optional()?
            .ok_or(Error(StatusCode::UNAUTHORIZED, "bad_code", "Unknown, used or expired pairing code.".into()))?;
        tx.execute(
            "INSERT INTO devices(id, user_id, name, kind, token_sha256, created_at, last_seen_at) VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?6)",
            params![id, user, name, req.kind, token_hash, now],
        )?;
        tx.commit()?;
        Ok(())
    })
    .await
    .map_err(|e| if e.1 == "bad_code" { s.rate_limit("pair", &ip, 5, 30, true).err().unwrap_or(e) } else { e })?;
    Ok(Json(PairResponse { device_id, token }))
}

pub async fn sync(State(s): State<Shared>, dev: DeviceAuth, Json(req): Json<SyncRequest>) -> Result<Json<SyncResponse>, Error> {
    if req.ops.len() > MAX_OPS {
        return Err(Error::bad("too_many_ops", format!("At most {MAX_OPS} ops per request.")));
    }
    let user = dev.user.clone();
    let res = s.db(move |c| sync_tx(c, &dev, now_ms(), &req)).await?;
    if res.applied.iter().any(|a| a.ok) {
        s.changed(&user);
    }
    Ok(Json(res))
}

/// `GET /api/v1/events`: a `changed` event whenever this user's Remote Library changes (the Device then syncs),
/// plus a comment every 30 s so proxies keep the stream open. One ping may stand for many changes.
pub async fn events(State(s): State<Shared>, dev: DeviceAuth) -> axum::response::sse::Sse<impl futures_util::Stream<Item = Result<axum::response::sse::Event, std::convert::Infallible>>> {
    use axum::response::sse::{Event, KeepAlive, Sse};
    use tokio::sync::broadcast::error::RecvError;
    let rx = s.events.subscribe();
    let stream = futures_util::stream::unfold((rx, dev.user), |(mut rx, user)| async move {
        loop {
            match rx.recv().await {
                Ok(u) if u != user => continue,
                Ok(_) | Err(RecvError::Lagged(_)) => return Some((Ok(Event::default().event("changed").data("")), (rx, user))),
                Err(RecvError::Closed) => return None,
            }
        }
    });
    Sse::new(stream).keep_alive(KeepAlive::new().interval(std::time::Duration::from_secs(30)).text("heartbeat"))
}

/// Push and pull in one transaction: apply each op through the core merge, then return one page of changes.
pub fn sync_tx(c: &mut Connection, dev: &DeviceAuth, now: u64, req: &SyncRequest) -> Result<SyncResponse, Error> {
    let tx = c.transaction()?;
    let mut clock = db::load_clock(&tx)?;
    if let Some(h) = req.hlc.as_ref().filter(|h| h.wall_ms <= now + MAX_CLOCK_AHEAD_MS) {
        clock.observe(h);
    }
    let mut store = SqlStore { c: &tx, user: &dev.user };
    let mut applied = Vec::with_capacity(req.ops.len());
    for op in &req.ops {
        let (ok, error) = match merge::apply(&mut store, &mut clock, now, &dev.id, op) {
            Ok(()) => (true, None),
            Err(ApplyError::Reject(r)) => (false, Some(r.code().to_string())),
            Err(ApplyError::Store(e)) => return Err(e.into()),
        };
        applied.push(Applied { op_id: op.op_id.clone(), ok, error });
    }
    let mut rows: Vec<(u64, String, String)> = tx
        .prepare_cached("SELECT seq, entity, entity_id FROM changes WHERE user_id = ?1 AND seq > ?2 ORDER BY seq LIMIT ?3")?
        .query_map(params![dev.user, req.cursor as i64, PAGE as i64 + 1], |r| Ok((r.get::<_, i64>(0)? as u64, r.get(1)?, r.get(2)?)))?
        .collect::<Result<_, _>>()?;
    let more = rows.len() > PAGE;
    rows.truncate(PAGE);
    let next_cursor = rows.last().map_or(req.cursor, |r| r.0);
    let mut changes = Vec::with_capacity(rows.len());
    for (_, entity, id) in rows {
        let fields = store.get(&entity, &id)?.unwrap_or_default();
        changes.push(Record { entity, id, fields });
    }
    let server_hlc = clock.now(now);
    db::save_clock(&tx, &clock)?;
    tx.commit()?;
    Ok(SyncResponse { server_hlc, server_time: now, applied, changes, next_cursor, more })
}

#[derive(Deserialize)]
pub struct Downloads {
    pub book_ids: Vec<String>,
}

/// Story 3: a Device reports which Synced Books it holds a Download of (the whole set, replacing the last report),
/// so the web UI can show how much each Device has downloaded.
pub async fn downloads(State(s): State<Shared>, dev: DeviceAuth, Json(r): Json<Downloads>) -> Result<StatusCode, Error> {
    if r.book_ids.len() > 100_000 || r.book_ids.iter().any(|b| b.is_empty() || b.len() > 160) {
        return Err(Error::bad("bad_request", "book_ids: up to 100000 IDs."));
    }
    s.db(move |c| {
        let tx = c.transaction()?;
        tx.execute("DELETE FROM device_downloads WHERE device_id = ?1", params![dev.id])?;
        {
            let mut ins = tx.prepare("INSERT OR IGNORE INTO device_downloads(device_id, book_id) VALUES (?1, ?2)")?;
            for b in &r.book_ids {
                ins.execute(params![dev.id, b])?;
            }
        }
        tx.commit()?;
        Ok(())
    })
    .await?;
    Ok(StatusCode::NO_CONTENT)
}
