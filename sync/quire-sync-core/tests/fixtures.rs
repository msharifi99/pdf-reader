//! Runs the shared merge fixtures in sync/fixtures/merge/ (the e-ink JUnit tests run the same files).
//! Format: see sync/fixtures/merge/README.md.

use quire_sync_core::mem::MemStore;
use quire_sync_core::merge::{apply, ApplyError, Store};
use quire_sync_core::{Clock, Op, Record};
use serde::Deserialize;
use serde_json::Value;
use std::collections::BTreeMap;

type State = BTreeMap<String, BTreeMap<String, BTreeMap<String, Value>>>;

#[derive(Deserialize)]
struct Fixture {
    server_time: u64,
    #[serde(default)]
    start: Vec<Record>,
    ops: Vec<DeviceOp>,
    expect: State,
    #[serde(default)]
    expect_rejected: BTreeMap<String, String>,
    #[serde(default)]
    expect_conflicts: Vec<ExpectConflict>,
}

#[derive(Deserialize)]
struct DeviceOp {
    device: String,
    op: Op,
}

#[derive(Deserialize, Debug, PartialEq)]
struct ExpectConflict {
    entity: String,
    id: String,
    field: String,
    loser: Value,
    winner: Value,
}

fn run(path: &std::path::Path) -> Result<(), String> {
    let f: Fixture = serde_json::from_str(&std::fs::read_to_string(path).unwrap()).map_err(|e| format!("parse: {e}"))?;
    let mut store = MemStore::default();
    for r in &f.start {
        store.put(&r.entity, &r.id, &r.fields).unwrap();
    }
    let mut clock = Clock::new("server", None, 0);
    let mut rejected = BTreeMap::new();
    for d in &f.ops {
        match apply(&mut store, &mut clock, f.server_time, &d.device, &d.op) {
            Ok(()) => {}
            Err(ApplyError::Reject(r)) => {
                rejected.insert(d.op.op_id.clone(), r.code().to_string());
            }
            Err(ApplyError::Store(e)) => match e {},
        }
    }
    let mut state = State::new();
    for ((e, id), fields) in &store.records {
        state.entry(e.clone()).or_default().insert(id.clone(), fields.iter().map(|(k, r)| (k.clone(), r.value.clone())).collect());
    }
    if state != f.expect {
        return Err(format!("state\n  got:      {}\n  expected: {}", serde_json::to_string(&state).unwrap(), serde_json::to_string(&f.expect).unwrap()));
    }
    if rejected != f.expect_rejected {
        return Err(format!("rejected: got {rejected:?}, expected {:?}", f.expect_rejected));
    }
    let got: Vec<ExpectConflict> = store
        .conflicts
        .iter()
        .map(|c| ExpectConflict { entity: c.entity.clone(), id: c.id.clone(), field: c.field.clone(), loser: c.loser.value.clone(), winner: c.winner.value.clone() })
        .collect();
    let want = f.expect_conflicts; // in the order they happen
    if got != want {
        return Err(format!("conflicts: got {got:?}, expected {want:?}"));
    }
    Ok(())
}

#[test]
fn merge_fixtures() {
    let dir = std::path::Path::new(env!("CARGO_MANIFEST_DIR")).join("../fixtures/merge");
    let mut paths: Vec<_> = std::fs::read_dir(&dir).unwrap().map(|e| e.unwrap().path()).filter(|p| p.extension() == Some("json".as_ref())).collect();
    paths.sort();
    assert!(paths.len() >= 8, "expected the shared fixtures in {dir:?}");
    let failures: Vec<String> = paths.iter().filter_map(|p| run(p).err().map(|e| format!("{}: {e}", p.file_name().unwrap().to_string_lossy()))).collect();
    assert!(failures.is_empty(), "\n{}", failures.join("\n"));
}
