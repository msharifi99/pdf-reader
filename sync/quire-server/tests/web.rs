//! Web UI (phase 4) through HTTP, as a browser would use it: upload, metadata, collections, Trash, the conflict log,
//! highlight export, the Devices' download report and the nightly backup. Every web edit must reach Devices by sync.

mod common;

use common::{bytes, call, pdf, start, Server};
use quire_sync_core::protocol::{Op, Record, Register, SyncRequest};
use quire_sync_core::{Clock, Fields};
use serde_json::{json, Value};

fn agent() -> ureq::Agent {
    ureq::AgentBuilder::new().redirects(0).build()
}

fn status(r: Result<ureq::Response, ureq::Error>) -> (u16, String) {
    match r {
        Ok(r) | Err(ureq::Error::Status(_, r)) => (r.status(), r.into_string().unwrap_or_default()),
        Err(e) => panic!("{e}"),
    }
}

/// GET a page with the session cookie.
fn get(s: &Server, cookie: &str, path: &str) -> (u16, String) {
    status(agent().get(&format!("{}{path}", s.url)).set("Cookie", cookie).call())
}

/// POST a form with the session cookie; expects the redirect back.
fn form(s: &Server, cookie: &str, path: &str, fields: &[(&str, &str)]) {
    let (st, body) = status(agent().post(&format!("{}{path}", s.url)).set("Cookie", cookie).send_form(fields));
    assert_eq!(st, 303, "POST {path}: {body}");
}

/// Upload like the page's script: start, 1-byte-short final chunk sizes and all.
fn web_upload(s: &Server, cookie: &str, name: &str, data: &[u8]) -> String {
    let (st, v) = status(agent().post(&format!("{}/uploads", s.url)).set("Cookie", cookie).send_json(json!({"size": data.len(), "name": name})));
    assert_eq!(st, 200, "{v}");
    let v: Value = serde_json::from_str(&v).unwrap();
    let id = v["upload_id"].as_str().unwrap();
    let cs = v["chunk_size"].as_u64().unwrap() as usize;
    for (n, c) in data.chunks(cs).enumerate() {
        let (st, b) = status(agent().put(&format!("{}/uploads/{id}/chunks/{n}", s.url)).set("Cookie", cookie).send_bytes(c));
        assert_eq!(st, 204, "{b}");
    }
    let (st, v) = status(agent().post(&format!("{}/uploads/{id}/complete", s.url)).set("Cookie", cookie).call());
    assert_eq!(st, 200, "{v}");
    serde_json::from_str::<Value>(&v).unwrap()["book_id"].as_str().unwrap().into()
}

fn pull(s: &Server, token: &str) -> Vec<Record> {
    let mut out = vec![];
    let mut cursor = 0;
    loop {
        let r = s.sync(token, &SyncRequest { cursor, hlc: None, ops: vec![] }).unwrap();
        out.extend(r.changes);
        cursor = r.next_cursor;
        if !r.more {
            return out;
        }
    }
}

fn find<'a>(recs: &'a [Record], entity: &str, id: &str) -> &'a Fields {
    &recs.iter().rev().find(|r| r.entity == entity && r.id == id).unwrap_or_else(|| panic!("{entity} {id} not synced")).fields
}

fn op(clock: &mut Clock, op_id: &str, entity: &str, id: &str, vals: &[(&str, Value)]) -> Op {
    let hlc = clock.now(quire_server::now_ms());
    Op { op_id: op_id.into(), entity: entity.into(), id: id.into(), fields: vals.iter().map(|(k, v)| (k.to_string(), Register { value: v.clone(), hlc: hlc.clone() })).collect() }
}

#[test]
fn pages_need_sign_in() {
    let s = start();
    for path in ["/books/x", "/trash", "/collections", "/conflicts", "/devices"] {
        let (st, _) = status(agent().get(&format!("{}{path}", s.url)).call());
        assert_eq!(st, 303, "{path} redirects to sign in");
    }
    for path in ["/books/x/highlights.md", "/books/x/file", "/books/x/cover"] {
        assert_eq!(status(agent().get(&format!("{}{path}", s.url)).call()).0, 401, "{path}");
    }
    assert_eq!(status(agent().post(&format!("{}/uploads", s.url)).send_json(json!({"size": 1, "name": "a.pdf"}))).0, 401);
    assert_eq!(status(agent().post(&format!("{}/collections", s.url)).send_form(&[("name", "x")])).0, 401);
}

#[test]
fn drop_a_file_edit_it_and_every_device_sees_it() {
    let s = start();
    let cookie = s.login();
    let (_, token) = s.pair("Desktop");
    let data = pdf("web-upload", 50);
    let book = web_upload(&s, &cookie, "The_Left_Hand.pdf", &data);
    assert_eq!(web_upload(&s, &cookie, "copy.pdf", &data), book, "the same file is never stored twice");

    let (_, lib) = get(&s, &cookie, "/");
    assert!(lib.contains("The Left Hand") && lib.contains("1 book"), "title from the file name");
    let recs = pull(&s, &token);
    let f = find(&recs, "book", &book);
    assert_eq!((f["title"].value.clone(), f["format"].value.clone()), (json!("The Left Hand"), json!("pdf")));

    // Edit the metadata: only changed fields become ops, and the Device gets them.
    form(&s, &cookie, &format!("/books/{book}"), &[("title", "The Left Hand of Darkness"), ("author", "Ursula K. Le Guin"), ("series", "Hainish"), ("series_index", "4"), ("status", "reading")]);
    let f = find(&pull(&s, &token), "book", &book).clone();
    assert_eq!(f["title"].value, json!("The Left Hand of Darkness"));
    assert_eq!((f["series_index"].value.clone(), f["status"].value.clone()), (json!(4.0), json!("reading")));
    assert_eq!(get(&s, &cookie, "/?q=darkness").1.matches("/books/").count(), 1, "search by title");
    assert!(get(&s, &cookie, "/?q=tolkien").1.contains("Nothing matches"));

    // The file downloads with a readable name, and a cover set from the web reaches Devices.
    let (st, body, hs) = bytes("GET", &format!("{}/books/{book}/file", s.url), "", &[], &[("Cookie", &cookie)]);
    assert_eq!((st, body), (200, data));
    assert!(hs["content-disposition"].contains("The%20Left%20Hand%20of%20Darkness.pdf"), "{hs:?}");
    let png = b"\x89PNG\r\n\x1a\n\0\0\0\rIHDR\0\0\0\x01\0\0\0\x01\x08\x06\0\0\0\x1f\x15\xc4\x89";
    let (st, v, _) = bytes("PUT", &format!("{}/books/{book}/cover", s.url), "", png, &[("Cookie", &cookie)]);
    assert_eq!(st, 200, "{}", String::from_utf8_lossy(&v));
    assert_eq!(find(&pull(&s, &token), "book", &book)["cover_rev"].value, json!(1));
    assert!(get(&s, &cookie, "/").1.contains(&format!("/books/{book}/cover?rev=1")));
}

#[test]
fn collections_trash_and_restore_from_the_web() {
    let s = start();
    let cookie = s.login();
    let (_, token) = s.pair("Fidibook");
    let a = s.upload(&token, &pdf("a", 10), "Alpha");
    let b = s.upload(&token, &pdf("b", 10), "Beta");

    form(&s, &cookie, "/collections", &[("name", "Sci-fi")]);
    let recs = pull(&s, &token);
    let coll = recs.iter().find(|r| r.entity == "collection").expect("collection synced").id.clone();
    form(&s, &cookie, &format!("/books/{a}/collections"), &[(&format!("c_{coll}"), "on")]);
    assert_eq!(find(&pull(&s, &token), "collection_book", &format!("{coll}:{a}"))["member"].value, json!(true));
    let (_, page) = get(&s, &cookie, &format!("/?c={coll}"));
    assert!(page.contains("Alpha") && !page.contains("Beta"), "filter by collection");
    assert!(get(&s, &cookie, "/collections").1.contains("<td>1</td>"));

    // Unchecking removes it; renaming and deleting sync too.
    form(&s, &cookie, &format!("/books/{a}/collections"), &[]);
    assert_eq!(find(&pull(&s, &token), "collection_book", &format!("{coll}:{a}"))["member"].value, json!(false));
    form(&s, &cookie, &format!("/collections/{coll}/rename"), &[("name", "Science fiction")]);
    assert_eq!(find(&pull(&s, &token), "collection", &coll)["name"].value, json!("Science fiction"));
    form(&s, &cookie, &format!("/collections/{coll}/delete"), &[]);
    assert_eq!(find(&pull(&s, &token), "collection", &coll)["deleted"].value, json!(true));

    // Trash on every Device, listed with days left, restorable.
    form(&s, &cookie, &format!("/books/{b}/trash"), &[]);
    assert_eq!(find(&pull(&s, &token), "book", &b)["deleted"].value, json!(true));
    let (_, trash) = get(&s, &cookie, "/trash");
    assert!(trash.contains("Beta") && trash.contains("30 days"), "{trash}");
    assert!(!get(&s, &cookie, "/").1.contains("Beta"), "trashed books leave the Library");
    form(&s, &cookie, &format!("/books/{b}/restore"), &[]);
    assert_eq!(find(&pull(&s, &token), "book", &b)["deleted"].value, json!(false));
    assert!(get(&s, &cookie, "/trash").1.contains("The Trash is empty"));
}

#[test]
fn conflict_log_shows_the_replaced_text() {
    let s = start();
    let cookie = s.login();
    let (pc, pc_token) = s.pair("Desktop");
    let (eink, eink_token) = s.pair("Fidibook");
    let book = s.upload(&pc_token, &pdf("c", 10), "Book");
    let (mut c1, mut c2) = (Clock::new(pc, None, 0), Clock::new(eink, None, 0));
    let note = |c: &mut Clock, id: &str, text: &str| op(c, id, "annotation", "n-1", &[("book_id", json!(book)), ("kind", json!("highlight")), ("note", json!(text))]);
    let first = note(&mut c2, "e1", "written on the e-reader");
    std::thread::sleep(std::time::Duration::from_millis(5));
    let later = note(&mut c1, "p1", "written on the PC");
    s.sync(&pc_token, &SyncRequest { cursor: 0, hlc: None, ops: vec![later] }).unwrap();
    s.sync(&eink_token, &SyncRequest { cursor: 0, hlc: None, ops: vec![first] }).unwrap();
    let (_, log) = get(&s, &cookie, "/conflicts");
    assert!(log.contains("written on the PC") && log.contains("written on the e-reader") && log.contains("Note in Book"), "{log}");
    assert!(log.find("written on the PC").unwrap() < log.find("written on the e-reader").unwrap(), "kept, then replaced");
}

#[test]
fn highlights_export_as_the_apps_markdown() {
    let s = start();
    let cookie = s.login();
    let (pc, token) = s.pair("Desktop");
    let book = s.upload(&token, &pdf("h", 10), "Dune");
    let mut c = Clock::new(pc, None, 0);
    let anchor = |page: i64, quote: &str| json!({"start": {"fraction": 0.5, "fixed": {"page": page, "x": 0.1, "y": 0.2}}, "end": {"fraction": 0.5}, "quote": {"exact": quote}});
    let ops = vec![
        op(&mut c, "b", "book", &book, &[("author", json!("Frank Herbert"))]),
        op(&mut c, "h2", "annotation", "h2", &[("book_id", json!(book)), ("kind", json!("highlight")), ("color", json!("green")), ("anchor", anchor(41, "Fear is the mind-killer.")), ("note", json!("Litany"))]),
        op(&mut c, "h1", "annotation", "h1", &[("book_id", json!(book)), ("kind", json!("highlight")), ("color", json!("yellow")), ("anchor", anchor(2, "A beginning is the time"))]),
        op(&mut c, "bm", "annotation", "bm", &[("book_id", json!(book)), ("kind", json!("bookmark")), ("label", json!("Arrakis")), ("anchor", anchor(99, ""))]),
    ];
    let r = s.sync(&token, &SyncRequest { cursor: 0, hlc: None, ops }).unwrap();
    assert!(r.applied.iter().all(|a| a.ok), "{:?}", r.applied);
    let (st, md) = get(&s, &cookie, &format!("/books/{book}/highlights.md"));
    assert_eq!(st, 200);
    let body = md.split("---\n").nth(2).unwrap();
    assert!(md.starts_with("---\ntitle: \"Dune\"\nauthor: \"Frank Herbert\"\nformat: pdf\nexported: "), "{md}");
    assert_eq!(
        body,
        "\n# Dune\n\n*Frank Herbert*\n\n> A beginning is the time\n\np. 3 · #highlight/yellow\n\n> Fear is the mind-killer.\n\nLitany\n\np. 42 · #highlight/green\n\n- **Bookmark**: Arrakis · p. 100\n"
    );
    assert!(get(&s, &cookie, &format!("/books/{book}")).1.contains("Fear is the mind-killer."));
}

#[test]
fn devices_report_downloads_and_backups_run_nightly() {
    let s = start();
    let cookie = s.login();
    let (_, token) = s.pair("Fidibook");
    let a = s.upload(&token, &pdf("d1", 1000), "One");
    let b = s.upload(&token, &pdf("d2", 2000), "Two");
    let (st, v) = call("PUT", &format!("{}/api/v1/downloads", s.url), Some(&token), Some(&json!({"book_ids": [a, b]})));
    assert_eq!(st, 204, "{v}");
    let (_, devices) = get(&s, &cookie, "/devices");
    assert!(devices.contains("2 books · 4 KB") && !devices.contains("Web UI"), "{devices}");
    call("PUT", &format!("{}/api/v1/downloads", s.url), Some(&token), Some(&json!({"book_ids": [a]})));
    assert!(get(&s, &cookie, "/devices").1.contains("1 book · 2 KB"), "a report replaces the last one");
    assert_eq!(call("PUT", &format!("{}/api/v1/downloads", s.url), None, Some(&json!({"book_ids": []}))).0, 401);

    let state = s.state.as_ref().unwrap();
    let rt = tokio::runtime::Runtime::new().unwrap();
    let now = quire_server::now_ms();
    // The server already took today's snapshot when it started.
    for day in 1..10 {
        rt.block_on(quire_server::backup(state, now + day * 86_400_000)).unwrap().expect("one snapshot per day");
    }
    assert!(rt.block_on(quire_server::backup(state, now + 9 * 86_400_000)).unwrap().is_none(), "once a day");
    let kept: Vec<_> = std::fs::read_dir(state.cfg.data.join("db").join("backups")).unwrap().flatten().collect();
    assert_eq!(kept.len(), 7);
    let snap = rusqlite::Connection::open(kept[0].path()).unwrap();
    assert_eq!(snap.query_row("SELECT count(*) FROM books", [], |r| r.get::<_, i64>(0)).unwrap(), 2, "a working copy of the database");
}

#[test]
fn the_pairing_page_shows_a_qr_with_the_address_the_browser_used() {
    let s = start();
    let cookie = s.login();
    let (st, page) = status(agent().post(&format!("{}/pairing-codes", s.url)).set("Cookie", &cookie).set("X-Forwarded-Host", "quire.example.com").set("X-Forwarded-Proto", "https").call());
    assert_eq!(st, 200, "{page}");
    assert!(page.contains(r#"<div class="qr""#) && page.contains("<svg") && !page.contains("<?xml"), "an inline SVG QR code");
    assert!(page.contains("scan the QR code"), "the hint mentions scanning");
    assert!(page.contains(r#"href="quire://pair?server=https%3A%2F%2Fquire.example.com&amp;code="#), "the link the QR encodes: {page}");
    // without a proxy: the Host header the browser sent, plain http
    let (_, page) = status(agent().post(&format!("{}/pairing-codes", s.url)).set("Cookie", &cookie).call());
    assert!(page.contains("<svg"));
}
