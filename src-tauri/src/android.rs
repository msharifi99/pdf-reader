//! Android platform layer: bridge to the Kotlin `QuirePlugin` (file picker, SAF folders, VIEW/SEND intents, insets,
//! back button, volume keys, keep-screen-on). The commands and events exist on every platform so the generated
//! bindings are identical; off Android the commands return `Unsupported` and the events never fire.
//!
//! Kotlin -> Rust events travel through a long-poll: Rust keeps one `poll` call open and Kotlin resolves it whenever
//! something happened (so no JNI is needed), then Rust re-emits typed events.

use std::sync::Arc;

use serde::{Deserialize, Serialize};
use tauri::{AppHandle, State};
use tauri_specta::Event;

use crate::backend::error::{Error, ErrorCode, Res};
use crate::backend::model::Book;
use crate::backend::Core;

/// The hardware/gesture back button was pressed. The app never closes by itself: the frontend must handle it (close a
/// sheet, leave the reader...) and, when there is nothing left to close, call `android_exit_to_home`.
#[derive(Serialize, Deserialize, Debug, Clone, specta::Type, Event)]
pub struct BackPressed(pub bool);

/// A volume key was pressed while `android_volume_keys(true)` is on (the system volume does not change).
#[derive(Serialize, Deserialize, Debug, Clone, specta::Type, Event)]
pub struct VolumeKey {
    /// "up" | "down"
    pub direction: String,
}

/// Window insets in CSS px: system bars + display cutout (`top/right/bottom/left`), and the on-screen keyboard height
/// (`ime`, 0 when hidden).
#[derive(Serialize, Deserialize, Debug, Clone, Default, specta::Type)]
pub struct Insets {
    pub top: f64,
    pub right: f64,
    pub bottom: f64,
    pub left: f64,
    pub ime: f64,
}

#[derive(Serialize, Deserialize, Debug, Clone, specta::Type, Event)]
pub struct InsetsChanged(pub Insets);

/// A folder the user granted access to (Android tree URI) and a readable name for it.
#[derive(Serialize, Deserialize, Debug, Clone, specta::Type)]
pub struct PickedFolder {
    pub uri: String,
    pub name: String,
}

#[cfg(not(target_os = "android"))]
fn unsupported<T>() -> Res<T> {
    Err(Error::new(ErrorCode::Unsupported, "That is only available on Android."))
}

/// System file picker (multi-select, every supported format): each chosen file is copied into app storage and added to
/// the library. Returns the books (new or already known); empty when cancelled.
#[tauri::command]
#[specta::specta]
pub async fn android_import_files(app: AppHandle, core: State<'_, Arc<Core>>) -> Res<Vec<Book>> {
    #[cfg(target_os = "android")]
    return droid::import_files(&app, &core).await;
    #[cfg(not(target_os = "android"))]
    {
        let _ = (app, core);
        unsupported()
    }
}

/// Folder picker (persisted read access). The folder joins the watched folders (`list_watched_folders` lists its URI)
/// and is imported now and rescanned whenever the app resumes. None when cancelled.
#[tauri::command]
#[specta::specta]
pub async fn android_pick_folder(app: AppHandle, core: State<'_, Arc<Core>>) -> Res<Option<PickedFolder>> {
    #[cfg(target_os = "android")]
    return droid::pick_folder(&app, &core).await;
    #[cfg(not(target_os = "android"))]
    {
        let _ = (app, core);
        unsupported()
    }
}

/// Current insets (also pushed as CSS variables, see `InsetsChanged`).
#[tauri::command]
#[specta::specta]
pub async fn android_insets(app: AppHandle) -> Res<Insets> {
    #[cfg(target_os = "android")]
    return droid::call(&app, "getInsets", serde_json::json!({})).await;
    #[cfg(not(target_os = "android"))]
    {
        let _ = app;
        unsupported()
    }
}

/// Keep the screen on (reading). Call with false to release.
#[tauri::command]
#[specta::specta]
pub async fn android_keep_screen_on(app: AppHandle, on: bool) -> Res<()> {
    #[cfg(target_os = "android")]
    return droid::call::<serde_json::Value>(&app, "keepScreenOn", serde_json::json!({ "on": on })).await.map(|_| ());
    #[cfg(not(target_os = "android"))]
    {
        let _ = (app, on);
        unsupported()
    }
}

/// Deliver the volume keys as `VolumeKey` events instead of changing the volume (reader page turns).
#[tauri::command]
#[specta::specta]
pub async fn android_volume_keys(app: AppHandle, enabled: bool) -> Res<()> {
    #[cfg(target_os = "android")]
    return droid::call::<serde_json::Value>(&app, "volumeKeys", serde_json::json!({ "on": enabled })).await.map(|_| ());
    #[cfg(not(target_os = "android"))]
    {
        let _ = (app, enabled);
        unsupported()
    }
}

/// Send the app to the background (what back does when nothing is left to close). The app keeps running.
#[tauri::command]
#[specta::specta]
pub async fn android_exit_to_home(app: AppHandle) -> Res<()> {
    #[cfg(target_os = "android")]
    return droid::call::<serde_json::Value>(&app, "exitToHome", serde_json::json!({})).await.map(|_| ());
    #[cfg(not(target_os = "android"))]
    {
        let _ = app;
        unsupported()
    }
}

#[cfg(target_os = "android")]
pub use droid::{call, create_window, init_plugin, prepare_dictionary, start};

#[cfg(target_os = "android")]
mod droid {
    use std::path::{Path, PathBuf};
    use std::sync::atomic::Ordering;
    use std::sync::Mutex;
    use std::time::{Duration, Instant};

    use serde::de::DeserializeOwned;
    use tauri::plugin::{PluginHandle, TauriPlugin};
    use tauri::{Manager, Wry};

    use super::*;
    use crate::backend::{db, TreeOps};
    use crate::commands::LaunchFiles;
    use crate::protocol::AllowList;
    use crate::session::MAIN;
    use crate::OpenFiles;

    pub struct Plugin(pub PluginHandle<Wry>);

    const POLYFILL: &str = include_str!("android_polyfill.js");

    /// The main window is created here (config has `create: false`) so the polyfills run before any page script.
    pub fn create_window(app: &AppHandle) -> tauri::Result<()> {
        let cfg = app.config().app.windows.iter().find(|w| w.label == MAIN).cloned().expect("no main window in the config");
        tauri::WebviewWindowBuilder::from_config(app, &cfg)?
            .initialization_script(POLYFILL)
            // initialization scripts don't reach Web Workers (pdf.js, archives): give the worker scripts the polyfills too
            .on_web_resource_request(|req, resp| {
                if req.uri().path().contains("worker") && resp.status().is_success() {
                    let mut body = format!("{POLYFILL}
").into_bytes();
                    body.extend_from_slice(resp.body());
                    resp.headers_mut().remove(tauri::http::header::CONTENT_LENGTH);
                    *resp.body_mut() = body.into();
                }
            })
            .build()?;
        Ok(())
    }

    pub fn init_plugin() -> TauriPlugin<Wry> {
        tauri::plugin::Builder::new("quire-android")
            .setup(|app, api| {
                let handle = api.register_android_plugin("app.quire.reader", "QuirePlugin")?;
                app.manage(Plugin(handle));
                Ok(())
            })
            .build()
    }

    fn err(e: impl std::fmt::Display) -> Error {
        Error::new(ErrorCode::Io, e.to_string())
    }

    pub async fn call<T: DeserializeOwned>(app: &AppHandle, cmd: &str, args: serde_json::Value) -> Res<T> {
        let p = app.state::<Plugin>();
        p.0.run_mobile_plugin_async(cmd, args).await.map_err(err)
    }

    fn call_blocking<T: DeserializeOwned>(app: &AppHandle, cmd: &str, args: serde_json::Value) -> Res<T> {
        app.state::<Plugin>().0.run_mobile_plugin(cmd, args).map_err(err)
    }

    fn books_dir(core: &Core) -> PathBuf {
        let d = core.db.dir.join("books");
        let _ = std::fs::create_dir_all(&d);
        d
    }

    #[derive(Deserialize)]
    struct Paths {
        paths: Vec<String>,
    }

    /// Register a copied file. A file whose content the library already has (fingerprint) maps to the same Book, and
    /// the redundant copy is deleted.
    fn ingest_copy(core: &Core, p: &Path, opened: bool) -> Res<Book> {
        let r = match core.db.register(p, opened)? {
            Some(r) => r,
            None => core.db.register(p, true)?.ok_or_else(|| Error::not_found("that file"))?, // an explicit import restores a removed book
        };
        if !r.created {
            let key = db::strip_verbatim(&std::fs::canonicalize(p)?).to_string_lossy().into_owned();
            let others: Vec<String> = core.db.with(|c| {
                let mut s = c.prepare("SELECT path FROM book_paths WHERE book_id=?1 AND path<>?2 AND available=1")?;
                let v = s.query_map(rusqlite::params![r.book.id, key], |r| r.get(0))?.collect::<Result<Vec<String>, _>>()?;
                Ok(v)
            })?;
            if others.iter().any(|o| Path::new(o).exists()) {
                let _ = std::fs::remove_file(p);
                core.db.with(|c| Ok(c.execute("DELETE FROM book_paths WHERE path=?1", [&key]).map(|_| ())?))?;
                return core.db.get_book(&r.book.id);
            }
        }
        Ok(r.book)
    }

    pub async fn import_files(app: &AppHandle, core: &Arc<Core>) -> Res<Vec<Book>> {
        let dest = books_dir(core);
        let picked: Paths = call(app, "pickFiles", serde_json::json!({ "dest": dest })).await?;
        let (core, paths) = (core.clone(), picked.paths);
        let books = tauri::async_runtime::spawn_blocking(move || {
            let books: Vec<Book> = paths.iter().filter_map(|p| ingest_copy(&core, Path::new(p), false).ok()).collect();
            (core.emit)(crate::backend::CoreEvent::LibraryChanged(books.iter().map(|b| b.id.clone()).collect()));
            books
        })
        .await
        .map_err(err)?;
        Ok(books)
    }

    pub async fn pick_folder(app: &AppHandle, core: &Arc<Core>) -> Res<Option<PickedFolder>> {
        #[derive(Deserialize)]
        struct F {
            uri: Option<String>,
            name: Option<String>,
        }
        let f: F = call(app, "pickFolder", serde_json::json!({})).await?;
        let Some(uri) = f.uri else { return Ok(None) };
        core.add_watched_folder(&uri)?;
        Ok(Some(PickedFolder { name: f.name.unwrap_or_default(), uri }))
    }

    /// Copy the bundled dictionary out of the APK into the data dir (replaced whenever the app is updated).
    pub fn prepare_dictionary(app: &AppHandle, data_dir: &Path) -> PathBuf {
        let dest = data_dir.join("dictionary.sqlite");
        let args = serde_json::json!({ "asset": "resources/dictionary.sqlite", "dest": dest });
        if let Err(e) = call_blocking::<serde_json::Value>(app, "copyAsset", args) {
            eprintln!("[dictionary] couldn't copy it from the APK: {e:?}");
        }
        dest
    }

    #[derive(Deserialize)]
    struct Polled {
        events: Vec<Ev>,
    }
    #[derive(Deserialize)]
    struct Ev {
        kind: String,
        #[serde(default)]
        paths: Vec<String>,
        #[serde(default)]
        direction: String,
        #[serde(default)]
        insets: Option<Insets>,
    }

    /// Tree-folder ops + the Kotlin event loop. Call once the Core exists.
    pub fn start(app: &AppHandle, core: Arc<Core>) {
        let (a1, a2) = (app.clone(), app.clone());
        let ops = TreeOps {
            sync: Box::new(move |uri, dest| {
                let _ = call_blocking::<serde_json::Value>(&a1, "syncTree", serde_json::json!({ "uri": uri, "dest": dest }));
            }),
            release: Box::new(move |uri| {
                let _ = call_blocking::<serde_json::Value>(&a2, "releaseTree", serde_json::json!({ "uri": uri }));
            }),
        };
        let _ = core.tree_ops.set(ops);
        let app = app.clone();
        tauri::async_runtime::spawn(async move {
            let books = books_dir(&core);
            let _ = call::<serde_json::Value>(&app, "configure", serde_json::json!({ "books": books })).await;
            let last_scan = Mutex::new(Instant::now());
            loop {
                match call::<Polled>(&app, "poll", serde_json::json!({})).await {
                    Ok(p) => {
                        for ev in p.events {
                            dispatch(&app, &core, &last_scan, ev);
                        }
                    }
                    Err(_) => tokio_sleep(Duration::from_secs(1)).await,
                }
            }
        });
    }

    async fn tokio_sleep(d: Duration) {
        let _ = tauri::async_runtime::spawn_blocking(move || std::thread::sleep(d)).await;
    }

    fn dispatch(app: &AppHandle, core: &Arc<Core>, last_scan: &Mutex<Instant>, ev: Ev) {
        match ev.kind.as_str() {
            "back" => {
                let _ = BackPressed(true).emit(app);
            }
            "volume" => {
                let _ = VolumeKey { direction: ev.direction }.emit(app);
            }
            "insets" => {
                if let Some(i) = ev.insets {
                    let _ = InsetsChanged(i).emit(app);
                }
            }
            "resume" => {
                // folders are rescanned when the app comes back (no live watching), at most every 10 s
                let mut t = last_scan.lock().unwrap();
                if t.elapsed() > Duration::from_secs(10) {
                    *t = Instant::now();
                    core.rescan_watched_folders();
                }
            }
            "open" => {
                // a VIEW/SEND intent: import (copy already made by Kotlin), then hand the paths to the main window
                let (app, core) = (app.clone(), core.clone());
                std::thread::spawn(move || {
                    let allow = app.state::<AllowList>();
                    let mut paths = vec![];
                    for p in &ev.paths {
                        if let Ok(b) = ingest_copy(&core, Path::new(p), true) {
                            if let Some(bp) = b.path.filter(|bp| allow.allow(Path::new(bp)).is_ok()) {
                                paths.push(bp);
                            }
                        }
                    }
                    if paths.is_empty() {
                        return;
                    }
                    let launch = app.state::<LaunchFiles>();
                    if launch.1.load(Ordering::SeqCst) {
                        let _ = OpenFiles(paths).emit_to(&app, MAIN);
                    } else {
                        launch.0.lock().unwrap().extend(paths);
                    }
                });
            }
            _ => {}
        }
    }
}
