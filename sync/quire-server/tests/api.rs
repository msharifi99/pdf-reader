//! Server integration tests through the HTTP API (PRD "Testing Decisions"): pairing and revocation,
//! idempotent retries, paging, chunked uploads, dedupe, bad hashes, Range downloads, covers, Trash.

mod common;

use common::{bytes, call, pdf, start};
use quire_sync_core::protocol::{Op, Register, SyncRequest, CHUNK_SIZE};
use quire_sync_core::{Clock, Fields};
use serde_json::{json, Value};

fn op(clock: &mut Clock, op_id: &str, entity: &str, id: &str, vals: &[(&str, Value)]) -> Op {
    let hlc = clock.now(quire_server::now_ms());
    let fields: Fields = vals.iter().map(|(k, v)| (k.to_string(), Register { value: v.clone(), hlc: hlc.clone() })).collect();
    Op { op_id: op_id.into(), entity: entity.into(), id: id.into(), fields }
}

fn push(s: &common::Server, token: &str, ops: Vec<Op>) -> quire_sync_core::protocol::SyncResponse {
    s.sync(token, &SyncRequest { cursor: u64::MAX >> 1, hlc: None, ops }).unwrap()
}

#[test]
fn healthz_and_web_ui_needs_sign_in() {
    let s = start();
    assert_eq!(call("GET", &format!("{}/healthz", s.url), None, None), (200, Value::String("ok".into())));
    let (st, page) = call("GET", &format!("{}/", s.url), None, None);
    assert_eq!(st, 200);
    assert!(page.as_str().unwrap().contains("Admin token"));
    assert_eq!(call("POST", &format!("{}/pairing-codes", s.url), None, None).0, 401);
    assert!(s.pairing_code().len() == 9);
}

#[test]
fn pairing_and_revocation() {
    let s = start();
    let code = s.pairing_code();
    let pair = |code: &str| call("POST", &format!("{}/api/v1/pair", s.url), None, Some(&json!({"code": code, "device_name": "Fidibook", "kind": "eink"})));
    let (st, v) = pair(&code.to_lowercase().replace('-', " "));
    assert_eq!(st, 200, "codes are case- and dash-insensitive: {v}");
    let token = v["token"].as_str().unwrap().to_string();
    assert_eq!(pair(&code).0, 401, "a code works once");
    assert_eq!(pair("ABCD-EFGH").0, 401);
    assert!(s.sync(&token, &SyncRequest::default()).is_ok());
    assert!(s.sync("not-a-token", &SyncRequest::default()).unwrap_err().contains("401"));

    // Revoke from the web UI; the next request fails.
    let id = v["device_id"].as_str().unwrap();
    let res = ureq::AgentBuilder::new().redirects(0).build().post(&format!("{}/devices/{id}/revoke", s.url)).set("Cookie", &s.login()).call().unwrap();
    assert_eq!(res.status(), 303);
    assert!(s.sync(&token, &SyncRequest::default()).unwrap_err().contains("401"));
}

#[test]
fn pairing_is_rate_limited() {
    let s = start();
    let attempt = || call("POST", &format!("{}/api/v1/pair", s.url), None, Some(&json!({"code": "WRONGCOD", "device_name": "x", "kind": "eink"}))).0;
    let codes: Vec<u16> = (0..6).map(|_| attempt()).collect();
    assert_eq!(codes, [401, 401, 401, 401, 401, 429]);
}

#[test]
fn only_failures_count_toward_the_limits() {
    let s = start();
    for i in 0..8 {
        s.pair(&format!("Device {i}")); // signs in and pairs each time
    }
    let wrong = || ureq::AgentBuilder::new().redirects(0).build().post(&format!("{}/login", s.url)).send_form(&[("token", "wrong")]).map_or_else(|e| e.into_response().map_or(0, |r| r.status()), |r| r.status());
    let codes: Vec<u16> = (0..6).map(|_| wrong()).collect();
    assert_eq!(codes, [401, 401, 401, 401, 401, 429]);
}

#[test]
fn ops_retry_idempotently_and_feed_pages() {
    let s = start();
    let (dev, token) = s.pair("Desktop");
    let book = s.upload(&token, &pdf("paging", 10), "Paging");
    let mut clock = Clock::new(dev.clone(), None, 0);

    let note = op(&mut clock, "op-1", "annotation", "a-1", &[("book_id", json!(book)), ("kind", json!("note")), ("note", json!("hello"))]);
    let first = s.sync(&token, &SyncRequest { cursor: 0, hlc: None, ops: vec![note.clone()] }).unwrap();
    assert!(first.applied[0].ok);
    // A retry after a lost response is harmless: nothing new appears on the feed.
    let again = s.sync(&token, &SyncRequest { cursor: first.next_cursor, hlc: None, ops: vec![note] }).unwrap();
    assert!(again.applied[0].ok);
    assert!(again.changes.is_empty(), "{:?}", again.changes);

    // 1200 annotations, then a new Device pulls them in pages of at most 500.
    for batch in 0..3 {
        let ops = (0..400).map(|i| op(&mut clock, &format!("b{batch}-{i}"), "annotation", &format!("p-{batch}-{i}"), &[("book_id", json!(book)), ("kind", json!("bookmark"))])).collect();
        assert!(push(&s, &token, ops).applied.iter().all(|a| a.ok));
    }
    let (_, other) = s.pair("Phone");
    let (mut cursor, mut pages, mut seen) = (0, 0, std::collections::BTreeSet::new());
    loop {
        let r = s.sync(&other, &SyncRequest { cursor, hlc: None, ops: vec![] }).unwrap();
        assert!(r.changes.len() <= 500);
        seen.extend(r.changes.iter().map(|c| c.id.clone()));
        cursor = r.next_cursor;
        pages += 1;
        if !r.more {
            break;
        }
    }
    assert_eq!(pages, 3);
    assert_eq!(seen.len(), 1 + 1 + 1200, "the book, a-1 and the bookmarks");

    // Invalid ops are rejected one by one; the rest still apply.
    let bad = op(&mut Clock::new("someone-else", None, 0), "bad-1", "annotation", "a-1", &[("note", json!("spoof"))]);
    let good = op(&mut clock, "ok-1", "annotation", "a-1", &[("note", json!("edited"))]);
    let r = push(&s, &token, vec![bad, good]);
    assert_eq!((r.applied[0].ok, r.applied[0].error.as_deref(), r.applied[1].ok), (false, Some("foreign_hlc"), true));
}

#[test]
fn chunked_upload_resume_dedupe_and_range() {
    let s = start();
    let (_, token) = s.pair("Desktop");
    let data = pdf("big", CHUNK_SIZE as usize + 1000); // two chunks
    let sha = quire_server::sha256_hex(&data);
    let begin = || call("POST", &format!("{}/api/v1/uploads", s.url), Some(&token), Some(&json!({"sha256": sha, "size": data.len(), "metadata": {"title": "Big"}})));
    let (_, v) = begin();
    let id = v["upload_id"].as_str().unwrap().to_string();
    let chunk = |n: usize, body: &[u8]| bytes("PUT", &format!("{}/api/v1/uploads/{id}/chunks/{n}", s.url), &token, body, &[]).0;
    let cs = CHUNK_SIZE as usize;
    assert_eq!(chunk(1, &data[cs..]), 204);
    assert_eq!(chunk(0, &data[..10]), 400, "wrong chunk length");
    assert_eq!(call("POST", &format!("{}/api/v1/uploads/{id}/complete", s.url), Some(&token), None).0, 409);
    // Connection dropped; starting again resumes the same upload.
    let (_, v) = begin();
    assert_eq!((v["upload_id"].as_str(), v["received"].clone()), (Some(id.as_str()), json!([1])));
    assert_eq!(chunk(0, &data[..cs]), 204);
    assert_eq!(chunk(0, &data[..cs]), 204, "any chunk can be re-sent");
    let (st, v) = call("POST", &format!("{}/api/v1/uploads/{id}/complete", s.url), Some(&token), None);
    assert_eq!(st, 200, "{v}");
    let book = v["book_id"].as_str().unwrap().to_string();

    // The same file again links to the existing book without uploading.
    assert_eq!(begin().1, json!({"book_id": book}));
    assert_eq!(s.upload(&token, &data, "Other title"), book);

    let url = format!("{}/api/v1/books/{book}/file", s.url);
    let (st, part, h) = bytes("GET", &url, &token, &[], &[("Range", "bytes=100-199")]);
    assert_eq!((st, part.as_slice()), (206, &data[100..200]));
    assert_eq!(h["content-range"], format!("bytes 100-199/{}", data.len()));
    let (st, all, _) = bytes("GET", &url, &token, &[], &[]);
    assert_eq!((st, quire_server::sha256_hex(&all)), (200, sha));
    assert_eq!(bytes("GET", &url, "nope", &[], &[]).0, 401);

    // The new book is on the change feed with its server fields.
    let r = s.sync(&token, &SyncRequest::default()).unwrap();
    let rec = r.changes.iter().find(|c| c.id == book).unwrap();
    assert_eq!((rec.fields["title"].value.clone(), rec.fields["format"].value.clone(), rec.fields["size"].value.clone()), (json!("Big"), json!("pdf"), json!(data.len())));
}

#[test]
fn bad_hash_and_unknown_formats_are_rejected() {
    let s = start();
    let (_, token) = s.pair("Desktop");
    let send = |declared: &[u8], actual: &[u8]| {
        let (_, v) = call("POST", &format!("{}/api/v1/uploads", s.url), Some(&token), Some(&json!({"sha256": quire_server::sha256_hex(declared), "size": actual.len()})));
        let id = v["upload_id"].as_str().unwrap().to_string();
        assert_eq!(bytes("PUT", &format!("{}/api/v1/uploads/{id}/chunks/0", s.url), &token, actual, &[]).0, 204);
        let res = call("POST", &format!("{}/api/v1/uploads/{id}/complete", s.url), Some(&token), None);
        (res.0, res.1["error"].clone(), call("POST", &format!("{}/api/v1/uploads/{id}/complete", s.url), Some(&token), None).0)
    };
    let good = pdf("good", 50);
    let mut evil = good.clone();
    evil[60] = b'x';
    assert_eq!(send(&good, &evil), (422, json!("hash_mismatch"), 404), "rejected and discarded");
    let junk = b"just some text, not a book".to_vec();
    assert_eq!(send(&junk, &junk), (415, json!("unsupported_format"), 404));
    assert_eq!(call("POST", &format!("{}/api/v1/uploads", s.url), Some(&token), Some(&json!({"sha256": "../../etc", "size": 3}))).0, 400);
    assert_eq!(call("POST", &format!("{}/api/v1/uploads/..%2F..%2Fdb/complete", s.url), Some(&token), None).0, 404);
}

#[test]
fn covers_are_versioned() {
    let s = start();
    let (_, token) = s.pair("Desktop");
    let book = s.upload(&token, &pdf("cover", 5), "Covered");
    let url = format!("{}/api/v1/books/{book}/cover", s.url);
    assert_eq!(bytes("GET", &url, &token, &[], &[]).0, 404);
    let png1 = b"\x89PNG\r\n\x1a\nfirst".to_vec();
    let png2 = b"\x89PNG\r\n\x1a\nsecond".to_vec();
    assert_eq!(bytes("PUT", &url, &token, b"not an image", &[]).0, 415);
    let (st, body, _) = bytes("PUT", &url, &token, &png1, &[]);
    assert_eq!((st, serde_json::from_slice::<Value>(&body).unwrap()), (200, json!({"cover_rev": 1})));
    bytes("PUT", &url, &token, &png2, &[]);
    let (st, got, h) = bytes("GET", &format!("{url}?rev=2"), &token, &[], &[]);
    assert_eq!((st, got, h["content-type"].as_str()), (200, png2.clone(), "image/png"));
    assert!(h["cache-control"].contains("immutable"));
    assert_eq!(bytes("GET", &url, &token, &[], &[]).1, png2, "no rev: the current cover");
}

#[test]
fn trash_restore_purge_and_a_device_returning_after_purge() {
    let s = start();
    let (pc, token) = s.pair("Desktop");
    let (eink, eink_token) = s.pair("Fidibook");
    let data = pdf("trash", 20);
    let book = s.upload(&token, &data, "Trashed");
    let mut clock = Clock::new(pc, None, 0);
    let mut eclock = Clock::new(eink, None, 0);
    let state = s.state.as_ref().unwrap();
    let rt = tokio::runtime::Runtime::new().unwrap();
    let purge = |days: u64| rt.block_on(quire_server::files::maintenance(state, quire_server::now_ms() + days * 86_400_000)).unwrap();

    // The e-reader syncs, then goes offline.
    let r = s.sync(&eink_token, &SyncRequest::default()).unwrap();
    let cursor = r.next_cursor;

    push(&s, &token, vec![op(&mut clock, "t1", "book", &book, &[("deleted", json!(true))])]);
    push(&s, &token, vec![op(&mut clock, "t2", "book", &book, &[("deleted", json!(false))])]);
    assert_eq!(purge(31), 0, "restored books are not purged");
    push(&s, &token, vec![op(&mut clock, "t3", "book", &book, &[("deleted", json!(true))])]);
    assert_eq!(purge(29), 0, "within 30 days");
    assert_eq!(bytes("GET", &format!("{}/api/v1/books/{book}/file", s.url), &token, &[], &[]).0, 200, "still downloadable from Trash");
    assert_eq!(purge(31), 1);
    assert_eq!(bytes("GET", &format!("{}/api/v1/books/{book}/file", s.url), &token, &[], &[]).0, 404);

    // The e-reader comes back with an annotation made offline on the purged book.
    let late = op(&mut eclock, "late", "annotation", "e-1", &[("book_id", json!(book)), ("kind", json!("highlight"))]);
    let r = s.sync(&eink_token, &SyncRequest { cursor, hlc: None, ops: vec![late] }).unwrap();
    assert_eq!(r.applied[0].error.as_deref(), Some("book_purged"));
    let rec = r.changes.iter().find(|c| c.id == book).unwrap();
    assert_eq!((rec.fields["purged"].value.clone(), rec.fields["deleted"].value.clone()), (json!(true), json!(true)));

    // The file can be added again later; it becomes a new Synced Book.
    let again = s.upload(&token, &data, "Back");
    assert_ne!(again, book);
}

#[test]
fn events_ping_other_devices_after_a_change() {
    let s = start();
    let (_, listener) = s.pair("Desktop");
    let (dev, writer) = s.pair("Fidibook");
    let res = ureq::get(&format!("{}/api/v1/events", s.url)).set("Authorization", &format!("Bearer {listener}")).call().unwrap();
    assert_eq!(res.header("content-type"), Some("text/event-stream"));
    let (tx, rx) = std::sync::mpsc::channel();
    std::thread::spawn(move || {
        use std::io::BufRead;
        for line in std::io::BufReader::new(res.into_reader()).lines() {
            if tx.send(line.unwrap_or_default()).is_err() {
                break;
            }
        }
    });
    std::thread::sleep(std::time::Duration::from_millis(200));
    let mut clock = Clock::new(dev, None, 0);
    push(&s, &writer, vec![op(&mut clock, "o1", "collection", "c1", &[("name", json!("Novels"))])]);
    let deadline = std::time::Instant::now() + std::time::Duration::from_secs(5);
    let got = std::iter::from_fn(|| rx.recv_timeout(deadline.saturating_duration_since(std::time::Instant::now())).ok()).any(|l| l == "event: changed");
    assert!(got, "a changed event arrives");
    assert_eq!(call("GET", &format!("{}/api/v1/events", s.url), Some("nope"), None).0, 401);
}
