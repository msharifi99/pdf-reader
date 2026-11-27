//! Simulated Devices for convergence tests. A Device edits its local copy offline, queues ops in an
//! outbox and syncs through a [`Transport`]: the in-memory [`MemServer`](crate::mem::MemServer) here,
//! or HTTP against a real quire-server in that crate's tests.

use crate::hlc::Clock;
use crate::mem::{Key, MemStore};
use crate::merge::is_deleted;
use crate::protocol::{Fields, Op, Register, SyncRequest, SyncResponse, MAX_OPS};
use crate::schema::{ANNOTATION, BOOK, COLLECTION, COLLECTION_BOOK, PROGRESS};
use serde_json::{json, Value};
use std::collections::BTreeMap;

/// xorshift64*: deterministic per seed, no dependencies.
pub struct Rng(u64);

impl Rng {
    pub fn new(seed: u64) -> Self {
        Rng(seed.wrapping_mul(0x9E37_79B9_7F4A_7C15) | 1)
    }
    pub fn next_u64(&mut self) -> u64 {
        self.0 ^= self.0 >> 12;
        self.0 ^= self.0 << 25;
        self.0 ^= self.0 >> 27;
        self.0.wrapping_mul(0x2545_F491_4F6C_DD1D)
    }
    pub fn below(&mut self, n: usize) -> usize {
        (self.next_u64() % n as u64) as usize
    }
    pub fn chance(&mut self, percent: u64) -> bool {
        self.next_u64() % 100 < percent
    }
    pub fn pick<'a, T>(&mut self, xs: &'a [T]) -> &'a T {
        &xs[self.below(xs.len())]
    }
}

pub trait Transport {
    /// One `POST /api/v1/sync` round trip for `device` at true time `t_ms`.
    fn sync(&mut self, device: &str, t_ms: u64, req: &SyncRequest) -> Result<SyncResponse, String>;
}

impl Transport for crate::mem::MemServer {
    fn sync(&mut self, device: &str, t_ms: u64, req: &SyncRequest) -> Result<SyncResponse, String> {
        Ok(crate::mem::MemServer::sync(self, device, t_ms, req))
    }
}

pub struct SimDevice {
    pub id: String,
    pub clock: Clock,
    pub store: MemStore,
    pub outbox: Vec<Op>,
    pub cursor: u64,
    /// Every op this Device ever made, for the last-writer-wins check.
    pub issued: Vec<Op>,
    /// How wrong this Device's wall clock is.
    pub skew_ms: i64,
    pub online: bool,
    n: u64,
}

const NAMES: &[&str] = &["Sci-Fi", "sci-fi", "History", "Poetry"];
const COLORS: &[&str] = &["yellow", "green", "blue", "pink"];
const TITLES: &[&str] = &["Moby-Dick", "Moby Dick", "Emma", "Persuasion"];

fn anchors() -> [Value; 3] {
    [
        json!({"quote": {"exact": "Call me Ishmael."}, "start": {"fraction": 0.1, "reflow": {"spine": 2, "quote": "Call me Ishmael."}}}),
        json!({"quote": {"exact": "It is a truth"}, "start": {"fraction": 0.2, "reflow": {"spine": 1, "quote": "It is a truth"}}}),
        json!({"quote": {"exact": "page text"}, "start": {"fraction": 0.5, "fixed": {"page": 3, "y": 0.25}}}),
    ]
}

impl SimDevice {
    pub fn new(id: impl Into<String>, skew_ms: i64) -> Self {
        let id = id.into();
        SimDevice { clock: Clock::new(id.clone(), None, 0), id, store: MemStore::default(), outbox: vec![], cursor: 0, issued: vec![], skew_ms, online: true, n: 0 }
    }

    fn local_ms(&self, t_ms: u64) -> u64 {
        (t_ms as i64 + self.skew_ms).max(0) as u64
    }

    fn ids(&self, entity: &str, live_only: bool) -> Vec<String> {
        self.store.records.iter().filter(|((e, _), f)| e == entity && !(live_only && is_deleted(f))).map(|((_, id), _)| id.clone()).collect()
    }

    /// Make one random local edit: apply it to the local copy and queue it.
    pub fn edit(&mut self, rng: &mut Rng, t_ms: u64) {
        let books: Vec<String> = self.ids(BOOK, false).into_iter().filter(|b| self.store.records[&(BOOK.to_string(), b.clone())].get("purged").is_none_or(|r| r.value != json!(true))).collect();
        if books.is_empty() {
            return;
        }
        self.n += 1;
        let n = self.n;
        let book = rng.pick(&books).clone();
        let roll = rng.below(100);
        let (entity, id, vals): (&str, String, Vec<(&str, Value)>) = match roll {
            0..=14 => (PROGRESS, book.clone(), vec![("position", json!({"fraction": rng.below(1000) as f64 / 1000.0}))]),
            15..=24 => {
                let v = match rng.below(4) {
                    0 => ("title", json!(rng.pick(TITLES))),
                    1 => ("status", json!(rng.pick(&["unread", "reading", "finished"]))),
                    _ => ("deleted", json!(rng.chance(50))),
                };
                (BOOK, book.clone(), vec![v])
            }
            25..=44 => {
                let a = anchors();
                let vals = vec![
                    ("book_id", json!(book)),
                    ("kind", json!("highlight")),
                    ("color", json!(rng.pick(COLORS))),
                    ("anchor", rng.pick(&a).clone()),
                    ("created_at", json!(t_ms)),
                    ("deleted", json!(false)),
                ];
                (ANNOTATION, format!("{}-a{n}", self.id), vals)
            }
            45..=74 => {
                let all = self.ids(ANNOTATION, false);
                if all.is_empty() {
                    return;
                }
                let v = match rng.below(10) {
                    0..=3 => ("note", json!(format!("note {n} from {}", self.id))),
                    4..=5 => ("color", json!(rng.pick(COLORS))),
                    6..=8 => ("deleted", json!(true)),
                    _ => ("deleted", json!(false)), // explicit restore
                };
                (ANNOTATION, rng.pick(&all).clone(), vec![v])
            }
            75..=84 => (COLLECTION, format!("{}-c{n}", self.id), vec![("name", json!(rng.pick(NAMES))), ("deleted", json!(false))]),
            85..=88 => {
                let all = self.ids(COLLECTION, false);
                if all.is_empty() {
                    return;
                }
                let v = if rng.chance(50) { ("name", json!(rng.pick(NAMES))) } else { ("deleted", json!(rng.chance(70))) };
                (COLLECTION, rng.pick(&all).clone(), vec![v])
            }
            _ => {
                let all = self.ids(COLLECTION, false);
                if all.is_empty() {
                    return;
                }
                (COLLECTION_BOOK, format!("{}:{book}", rng.pick(&all)), vec![("member", json!(rng.chance(70)))])
            }
        };
        let hlc = self.clock.now(self.local_ms(t_ms));
        let fields: Fields = vals.into_iter().map(|(k, v)| (k.to_string(), Register { value: v, hlc: hlc.clone() })).collect();
        let op = Op { op_id: format!("{}-op{n}", self.id), entity: entity.into(), id, fields };
        crate::merge::merge_fields(self.store.records.entry((op.entity.clone(), op.id.clone())).or_default(), &op.fields);
        self.outbox.push(op.clone());
        self.issued.push(op);
    }

    /// Push the outbox and pull until `more` is false.
    pub fn sync(&mut self, t: &mut dyn Transport, t_ms: u64) -> Result<(), String> {
        loop {
            let ops: Vec<Op> = self.outbox.iter().take(MAX_OPS).cloned().collect();
            let req = SyncRequest { cursor: self.cursor, hlc: Some(self.clock.last().clone()), ops };
            let res = t.sync(&self.id, t_ms, &req)?;
            for a in &res.applied {
                if !a.ok {
                    return Err(format!("{}: op {} rejected: {:?}", self.id, a.op_id, a.error));
                }
            }
            self.outbox.drain(..req.ops.len());
            self.clock.server_time(res.server_time, self.local_ms(t_ms));
            self.clock.observe(&res.server_hlc);
            for r in &res.changes {
                r.fields.values().for_each(|reg| self.clock.observe(&reg.hlc));
                self.store.merge(r);
            }
            self.cursor = res.next_cursor;
            if !res.more && self.outbox.is_empty() {
                return Ok(());
            }
        }
    }
}

/// Run a random scenario: devices edit offline, go on and off line, and sync now and then. Ends with
/// every Device online and two full sync rounds. `clock` gives true time for each step.
pub fn run(rng: &mut Rng, devices: &mut [SimDevice], t: &mut dyn Transport, steps: usize, clock: &mut dyn FnMut() -> u64) -> Result<(), String> {
    for _ in 0..steps {
        let i = rng.below(devices.len());
        let d = &mut devices[i];
        if rng.chance(5) {
            d.online = !d.online;
        }
        if rng.chance(75) {
            d.edit(rng, clock());
        } else if d.online {
            d.sync(t, clock())?;
        }
    }
    for _ in 0..2 {
        for d in devices.iter_mut() {
            d.online = true;
            d.sync(t, clock())?;
        }
    }
    Ok(())
}

/// Every Device holds exactly the server's records, every register a Device wrote was resolved by
/// last-writer-wins, and nothing deleted came back without an explicit restore.
pub fn check(server: &BTreeMap<Key, Fields>, devices: &[SimDevice]) -> Result<(), String> {
    for d in devices {
        if &d.store.records != server {
            let diff = server.keys().chain(d.store.records.keys()).find(|k| server.get(*k) != d.store.records.get(*k));
            return Err(format!("{} diverged from the server at {diff:?}: server {:?} device {:?}", d.id, diff.and_then(|k| server.get(k)), diff.and_then(|k| d.store.records.get(k))));
        }
    }
    let mut max_delete: BTreeMap<Key, &Register> = BTreeMap::new();
    for op in devices.iter().flat_map(|d| &d.issued) {
        let key = (op.entity.clone(), op.id.clone());
        let rec = server.get(&key).ok_or_else(|| format!("{key:?} missing on the server"))?;
        for (name, reg) in &op.fields {
            let fin = rec.get(name).ok_or_else(|| format!("{key:?}.{name} missing"))?;
            if fin.hlc < reg.hlc || (fin.hlc == reg.hlc && fin.value != reg.value) {
                return Err(format!("{key:?}.{name}: final {fin:?} does not win over written {reg:?}"));
            }
            if name == "deleted" && reg.value == json!(true) && max_delete.get(&key).is_none_or(|m| m.hlc < reg.hlc) {
                max_delete.insert(key.clone(), reg);
            }
        }
    }
    for (key, del) in max_delete {
        let fin = &server[&key]["deleted"];
        if fin.value != json!(true) && fin.hlc <= del.hlc {
            return Err(format!("{key:?} came back after delete {del:?}"));
        }
    }
    Ok(())
}
