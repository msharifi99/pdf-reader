//! In-memory [`Store`] and a reference server built on it. Used by the merge fixtures, the convergence
//! property test, and as the shape the SQLite server must match.

use crate::hlc::Clock;
use crate::merge::{self, ApplyError, Conflict, Scan, Store};
use crate::protocol::{Applied, Fields, Record, SyncRequest, SyncResponse, MAX_OPS, PAGE};
use serde_json::Value;
use std::collections::BTreeMap;
use std::convert::Infallible;

pub type Key = (String, String);

#[derive(Clone, Debug, Default)]
pub struct MemStore {
    pub records: BTreeMap<Key, Fields>,
    /// Change-feed position of each record (the last `put`).
    pub seq: BTreeMap<Key, u64>,
    pub next_seq: u64,
    pub conflicts: Vec<Conflict>,
}

impl Store for MemStore {
    type Error = Infallible;
    fn get(&self, entity: &str, id: &str) -> Result<Option<Fields>, Infallible> {
        Ok(self.records.get(&(entity.to_string(), id.to_string())).cloned())
    }
    fn put(&mut self, entity: &str, id: &str, fields: &Fields) -> Result<(), Infallible> {
        let k = (entity.to_string(), id.to_string());
        self.next_seq += 1;
        self.seq.insert(k.clone(), self.next_seq);
        self.records.insert(k, fields.clone());
        Ok(())
    }
    fn scan(&self, entity: &str, scan: Scan<'_>) -> Result<Vec<(String, Fields)>, Infallible> {
        Ok(self
            .records
            .iter()
            .filter(|((e, id), f)| {
                e == entity
                    && match scan {
                        Scan::All => true,
                        Scan::BookId(b) => merge::value(f, "book_id").as_str() == Some(b),
                        Scan::IdPrefix(p) => id.starts_with(p),
                    }
            })
            .map(|((_, id), f)| (id.clone(), f.clone()))
            .collect())
    }
    fn conflict(&mut self, c: Conflict) -> Result<(), Infallible> {
        self.conflicts.push(c);
        Ok(())
    }
}

impl MemStore {
    /// Device side: merge one server record. Returns whether it changed anything.
    pub fn merge(&mut self, r: &Record) -> bool {
        merge::merge_fields(self.records.entry((r.entity.clone(), r.id.clone())).or_default(), &r.fields)
    }

    /// One page of the change feed after `cursor`: `(records, next_cursor, more)`.
    pub fn changes_since(&self, cursor: u64, limit: usize) -> (Vec<Record>, u64, bool) {
        let mut after: Vec<(&u64, &Key)> = self.seq.iter().filter(|(_, s)| **s > cursor).map(|(k, s)| (s, k)).collect();
        after.sort();
        let more = after.len() > limit;
        after.truncate(limit);
        let next = after.last().map_or(cursor, |(s, _)| **s);
        let recs = after
            .into_iter()
            .map(|(_, (e, id))| Record { entity: e.clone(), id: id.clone(), fields: self.records[&(e.clone(), id.clone())].clone() })
            .collect();
        (recs, next, more)
    }
}

/// The reference server: the same request handling as `POST /api/v1/sync`, without HTTP or SQLite.
pub struct MemServer {
    pub store: MemStore,
    pub clock: Clock,
}

impl Default for MemServer {
    fn default() -> Self {
        MemServer { store: MemStore::default(), clock: Clock::new("server", None, 0) }
    }
}

impl MemServer {
    /// Create a Synced Book as an upload would.
    pub fn add_book(&mut self, id: &str, now_ms: u64) {
        let vals = [("sha256", Value::from(format!("sha-{id}"))), ("size", Value::from(1)), ("format", Value::from("epub")), ("title", Value::from(id))];
        merge::server_write(&mut self.store, &mut self.clock, now_ms, crate::schema::BOOK, id, &vals).unwrap();
    }

    pub fn sync(&mut self, device: &str, now_ms: u64, req: &SyncRequest) -> SyncResponse {
        assert!(req.ops.len() <= MAX_OPS);
        if let Some(h) = &req.hlc {
            self.clock.observe(h);
        }
        let applied = req
            .ops
            .iter()
            .map(|op| match merge::apply(&mut self.store, &mut self.clock, now_ms, device, op) {
                Ok(()) => Applied { op_id: op.op_id.clone(), ok: true, error: None },
                Err(ApplyError::Reject(r)) => Applied { op_id: op.op_id.clone(), ok: false, error: Some(r.code().into()) },
                Err(ApplyError::Store(e)) => match e {},
            })
            .collect();
        let (changes, next_cursor, more) = self.store.changes_since(req.cursor, PAGE);
        SyncResponse { server_hlc: self.clock.now(now_ms), server_time: now_ms, applied, changes, next_cursor, more }
    }
}
