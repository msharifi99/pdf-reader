//! The merge rules (ADR 0003 and PRD D14/D15), written once. The server runs every incoming op through
//! [`apply`]; Devices apply the merged records the server returns with [`merge_fields`].

use crate::hlc::{Clock, Hlc};
use crate::protocol::{Fields, Op, Register};
use crate::schema::{self, Writer, ANNOTATION, BOOK, COLLECTION, COLLECTION_BOOK, PROGRESS, READING_SESSION};
use serde_json::Value;

/// How far ahead of the server's clock an op may be stamped. Further ahead is `clock_ahead`: the Device
/// corrects its clock from `server_time` and re-stamps the op, so a fast clock can't win forever.
pub const MAX_CLOCK_AHEAD_MS: u64 = 10 * 60 * 1000;

#[derive(Clone, Debug, PartialEq, Eq)]
pub enum Reject {
    UnknownEntity,
    UnknownField(String),
    ReadOnlyField(String),
    BadValue(String),
    BadId,
    /// The HLC's device part isn't the sending Device.
    ForeignHlc,
    ClockAhead,
    UnknownBook,
    BookPurged,
}

impl Reject {
    pub fn code(&self) -> &'static str {
        match self {
            Reject::UnknownEntity => "unknown_entity",
            Reject::UnknownField(_) => "unknown_field",
            Reject::ReadOnlyField(_) => "read_only_field",
            Reject::BadValue(_) => "bad_value",
            Reject::BadId => "bad_id",
            Reject::ForeignHlc => "foreign_hlc",
            Reject::ClockAhead => "clock_ahead",
            Reject::UnknownBook => "unknown_book",
            Reject::BookPurged => "book_purged",
        }
    }
}

#[derive(Debug)]
pub enum ApplyError<E> {
    Reject(Reject),
    Store(E),
}

impl<E> From<Reject> for ApplyError<E> {
    fn from(r: Reject) -> Self {
        ApplyError::Reject(r)
    }
}

/// A value that lost a same-field overwrite between two Devices (the web UI's conflict log).
#[derive(Clone, Debug, PartialEq)]
pub struct Conflict {
    pub entity: String,
    pub id: String,
    pub field: String,
    pub loser: Register,
    pub winner: Register,
}

pub enum Scan<'a> {
    All,
    /// Records whose `book_id` field is this Book.
    BookId(&'a str),
    /// Records whose id starts with this prefix.
    IdPrefix(&'a str),
}

/// Record storage for one user. The server implements it on SQLite, tests on [`crate::mem::MemStore`].
pub trait Store {
    type Error;
    fn get(&self, entity: &str, id: &str) -> Result<Option<Fields>, Self::Error>;
    /// Replace a record and put it on the change feed.
    fn put(&mut self, entity: &str, id: &str, fields: &Fields) -> Result<(), Self::Error>;
    fn scan(&self, entity: &str, scan: Scan<'_>) -> Result<Vec<(String, Fields)>, Self::Error>;
    fn conflict(&mut self, c: Conflict) -> Result<(), Self::Error>;
}

/// Device side: merge a server record into the local copy, field by field. Returns whether anything changed.
pub fn merge_fields(local: &mut Fields, incoming: &Fields) -> bool {
    let mut changed = false;
    for (name, reg) in incoming {
        if local.get(name).is_none_or(|cur| reg.hlc > cur.hlc) {
            local.insert(name.clone(), reg.clone());
            changed = true;
        }
    }
    changed
}

pub fn value<'a>(f: &'a Fields, name: &str) -> &'a Value {
    f.get(name).map_or(&Value::Null, |r| &r.value)
}

pub fn is_deleted(f: &Fields) -> bool {
    value(f, "deleted") == &Value::Bool(true)
}

fn valid_id(id: &str, membership: bool) -> bool {
    let ok_chars = id.bytes().all(|b| b.is_ascii_alphanumeric() || b == b'-' || b == b'_' || b == b':');
    let colons = id.bytes().filter(|&b| b == b':').count();
    ok_chars && (1..=160).contains(&id.len()) && colons == usize::from(membership) && !id.starts_with(':') && !id.ends_with(':')
}

/// Trust-boundary checks on one op from `device`.
pub fn validate(op: &Op, device: &str, server_ms: u64) -> Result<(), Reject> {
    let ent = schema::entity(&op.entity).ok_or(Reject::UnknownEntity)?;
    if op.op_id.is_empty() || op.op_id.len() > 100 || !valid_id(&op.id, ent.name == COLLECTION_BOOK) {
        return Err(Reject::BadId);
    }
    if op.fields.is_empty() {
        return Err(Reject::BadValue("no fields".into()));
    }
    for (name, reg) in &op.fields {
        let f = ent.field(name).ok_or_else(|| Reject::UnknownField(name.clone()))?;
        if f.writer != Writer::Device {
            return Err(Reject::ReadOnlyField(name.clone()));
        }
        f.check(&reg.value).map_err(Reject::BadValue)?;
        if reg.hlc.device != device {
            return Err(Reject::ForeignHlc);
        }
        if reg.hlc.wall_ms > server_ms + MAX_CLOCK_AHEAD_MS {
            return Err(Reject::ClockAhead);
        }
    }
    Ok(())
}

/// Server side: validate and merge one Device op, then run the server rules (D14, D15).
pub fn apply<S: Store>(store: &mut S, clock: &mut Clock, now_ms: u64, device: &str, op: &Op) -> Result<(), ApplyError<S::Error>> {
    validate(op, device, now_ms)?;
    let book_id = match op.entity.as_str() {
        BOOK | PROGRESS => Some(op.id.clone()),
        COLLECTION_BOOK => op.id.split_once(':').map(|(_, b)| b.to_string()),
        ANNOTATION | READING_SESSION => match op.fields.get("book_id") {
            Some(r) => Some(r.value.as_str().ok_or(Reject::BadValue("book_id".into()))?.to_string()),
            None => {
                let cur = store.get(&op.entity, &op.id).map_err(ApplyError::Store)?;
                Some(cur.and_then(|f| value(&f, "book_id").as_str().map(String::from)).ok_or(Reject::BadValue("book_id required".into()))?)
            }
        },
        _ => None,
    };
    if let Some(b) = &book_id {
        let book = store.get(BOOK, b).map_err(ApplyError::Store)?.ok_or(Reject::UnknownBook)?;
        if value(&book, "purged") == &Value::Bool(true) {
            return Err(Reject::BookPurged.into());
        }
    }
    write(store, clock, &op.entity, &op.id, &op.fields).map_err(ApplyError::Store)?;
    match op.entity.as_str() {
        COLLECTION => merge_same_name_collections(store, clock, now_ms, &op.id),
        ANNOTATION => merge_duplicate_highlight(store, clock, now_ms, &op.id),
        COLLECTION_BOOK => mirror_membership(store, clock, &op.id, &op.fields),
        _ => Ok(()),
    }
    .map_err(ApplyError::Store)
}

/// Text a person typed: overwriting it from another Device keeps the old value in the conflict log.
const LOGGED_FIELDS: &[&str] = &["note", "label", "title", "author", "series", "name"];

/// Merge registers into a stored record (max HLC per field), logging cross-Device losers.
pub fn write<S: Store>(store: &mut S, clock: &mut Clock, entity: &str, id: &str, incoming: &Fields) -> Result<bool, S::Error> {
    let mut rec = store.get(entity, id)?.unwrap_or_default();
    let mut changed = false;
    for (name, reg) in incoming {
        clock.observe(&reg.hlc);
        let cur = rec.get(name);
        let wins = cur.is_none_or(|c| reg.hlc > c.hlc);
        if let Some(c) = cur {
            let logged = LOGGED_FIELDS.contains(&name.as_str()) && c.hlc.device != reg.hlc.device && c.value != reg.value;
            if logged {
                let (loser, winner) = if wins { (c.clone(), reg.clone()) } else { (reg.clone(), c.clone()) };
                store.conflict(Conflict { entity: entity.into(), id: id.into(), field: name.clone(), loser, winner })?;
            }
        }
        if wins {
            rec.insert(name.clone(), reg.clone());
            changed = true;
        }
    }
    if changed {
        store.put(entity, id, &rec)?;
    }
    Ok(changed)
}

/// A change made by the server itself (uploads, merges, purge), stamped with the server clock.
pub fn server_write<S: Store>(store: &mut S, clock: &mut Clock, now_ms: u64, entity: &str, id: &str, values: &[(&str, Value)]) -> Result<bool, S::Error> {
    let hlc: Hlc = clock.now(now_ms);
    let fields = values.iter().map(|(k, v)| (k.to_string(), Register { value: v.clone(), hlc: hlc.clone() })).collect();
    write(store, clock, entity, id, &fields)
}

/// D14: live collections whose names match case-insensitively become one. The oldest id (UUIDv7 order)
/// survives; the others are deleted with `merged_into`, and their memberships are merged into it.
fn merge_same_name_collections<S: Store>(store: &mut S, clock: &mut Clock, now_ms: u64, id: &str) -> Result<(), S::Error> {
    let Some(rec) = store.get(COLLECTION, id)? else { return Ok(()) };
    let Some(name) = value(&rec, "name").as_str().map(str::to_lowercase) else { return Ok(()) };
    if is_deleted(&rec) {
        return Ok(());
    }
    let mut same: Vec<String> = store
        .scan(COLLECTION, Scan::All)?
        .into_iter()
        .filter(|(_, f)| !is_deleted(f) && value(f, "name").as_str().is_some_and(|n| n.to_lowercase() == name))
        .map(|(i, _)| i)
        .collect();
    if same.len() < 2 {
        return Ok(());
    }
    same.sort();
    let keep = same[0].clone();
    for loser in &same[1..] {
        server_write(store, clock, now_ms, COLLECTION, loser, &[("deleted", Value::Bool(true)), ("merged_into", Value::String(keep.clone()))])?;
        for (mid, m) in store.scan(COLLECTION_BOOK, Scan::IdPrefix(&format!("{loser}:")))? {
            let book = mid.split_once(':').map_or("", |(_, b)| b);
            write(store, clock, COLLECTION_BOOK, &format!("{keep}:{book}"), &m)?;
        }
    }
    Ok(())
}

/// D14, later: a membership change on a merged-away collection also lands on the collection it merged into.
fn mirror_membership<S: Store>(store: &mut S, clock: &mut Clock, id: &str, fields: &Fields) -> Result<(), S::Error> {
    let Some((mut cid, book)) = id.split_once(':').map(|(c, b)| (c.to_string(), b.to_string())) else { return Ok(()) };
    for _ in 0..8 {
        let Some(target) = store.get(COLLECTION, &cid)?.and_then(|c| value(&c, "merged_into").as_str().map(String::from)) else { break };
        write(store, clock, COLLECTION_BOOK, &format!("{target}:{book}"), fields)?;
        cid = target;
    }
    Ok(())
}

/// D15: an exact duplicate highlight (same Book, same anchor) made on another Device merges into the older id.
/// The survivor takes the duplicate's note and label if it has none, so no text is lost.
fn merge_duplicate_highlight<S: Store>(store: &mut S, clock: &mut Clock, now_ms: u64, id: &str) -> Result<(), S::Error> {
    let Some(rec) = store.get(ANNOTATION, id)? else { return Ok(()) };
    let live_highlight = |f: &Fields| !is_deleted(f) && value(f, "kind") == "highlight";
    let Some(book) = value(&rec, "book_id").as_str() else { return Ok(()) };
    if !live_highlight(&rec) || value(&rec, "anchor").is_null() {
        return Ok(());
    }
    let mut dups: Vec<(String, Fields)> = store
        .scan(ANNOTATION, Scan::BookId(book))?
        .into_iter()
        .filter(|(_, f)| live_highlight(f) && value(f, "anchor") == value(&rec, "anchor"))
        .collect();
    if dups.len() < 2 {
        return Ok(());
    }
    dups.sort_by(|a, b| a.0.cmp(&b.0));
    let keep = dups[0].0.clone();
    for (loser, f) in &dups[1..] {
        let kept = store.get(ANNOTATION, &keep)?.unwrap_or_default();
        let carry: Fields = ["note", "label"]
            .iter()
            .filter(|k| value(&kept, k).is_null() && !value(f, k).is_null())
            .map(|k| (k.to_string(), f[*k].clone()))
            .collect();
        if !carry.is_empty() {
            write(store, clock, ANNOTATION, &keep, &carry)?;
        }
        server_write(store, clock, now_ms, ANNOTATION, loser, &[("deleted", Value::Bool(true)), ("merged_into", Value::String(keep.clone()))])?;
    }
    Ok(())
}
