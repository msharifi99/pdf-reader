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

/// Predictive back (Android 13+): the back gesture's progress, so the topmost layer can animate (DESIGN 3.5). A `commit`
/// is always followed by `BackPressed`, which is what closes the layer; `cancel` means the layer springs back.
#[derive(Serialize, Deserialize, Debug, Clone, Default, specta::Type, Event)]
pub struct BackGesture {
    /// "start" | "progress" | "cancel" | "commit"
    pub phase: String,
    /// 0..1 (1 on commit, 0 on cancel)
    pub progress: f64,
    /// Which edge the swipe started from: "left" | "right"
    pub edge: String,
}

/// Read-aloud progress of one utterance (the `id` given to `android_tts_speak`).
#[derive(Serialize, Deserialize, Debug, Clone, Default, specta::Type, Event)]
pub struct TtsEvent {
    /// "start" | "range" (a word is being spoken: `start..end` are UTF-16 offsets into the utterance text) | "end" | "error"
    pub event: String,
    pub id: String,
    pub start: u32,
    pub end: u32,
    /// For "error": a Web-Speech-style code ("synthesis-failed")
    pub error: String,
}

/// The user (lock screen, notification, headset) or the system (audio focus, headphones unplugged, sleep timer) changed
/// playback natively. Native playback already reacted; the frontend must follow with its own state.
#[derive(Serialize, Deserialize, Debug, Clone, Default, specta::Type, Event)]
pub struct TtsRemote {
    /// "pause" | "resume" | "next" | "prev" | "stop"
    pub action: String,
    /// "sleep" for a sleep-timer stop
    pub reason: Option<String>,
}

#[derive(Serialize, Deserialize, Debug, Clone, specta::Type)]
#[serde(rename_all = "camelCase")]
pub struct TtsVoice {
    /// The engine's voice name (stable id).
    pub uri: String,
    pub name: String,
    /// BCP-47
    pub lang: String,
    /// Works offline
    pub local: bool,
    pub is_default: bool,
}

#[derive(Serialize, Deserialize, Debug, Clone, Default, specta::Type)]
pub struct TtsInfo {
    /// False when no speech engine is installed/usable.
    pub available: bool,
    pub voices: Vec<TtsVoice>,
}

/// One utterance for the native queue. Utterances play in the order they were sent.
#[derive(Serialize, Deserialize, Debug, Clone, specta::Type)]
pub struct TtsUtterance {
    pub id: String,
    pub text: String,
    /// Engine voice name (`TtsVoice.uri`); None = by `lang`, else the engine default.
    pub voice: Option<String>,
    pub lang: Option<String>,
    /// 1 = normal
    pub rate: f64,
    pub pitch: f64,
}

/// System bars and window colours. Every field is optional: send only what changes.
#[derive(Serialize, Deserialize, Debug, Clone, Default, specta::Type)]
#[serde(rename_all = "camelCase")]
pub struct SystemBars {
    /// The theme's `--bg` as "#rrggbb": paints the window and webview now and before the webview paints at the next cold start.
    #[serde(default)]
    #[specta(optional)]
    pub background: Option<String>,
    /// "dark" icons for light backgrounds, "light" icons for dark ones.
    #[serde(default)]
    #[specta(optional)]
    pub status_icons: Option<String>,
    #[serde(default)]
    #[specta(optional)]
    pub nav_icons: Option<String>,
    /// "#rrggbb" or "#rrggbbaa" behind the navigation buttons (3-button navigation). Omit to leave it; "" = transparent.
    #[serde(default)]
    #[specta(optional)]
    pub nav_color: Option<String>,
}

#[derive(Serialize, Deserialize, Debug, Clone, Copy, specta::Type)]
#[serde(rename_all = "camelCase")]
pub enum HapticKind {
    /// A slider/scrubber detent, a text-size step (CLOCK_TICK)
    Tick,
    /// A light confirmation click (CONTEXT_CLICK)
    Click,
    /// Long-press (LONG_PRESS)
    Heavy,
    /// A highlight was created, a bookmark toggled (CONFIRM; CONTEXT_CLICK before Android 11)
    Confirm,
    /// Wrong password, failed action (REJECT; nothing before Android 11)
    Reject,
    /// A selection handle snapped to a word boundary (TEXT_HANDLE_MOVE)
    Handle,
}

#[derive(Serialize, Deserialize, Debug, Clone, Copy, specta::Type)]
#[serde(rename_all = "camelCase")]
pub enum OrientationMode {
    /// Follow the system's auto-rotate
    System,
    /// Keep the current orientation
    Lock,
    Portrait,
    Landscape,
}

/// What to hand to the Android share sheet: `text`, or a file (`path`, inside the app's storage), or `text` saved as a
/// file named `filename` (e.g. "highlights.md").
#[derive(Serialize, Deserialize, Debug, Clone, Default, specta::Type)]
pub struct ShareRequest {
    #[serde(default)]
    #[specta(optional)]
    pub text: Option<String>,
    #[serde(default)]
    #[specta(optional)]
    pub path: Option<String>,
    #[serde(default)]
    #[specta(optional)]
    pub mime: Option<String>,
    #[serde(default)]
    #[specta(optional)]
    pub title: Option<String>,
    #[serde(default)]
    #[specta(optional)]
    pub filename: Option<String>,
}

/// The device is (un)plugged. `android_power` reads the current state.
#[derive(Serialize, Deserialize, Debug, Clone, Default, specta::Type, Event)]
pub struct PowerChanged {
    pub charging: bool,
}

/// The default network became metered or unmetered (cellular, hotspot). Quire Sync reads it for `sync.wifiOnly`.
#[derive(Serialize, Deserialize, Debug, Clone, Default, specta::Type, Event)]
pub struct NetworkChanged {
    pub metered: bool,
}

/// A backup file the user picked, already copied into app storage (hand `path` to `restore`).
#[derive(Serialize, Deserialize, Debug, Clone, specta::Type)]
pub struct PickedBackup {
    pub path: String,
    pub name: String,
}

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

/// Defines a command that forwards to a Kotlin `QuirePlugin` command and resolves to nothing; `Unsupported` off Android.
macro_rules! native_cmd {
    ($(#[$m:meta])* $name:ident, $kotlin:literal $(, $arg:ident : $ty:ty)* ; $json:expr) => {
        $(#[$m])*
        #[tauri::command]
        #[specta::specta]
        pub async fn $name(app: AppHandle $(, $arg: $ty)*) -> Res<()> {
            #[cfg(target_os = "android")]
            return droid::call::<serde_json::Value>(&app, $kotlin, $json).await.map(|_| ());
            #[cfg(not(target_os = "android"))]
            {
                let _ = (app $(, $arg)*);
                unsupported()
            }
        }
    };
}

native_cmd!(
    /// Window background, system bar icon brightness and navigation-bar colour (DESIGN 2.7). Call on every theme change and
    /// whenever a sheet/scrim opens or closes.
    android_system_bars, "systemBars", bars: SystemBars; serde_json::to_value(&bars).unwrap_or_default()
);
native_cmd!(
    /// Reader immersive mode: hide (or show) the system bars; a swipe from the edge reveals them transiently. `keep_status_bar`
    /// hides only the navigation bar ("Show status bar" setting).
    android_immersive, "immersive", on: bool, keep_status_bar: bool; serde_json::json!({ "on": on, "keepStatusBar": keep_status_bar })
);
native_cmd!(
    /// Let the frontend handle back (true, default) or hand it to the system (false: its back-to-home animation, the app goes
    /// to the background). Use false when there is nothing left to close.
    android_back_intercept, "backIntercept", enabled: bool; serde_json::json!({ "enabled": enabled })
);
native_cmd!(
    /// A haptic tick (the system "Touch feedback" setting is respected). Call sparingly (DESIGN 2.10).
    android_haptic, "haptic", kind: HapticKind; serde_json::json!({ "kind": kind })
);
native_cmd!(
    /// Follow the system's rotation, or lock/force an orientation.
    android_orientation, "orientation", mode: OrientationMode; serde_json::json!({ "mode": mode })
);
native_cmd!(
    /// Window brightness 0..1 for the reader; null (or negative) gives it back to the system setting.
    android_brightness, "brightness", level: Option<f32>; serde_json::json!({ "level": level })
);
native_cmd!(
    /// The Android share sheet.
    android_share, "share", request: ShareRequest; serde_json::to_value(&request).unwrap_or_default()
);
native_cmd!(
    /// Queue an utterance for native read-aloud. The first one starts the foreground service and the media notification.
    android_tts_speak, "ttsSpeak", utterance: TtsUtterance; serde_json::to_value(&utterance).unwrap_or_default()
);
native_cmd!(
    /// Stop speaking, drop the queue and end the read-aloud session.
    android_tts_cancel, "ttsCancel"; serde_json::json!({})
);
native_cmd!(
    /// Pause: the unfinished utterances are kept and the interrupted one restarts on resume.
    android_tts_pause, "ttsPause"; serde_json::json!({})
);
native_cmd!(
    /// Resume after `android_tts_pause`.
    android_tts_resume, "ttsResume"; serde_json::json!({})
);
native_cmd!(
    /// Title and subtitle of the media notification / lock screen (book title, chapter).
    android_tts_meta, "ttsMeta", title: String, subtitle: String; serde_json::json!({ "title": title, "subtitle": subtitle })
);
native_cmd!(
    /// Sleep timer: stop reading aloud in `minutes` (None or 0 clears it). Fires `TtsRemote { action: "stop", reason: "sleep" }`.
    android_tts_sleep, "ttsSleep", minutes: Option<f64>; serde_json::json!({ "minutes": minutes })
);

/// Back up to a file the user names with the system "Save as" picker. Returns its display name; None when cancelled.
#[tauri::command]
#[specta::specta]
pub async fn android_backup(app: AppHandle, core: State<'_, Arc<Core>>) -> Res<Option<String>> {
    #[cfg(target_os = "android")]
    return droid::backup(&app, &core).await;
    #[cfg(not(target_os = "android"))]
    {
        let _ = (app, core);
        unsupported()
    }
}

/// Choose a backup with the system picker; it is copied into app storage so `restore(path)` can read it. None when cancelled.
#[tauri::command]
#[specta::specta]
pub async fn android_pick_backup(app: AppHandle, core: State<'_, Arc<Core>>) -> Res<Option<PickedBackup>> {
    #[cfg(target_os = "android")]
    return droid::pick_backup(&app, &core).await;
    #[cfg(not(target_os = "android"))]
    {
        let _ = (app, core);
        unsupported()
    }
}

/// "Pixel 7": the device's manufacturer and model, cleaned (the default Device name for pairing).
#[tauri::command]
#[specta::specta]
pub async fn android_device_name(app: AppHandle) -> Res<String> {
    #[cfg(target_os = "android")]
    return droid::call::<Named>(&app, "deviceName", serde_json::json!({})).await.map(|n| n.name);
    #[cfg(not(target_os = "android"))]
    {
        let _ = app;
        unsupported()
    }
}

/// Whether the device is charging now (changes arrive as `PowerChanged`).
#[tauri::command]
#[specta::specta]
pub async fn android_power(app: AppHandle) -> Res<PowerChanged> {
    #[cfg(target_os = "android")]
    return droid::call(&app, "power", serde_json::json!({})).await;
    #[cfg(not(target_os = "android"))]
    {
        let _ = app;
        unsupported()
    }
}

#[cfg(target_os = "android")]
#[derive(Deserialize)]
struct Named {
    name: String,
}

/// The speech engine's voices, and whether read-aloud is available at all.
#[tauri::command]
#[specta::specta]
pub async fn android_tts_info(app: AppHandle) -> Res<TtsInfo> {
    #[cfg(target_os = "android")]
    return droid::call(&app, "ttsInfo", serde_json::json!({})).await;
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

    #[derive(Deserialize, Default)]
    struct Picked {
        uri: Option<String>,
        path: Option<String>,
        name: Option<String>,
    }

    /// Back up into a temp file in app storage, then copy it into the document the user created.
    pub async fn backup(app: &AppHandle, core: &Arc<Core>) -> Res<Option<String>> {
        let name = format!("Quire backup {}.quire-backup", chrono_day());
        let picked: Picked = call(app, "pickSaveDocument", serde_json::json!({ "name": name })).await?;
        let Some(uri) = picked.uri else { return Ok(None) };
        let tmp = core.db.dir.join("export.quire-backup");
        let c = core.clone();
        let t = tmp.clone();
        let r = tauri::async_runtime::spawn_blocking(move || c.db.backup(&t)).await.map_err(err)?;
        let r = match r {
            Ok(()) => call::<serde_json::Value>(app, "writeToUri", serde_json::json!({ "uri": uri, "path": tmp })).await.map(|_| ()),
            Err(e) => Err(e),
        };
        let _ = std::fs::remove_file(&tmp);
        r.map(|_| Some(picked.name.unwrap_or(name)))
    }

    pub async fn pick_backup(app: &AppHandle, core: &Arc<Core>) -> Res<Option<PickedBackup>> {
        let dest = core.db.dir.join("restore-tmp");
        let p: Picked = call(app, "pickOpenDocument", serde_json::json!({ "dest": dest })).await?;
        Ok(p.path.map(|path| PickedBackup { path, name: p.name.unwrap_or_default() }))
    }

    /// yyyy-mm-dd (UTC) without a date crate.
    fn chrono_day() -> String {
        let days = (crate::backend::model::now_ms() / 86_400_000.0) as i64;
        let z = days + 719_468;
        let era = z.div_euclid(146_097);
        let doe = z.rem_euclid(146_097);
        let yoe = (doe - doe / 1460 + doe / 36_524 - doe / 146_096) / 365;
        let doy = doe - (365 * yoe + yoe / 4 - yoe / 100);
        let mp = (5 * doy + 2) / 153;
        let d = doy - (153 * mp + 2) / 5 + 1;
        let m = if mp < 10 { mp + 3 } else { mp - 9 };
        let y = yoe + era * 400 + i64::from(m <= 2);
        format!("{y:04}-{m:02}-{d:02}")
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
        /// The rest of the object: typed per `kind` (tts, ttsRemote, backGesture, backProgress)
        #[serde(flatten)]
        rest: serde_json::Map<String, serde_json::Value>,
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
            "backGesture" | "backProgress" => {
                if let Ok(g) = serde_json::from_value::<BackGesture>(serde_json::Value::Object(ev.rest)) {
                    let _ = g.emit(app);
                }
            }
            "tts" => {
                if let Ok(t) = serde_json::from_value::<TtsEvent>(serde_json::Value::Object(ev.rest)) {
                    let _ = t.emit(app);
                }
            }
            "ttsRemote" => {
                if let Ok(t) = serde_json::from_value::<TtsRemote>(serde_json::Value::Object(ev.rest)) {
                    let _ = t.emit(app);
                }
            }
            // sync when the network comes back (the in-process sync loop keeps its own timer while the process lives)
            "network" => core.sync.sync_auto(),
            "net" => {
                let metered = ev.rest.get("metered").and_then(|m| m.as_bool()).unwrap_or(false);
                if core.sync.set_metered(metered) && !metered {
                    core.sync.sync_auto(); // downloads that waited for Wi-Fi
                }
                let _ = NetworkChanged { metered }.emit(app);
            }
            "power" => {
                let _ = PowerChanged { charging: ev.rest.get("charging").and_then(|m| m.as_bool()).unwrap_or(false) }.emit(app);
            }
            "resume" => {
                core.sync.sync_now();
                // folders are rescanned when the app comes back (no live watching), at most every 10 s
                let mut t = last_scan.lock().unwrap();
                if t.elapsed() > Duration::from_secs(10) {
                    *t = Instant::now();
                    core.rescan_watched_folders();
                }
            }
            "link" => {
                // quire://… deep link: travels like a launch file, the frontend tells it apart (shell/deeplink.ts)
                if let Some(url) = ev.rest.get("url").and_then(|u| u.as_str()).filter(|u| u.len() < 2048) {
                    let launch = app.state::<LaunchFiles>();
                    if launch.1.load(Ordering::SeqCst) {
                        let _ = OpenFiles(vec![url.to_string()]).emit_to(app, MAIN);
                    } else {
                        launch.0.lock().unwrap().push(url.to_string());
                    }
                }
            }
            "open" => {
                // a VIEW/SEND intent: import (copy already made by Kotlin), then hand the paths to the main window
                let (app, core) = (app.clone(), core.clone());
                std::thread::spawn(move || {
                    let allow = app.state::<AllowList>();
                    let (mut paths, mut ids) = (vec![], vec![]);
                    for p in &ev.paths {
                        if let Ok(b) = ingest_copy(&core, Path::new(p), true) {
                            ids.push(b.id.clone());
                            if let Some(bp) = b.path.filter(|bp| allow.allow(Path::new(bp)).is_ok()) {
                                paths.push(bp);
                            }
                        }
                    }
                    // the book is in the library now: without this the library behind the reader stays stale until a restart
                    if !ids.is_empty() {
                        (core.emit)(crate::backend::CoreEvent::LibraryChanged(ids));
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
