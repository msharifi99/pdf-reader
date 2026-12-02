//! Desktop sync against a real quire-server running in-process (PRD phase 2 "done when": the desktop round-trips a
//! book, progress and annotations with the server). Two Cores stand in for two Devices.
use std::fs;
use std::path::{Path, PathBuf};
use std::sync::{mpsc, Arc, Mutex};

use quire_lib::backend::model::*;
use quire_lib::backend::{Core, CoreEvent};
use serde_json::json;

const ADMIN: &str = "test-admin-token-0123456789";

struct Server {
    url: String,
    _dir: tempfile::TempDir,
}

fn server() -> Server {
    let dir = tempfile::tempdir().unwrap();
    let state = quire_server::AppState::open(quire_server::Config { data: dir.path().into(), admin_token: Some(ADMIN.into()) }).unwrap();
    let listener = std::net::TcpListener::bind("127.0.0.1:0").unwrap();
    let url = format!("http://{}", listener.local_addr().unwrap());
    listener.set_nonblocking(true).unwrap();
    std::thread::spawn(move || {
        tokio::runtime::Runtime::new().unwrap().block_on(async move {
            let l = tokio::net::TcpListener::from_std(listener).unwrap();
            quire_server::serve(l, state, std::future::pending()).await.unwrap();
        })
    });
    Server { url, _dir: dir }
}

impl Server {
    /// A pairing code from the web UI, as a person would get one.
    fn code(&self) -> String {
        let agent = ureq::AgentBuilder::new().redirects(0).build();
        let res = agent.post(&format!("{}/login", self.url)).send_form(&[("token", ADMIN)]).unwrap();
        let cookie = res.header("set-cookie").unwrap().split(';').next().unwrap().to_string();
        let html = agent.post(&format!("{}/pairing-codes", self.url)).set("Cookie", &cookie).call().unwrap().into_string().unwrap();
        let at = html.find(r#"class="code">"#).expect("code on page") + 13;
        html[at..at + 9].to_string()
    }
}

struct Device {
    core: Arc<Core>,
    rx: mpsc::Receiver<CoreEvent>,
    _dir: tempfile::TempDir,
}

fn device(s: &Server, name: &str) -> Device {
    // The token goes to a file in the data folder instead of the OS keychain.
    std::env::set_var("QUIRE_SYNC_TOKEN_FILE", "1");
    let dir = tempfile::tempdir().unwrap();
    let (tx, rx) = mpsc::channel();
    let tx = Mutex::new(tx);
    let emit: quire_lib::backend::Emitter = Arc::new(move |e| {
        let _ = tx.lock().unwrap().send(e);
    });
    let core = Arc::new(Core::new(&dir.path().join("data"), emit).unwrap());
    let st = core.sync.pair(&s.url, None, &s.code(), name).unwrap();
    assert_eq!(st.state, "idle");
    Device { core, rx, _dir: dir }
}

impl Device {
    fn sync(&self) {
        self.core.sync.round().unwrap();
        let st = self.core.sync.status();
        assert_eq!(st.state, "idle", "{st:?}");
    }
    fn events(&self) -> Vec<CoreEvent> {
        self.rx.try_iter().collect()
    }
    fn book(&self, id: &str) -> Book {
        self.core.db.get_book(id).unwrap()
    }
}

fn pdf(dir: &Path, name: &str, seed: &str) -> PathBuf {
    let p = dir.join(name);
    fs::write(&p, format!("%PDF-1.4\n{seed}\n%%EOF").as_bytes()).unwrap();
    p
}

fn highlight(book: &str, page: u32, exact: &str) -> NewAnnotation {
    NewAnnotation {
        book_id: book.into(),
        kind: AnnotationKind::Highlight,
        color: Some("yellow".into()),
        anchor: Json(json!({"locator": {"kind": "fixed", "page": page, "y": 0.25}, "quote": {"exact": exact, "prefix": "", "suffix": ""}})),
        note: None,
        label: None,
    }
}

#[test]
fn desktop_round_trips_a_book_progress_and_annotations() {
    let s = server();
    let a = device(&s, "PC");
    let b = device(&s, "Laptop");
    let files = tempfile::tempdir().unwrap();

    // Device A: a Local Book with progress, a highlight and a collection, then Add to Library.
    let book = a.core.db.register(&pdf(files.path(), "dune.pdf", "dune"), true).unwrap().unwrap().book;
    assert!(!book.synced);
    a.core.db.save_progress(&book.id, &json!({"kind": "fixed", "page": 41, "y": 0.5}), 0.2).unwrap();
    let hl = a.core.db.create_annotation(&highlight(&book.id, 41, "the spice must flow")).unwrap();
    let col = a.core.db.create_collection("Sci-fi").unwrap();
    a.core.db.add_to_collection(&book.id, &col.id).unwrap();
    a.core.sync.add_to_library(&book.id).unwrap();
    a.sync();
    let synced = a.book(&book.id);
    assert!(synced.synced && synced.upload_state.is_none(), "{synced:?}");
    assert_eq!(synced.download_state, "downloaded");

    // Device B: the book arrives, downloads (desktop default: download everything), with everything it carries.
    b.sync();
    let on_b = b.core.db.list_books(&ListQuery::default()).unwrap();
    assert_eq!(on_b.len(), 1, "{on_b:?}");
    let bb = &on_b[0];
    assert_eq!((bb.title.as_str(), bb.download_state.as_str(), bb.available), (book.title.as_str(), "downloaded", true));
    assert_eq!(fs::read(bb.path.as_ref().unwrap()).unwrap(), fs::read(book.path.as_ref().unwrap()).unwrap());
    let p = b.core.db.get_progress(&bb.id).unwrap().unwrap();
    assert_eq!(p.locator.0, json!({"kind": "fixed", "page": 41, "y": 0.5}));
    let anns = b.core.db.list_annotations(&bb.id).unwrap();
    assert_eq!(anns.len(), 1);
    assert_eq!(anns[0].id, hl.id);
    assert_eq!(anns[0].anchor.0["quote"]["exact"], "the spice must flow");
    assert_eq!(anns[0].anchor.0["locator"], json!({"kind": "fixed", "page": 41, "y": 0.25}));
    let cols = b.core.db.list_collections().unwrap();
    assert_eq!((cols.len(), cols[0].name.as_str(), cols[0].count), (1, "Sci-fi", 1));
    assert!(b.events().iter().any(|e| matches!(e, CoreEvent::ProgressMoved(m) if m.device_name == "PC")));

    // Device B edits; Device A receives the edits and an Undo-able progress move.
    b.core.db.update_annotation(&hl.id, &AnnotationPatch { note: Some("Herbert's best line".into()), ..Default::default() }).unwrap();
    let hl2 = b.core.db.create_annotation(&highlight(&bb.id, 90, "fear is the mind-killer")).unwrap();
    b.core.db.save_progress(&bb.id, &json!({"kind": "fixed", "page": 90, "y": 0.1}), 0.45).unwrap();
    b.sync();
    a.events();
    a.sync();
    let anns = a.core.db.list_annotations(&book.id).unwrap();
    assert_eq!(anns.len(), 2);
    assert_eq!(anns.iter().find(|x| x.id == hl.id).unwrap().note.as_deref(), Some("Herbert's best line"));
    assert!(anns.iter().any(|x| x.id == hl2.id));
    assert_eq!(a.core.db.get_progress(&book.id).unwrap().unwrap().locator.0["page"], 90);
    assert!(a.events().iter().any(|e| matches!(e, CoreEvent::ProgressMoved(m) if m.device_name == "Laptop" && m.book_id == book.id)));

    // Delete on A reaches B; Remove from Library trashes it everywhere (B's download is deleted, A keeps its file).
    a.core.db.delete_annotation(&hl2.id).unwrap();
    a.sync();
    b.sync();
    assert_eq!(b.core.db.list_annotations(&bb.id).unwrap().len(), 1);
    let b_file = PathBuf::from(bb.path.clone().unwrap());
    a.core.sync.remove_from_library(&book.id, false).unwrap();
    a.sync();
    b.sync();
    assert!(b.core.db.list_books(&ListQuery::default()).unwrap().is_empty());
    assert!(!b_file.exists(), "Quire's own download is deleted");
    let on_a = a.book(&book.id);
    assert!(!on_a.synced && on_a.available, "the user's own file stays, as a Local Book");
}

#[test]
fn pairing_matches_the_same_file_instead_of_listing_it_twice() {
    let s = server();
    let a = device(&s, "PC");
    let files = tempfile::tempdir().unwrap();
    let book = a.core.db.register(&pdf(files.path(), "a.pdf", "same"), true).unwrap().unwrap().book;
    a.core.sync.add_to_library(&book.id).unwrap();
    a.sync();

    // Device B already has the same file (another name) with its own highlight and later progress.
    std::env::set_var("QUIRE_SYNC_TOKEN_FILE", "1");
    let dir = tempfile::tempdir().unwrap();
    let core = Arc::new(Core::new(&dir.path().join("data"), Arc::new(|_| {})).unwrap());
    let local = core.db.register(&pdf(files.path(), "b-copy.pdf", "same"), true).unwrap().unwrap().book;
    core.db.create_annotation(&highlight(&local.id, 3, "mine")).unwrap();
    core.db.save_progress(&local.id, &json!({"kind": "fixed", "page": 7, "y": 0.0}), 0.5).unwrap();
    core.sync.pair(&s.url, None, &s.code(), "Laptop").unwrap();
    core.sync.round().unwrap();
    core.sync.round().unwrap();
    let books = core.db.list_books(&ListQuery::default()).unwrap();
    assert_eq!(books.len(), 1, "{books:?}");
    assert!(books[0].synced && books[0].id == local.id);

    // The highlight made before pairing reaches Device A.
    a.sync();
    let anns = a.core.db.list_annotations(&book.id).unwrap();
    assert_eq!(anns.len(), 1);
    assert_eq!(anns[0].anchor.0["quote"]["exact"], "mine");
    assert_eq!(a.core.db.get_progress(&book.id).unwrap().unwrap().locator.0["page"], 7);
}

#[test]
fn send_to_library_folders_keep_offline_collections_and_the_downloads_report() {
    let s = server();
    let a = device(&s, "PC");
    let b = device(&s, "Laptop");
    let files = tempfile::tempdir().unwrap();
    let send = files.path().join("Send");
    fs::create_dir(&send).unwrap();
    let one = a.core.db.register(&pdf(&send, "one.pdf", "one"), true).unwrap().unwrap().book;
    let two = a.core.db.register(&pdf(&send, "two.pdf", "two"), true).unwrap().unwrap().book;
    let other = a.core.db.register(&pdf(files.path(), "other.pdf", "other"), true).unwrap().unwrap().book;

    // A "Send to Library" folder adds every book in it, and only those.
    let folder = fs::canonicalize(&send).unwrap().to_string_lossy().trim_start_matches(r"\\?\").to_string();
    a.core.db.set_setting("sync.sendFolders", &json!([folder])).unwrap();
    a.sync();
    a.sync();
    assert!(a.book(&one.id).synced && a.book(&two.id).synced);
    assert!(!a.book(&other.id).synced);
    let trip = a.core.db.create_collection("Trip").unwrap();
    a.core.db.add_to_collection(&one.id, &trip.id).unwrap();
    a.sync();

    // The Laptop downloads only by rule; keeping "Trip" offline brings its book and protects it from eviction.
    b.core.db.set_setting("sync.downloadEverything", &json!(false)).unwrap();
    b.core.db.set_setting("sync.readElsewhere", &json!(false)).unwrap();
    b.sync();
    let on_b = |title: &str| b.core.db.list_books(&ListQuery::default()).unwrap().into_iter().find(|x| x.title == title).unwrap();
    assert_eq!(on_b("one").download_state, "none");
    let trip_b = b.core.db.list_collections().unwrap().into_iter().find(|c| c.name == "Trip").unwrap();
    assert!(!trip_b.keep_offline);
    b.core.sync.keep_collection_offline(&trip_b.id, true).unwrap();
    b.core.db.set_setting("sync.storageLimitMb", &json!(0.000001)).unwrap();
    b.sync();
    assert_eq!((on_b("one").download_state.as_str(), on_b("two").download_state.as_str()), ("downloaded", "none"));
    assert!(b.core.db.list_collections().unwrap().iter().any(|c| c.id == trip_b.id && c.keep_offline));

    // The choice is per Device: the PC sees the collection, not kept offline there.
    a.sync();
    assert!(!a.core.db.list_collections().unwrap().iter().find(|c| c.id == trip.id).unwrap().keep_offline);

    // Each Device's Downloads reach the web UI's Devices page.
    let agent = ureq::AgentBuilder::new().redirects(0).build();
    let res = agent.post(&format!("{}/login", s.url)).send_form(&[("token", ADMIN)]).unwrap();
    let cookie = res.header("set-cookie").unwrap().split(';').next().unwrap().to_string();
    let html = agent.get(&format!("{}/devices", s.url)).set("Cookie", &cookie).call().unwrap().into_string().unwrap();
    let row = |name: &str| html.split("<tr>").find(|r| r.contains(&format!("<td>{name}</td>"))).unwrap_or_else(|| panic!("{html}")).to_string();
    assert!(row("PC").contains("2 books"), "{}", row("PC"));
    assert!(row("Laptop").contains("1 book ·"), "{}", row("Laptop"));
}

#[test]
fn wifi_only_holds_book_files_on_a_metered_network_and_background_sync_off_stops_automatic_syncs() {
    let s = server();
    let a = device(&s, "PC");
    let b = device(&s, "Phone");
    let files = tempfile::tempdir().unwrap();
    let book = a.core.db.register(&pdf(files.path(), "dune.pdf", "dune"), true).unwrap().unwrap().book;
    a.core.sync.add_to_library(&book.id).unwrap();
    a.sync();

    // Metered + wifiOnly: B learns of the book (metadata) but doesn't download it.
    b.core.db.set_setting("sync.wifiOnly", &json!(true)).unwrap();
    assert!(b.core.sync.set_metered(true));
    b.sync();
    let listed = b.core.db.list_books(&ListQuery::default()).unwrap();
    assert_eq!((listed.len(), listed[0].download_state.as_str()), (1, "none"), "{listed:?}");
    // Unmetered: the next round downloads it.
    assert!(b.core.sync.set_metered(false));
    b.sync();
    assert_eq!(b.core.db.list_books(&ListQuery::default()).unwrap()[0].download_state, "downloaded");

    assert!(b.core.sync.background_ok());
    b.core.db.set_setting("mobile", &json!({ "backgroundSync": false })).unwrap();
    assert!(!b.core.sync.background_ok());
}
