// Desktop-only window/session/snap code is compiled out on Android; its helpers are then unused.
#![cfg_attr(not(desktop), allow(dead_code))]

pub mod android;
pub mod backend;
pub mod dictionary;
mod commands;
pub mod protocol;
mod flush;
mod multiwin;
pub mod session;
mod window;

use std::path::Path;

use serde::{Deserialize, Serialize};
use specta_typescript::Typescript;
use tauri::{AppHandle, DragDropEvent, Manager, WindowEvent};
use tauri_specta::{collect_commands, collect_events, Builder, Event};

use backend::sync::{DownloadProgress, ProgressMoved, SyncStatus};
use backend::{commands as bc, index, ocr, BackupRestored, Core, CoreEvent, IndexControl, IndexProgress, IngestProgress, LibraryChanged, SettingsChanged};
use commands::LaunchFiles;
use flush::{Begin, FlushRequest};
use protocol::AllowList;

/// Files the user asked to open (second launch, drag-drop). Paths are already allow-listed.
#[derive(Serialize, Deserialize, Debug, Clone, specta::Type, Event)]
pub struct OpenFiles(pub Vec<String>);

const BINDINGS_PATH: &str = "../src/lib/core/bindings.ts";

/// The one definition of commands + events. T4 and later tasks add to these lists.
pub fn specta_builder() -> Builder<tauri::Wry> {
    Builder::<tauri::Wry>::new()
        .disable_serde_phases()
        .commands(collect_commands![
            commands::app_version,
            commands::perf_mark,
            commands::take_launch_files,
            commands::allow_path,
            commands::window_backdrop,
            commands::window_minimize,
            commands::window_toggle_maximize,
            commands::window_close,
            commands::window_toggle_fullscreen,
            commands::window_start_drag,
            commands::window_set_maxbtn_rect,
            android::android_import_files,
            android::android_pick_folder,
            android::android_insets,
            android::android_keep_screen_on,
            android::android_volume_keys,
            android::android_exit_to_home,
            android::android_system_bars,
            android::android_immersive,
            android::android_back_intercept,
            android::android_haptic,
            android::android_orientation,
            android::android_brightness,
            android::android_share,
            android::android_tts_info,
            android::android_backup,
            android::android_pick_backup,
            android::android_device_name,
            android::android_power,
            android::android_tts_speak,
            android::android_tts_cancel,
            android::android_tts_pause,
            android::android_tts_resume,
            android::android_tts_meta,
            android::android_tts_sleep,
            flush::flush_done,
            multiwin::open_book_window,
            multiwin::window_set_book,
            multiwin::take_session_book,
            bc::open_document,
            bc::list_books,
            bc::get_book,
            bc::continue_reading,
            bc::remove_book,
            bc::restore_book,
            bc::set_book_status,
            bc::set_book_settings,
            bc::set_book_metadata,
            bc::save_cover,
            bc::cover_url,
            bc::books_needing_covers,
            bc::reveal_in_explorer,
            bc::list_image_folder,
            bc::list_collections,
            bc::create_collection,
            bc::rename_collection,
            bc::delete_collection,
            bc::add_to_collection,
            bc::remove_from_collection,
            bc::save_progress,
            bc::get_progress,
            bc::start_session,
            bc::end_session,
            bc::reading_speed,
            bc::create_annotation,
            bc::update_annotation,
            bc::delete_annotation,
            bc::restore_annotation,
            bc::list_annotations,
            bc::list_all_annotations,
            bc::get_setting,
            bc::set_setting,
            bc::get_all_settings,
            bc::list_watched_folders,
            bc::add_watched_folder,
            bc::remove_watched_folder,
            bc::rescan_watched_folders,
            bc::list_system_fonts,
            bc::search_library_text,
            dictionary::lookup_word,
            dictionary::suggest_words,
            bc::sync_status,
            bc::sync_pair,
            bc::sync_unpair,
            bc::sync_now,
            bc::add_to_library,
            bc::remove_from_library,
            bc::keep_on_device,
            bc::keep_collection_offline,
            bc::remove_download,
            bc::download_book,
            bc::cancel_download,
            bc::backup,
            bc::restore,
            index::index_book_chunks,
            index::index_status,
            index::books_needing_index,
            index::mark_index_failed,
            index::clear_index,
            index::indexer_done,
            index::set_reading_active,
            ocr::ocr_languages,
            ocr::get_ocr_pages,
            ocr::ocr_status,
            ocr::clear_ocr,
        ])
        .events(collect_events![OpenFiles, window::MaxButtonHover, LibraryChanged, IngestProgress, BackupRestored, SettingsChanged, FlushRequest, IndexProgress, IndexControl, SyncStatus, ProgressMoved, DownloadProgress, android::BackPressed, android::VolumeKey, android::InsetsChanged, android::BackGesture, android::TtsEvent, android::TtsRemote, android::PowerChanged, android::NetworkChanged])
}

pub fn export_bindings(builder: &Builder<tauri::Wry>) {
    builder
        .export(Typescript::default(), BINDINGS_PATH)
        .expect("failed to export typescript bindings");
}

/// Append a timestamped line (epoch ms, the same clock as the webview's `performance.timeOrigin`) to the file named
/// by `QUIRE_STARTUP_LOG`, or to `%TEMP%\quire-perf.log` when `QUIRE_PERF=1` (cold-start measurements).
pub(crate) fn startup_log(what: &str) {
    let path = std::env::var_os("QUIRE_STARTUP_LOG").or_else(|| std::env::var_os("QUIRE_PERF").map(|_| std::env::temp_dir().join("quire-perf.log").into_os_string()));
    if let Some(p) = path {
        use std::io::Write;
        let ms = std::time::SystemTime::now().duration_since(std::time::UNIX_EPOCH).map(|d| d.as_millis()).unwrap_or(0);
        if let Ok(mut f) = std::fs::OpenOptions::new().create(true).append(true).open(p) {
            let _ = writeln!(f, "{ms} pid={} {what}", std::process::id());
        }
    }
}

/// File arguments from an argv (skipping argv[0]).
#[cfg_attr(not(desktop), allow(dead_code))]
fn file_args(argv: &[String]) -> Vec<String> {
    argv.iter().skip(1).filter(|a| Path::new(a).is_file()).cloned().collect()
}

#[cfg_attr(mobile, tauri::mobile_entry_point)]
pub fn run() {
    startup_log("run");
    let builder = specta_builder();
    #[cfg(all(debug_assertions, desktop))]
    export_bindings(&builder);

    let launch: Vec<String> = file_args(&std::env::args().collect::<Vec<_>>());

    let builder_app = tauri::Builder::default();
    #[cfg(desktop)]
    let builder_app = builder_app
        .plugin(tauri_plugin_single_instance::init(|app, argv, _cwd| {
            startup_log("second-instance");
            multiwin::route_files(app, file_args(&argv));
        }))
        // Only the main window uses the plugin: reader windows get fresh labels each run, so their
        // bounds are saved in the session instead.
        .plugin(tauri_plugin_window_state::Builder::default().with_filter(|label| label == session::MAIN).build());
    #[cfg(target_os = "android")]
    let builder_app = builder_app.plugin(android::init_plugin());
    #[cfg(mobile)]
    let builder_app = builder_app.plugin(tauri_plugin_barcode_scanner::init()); // pairing QR (DESIGN §5.7)
    builder_app
        .plugin(tauri_plugin_dialog::init())
        .plugin(tauri_plugin_fs::init())
        .plugin(tauri_plugin_opener::init())
        .register_asynchronous_uri_scheme_protocol(protocol::SCHEME, protocol::handler)
        .manage(AllowList::default())
        .manage(window::Backdrop::default())
        .manage(LaunchFiles::default())
        .manage(session::Registry::default())
        .manage(flush::Flush::default())
        .manage(multiwin::SessionState::default())
        .invoke_handler(backend::raw::handler(builder.invoke_handler()))
        .setup(move |app| {
            startup_log("setup-start");
            builder.mount_events(app);
            let handle = app.handle();
            let data_dir = app.path().app_data_dir().expect("no app data dir");
            let _ = std::fs::create_dir_all(&data_dir);
            #[cfg(target_os = "android")]
            let dict = android::prepare_dictionary(handle, &data_dir);
            #[cfg(not(target_os = "android"))]
            let dict = dictionary_path(handle);
            app.manage(dictionary::Dictionary::new(dict));
            #[cfg(debug_assertions)]
            {
                let t = std::time::Instant::now();
                let r = app.state::<dictionary::Dictionary>().lookup("running");
                eprintln!("[dictionary] self-test \"running\" -> {:?} in {:?}", r.ok().flatten().map(|d| d.lemma), t.elapsed());
            }
            let h = handle.clone();
            let emit: backend::Emitter = std::sync::Arc::new(move |e| {
                let _ = match e {
                    CoreEvent::LibraryChanged(ids) => {
                        // new books may need indexing; the (re)spawn is debounced inside
                        if let Some(c) = h.try_state::<std::sync::Arc<Core>>() {
                            index::schedule_indexer(h.clone(), c.inner().clone(), std::time::Duration::from_secs(5));
                        }
                        LibraryChanged(ids).emit(&h)
                    }
                    CoreEvent::IngestProgress { done, total } => IngestProgress { done, total }.emit(&h),
                    CoreEvent::BackupRestored => BackupRestored(true).emit(&h),
                    CoreEvent::SettingsChanged { key, value } => SettingsChanged { key, value }.emit(&h),
                    CoreEvent::IndexProgress { done, total, failed, current } => IndexProgress { done, total, failed, current }.emit(&h),
                    CoreEvent::IndexControl { paused } => IndexControl { paused }.emit(&h),
                    CoreEvent::SyncStatus(s) => s.emit(&h),
                    CoreEvent::ProgressMoved(m) => m.emit(&h),
                    CoreEvent::DownloadProgress(d) => d.emit(&h),
                };
            });
            let core = std::sync::Arc::new(Core::new(&data_dir, emit).expect("couldn't open the library database"));
            startup_log("db-open");
            core.start();
            index::schedule_indexer(handle.clone(), core.clone(), std::time::Duration::from_secs(4));
            app.manage(core.clone());
            #[cfg(target_os = "android")]
            android::start(handle, core);
            {
                // Launch files are allow-listed now; the frontend collects them via take_launch_files.
                let allow = app.state::<AllowList>();
                let ok: Vec<String> = launch.iter().filter(|p| allow.allow(Path::new(p)).is_ok()).cloned().collect();
                *app.state::<LaunchFiles>().0.lock().unwrap() = ok;
            }
            #[cfg(target_os = "android")]
            android::create_window(handle)?;
            if let Some(w) = app.get_webview_window(session::MAIN) {
                app.state::<session::Registry>().add(session::MAIN);
                window::setup(handle, &w);
                #[cfg(desktop)]
                window::ensure_on_screen(handle, &w); // the saved monitor may be gone
            }
            #[cfg(desktop)]
            multiwin::restore(handle, app.state::<LaunchFiles>().0.lock().unwrap().clone());
            startup_log("setup-done");
            startup_log("window-shown");
            Ok(())
        })
        .on_page_load(|w, payload| {
            if w.label() == session::MAIN && matches!(payload.event(), tauri::webview::PageLoadEvent::Finished) {
                startup_log("main-page-loaded");
                #[cfg(target_os = "android")]
                {
                    // a (re)loaded page needs the inset CSS variables again
                    let app = w.app_handle().clone();
                    tauri::async_runtime::spawn(async move {
                        let _ = android::call::<serde_json::Value>(&app, "applyInsets", serde_json::json!({})).await;
                    });
                }
            }
        })
        .on_window_event(|win, event| {
            let app = win.app_handle();
            match event {
                WindowEvent::Focused(true) => app.state::<session::Registry>().focus(win.label()),
                WindowEvent::Destroyed => app.state::<session::Registry>().remove(win.label()),
                // The normal (restored) size, so a window closed while maximized comes back maximized *over* it.
                #[cfg(desktop)]
                WindowEvent::Moved(_) | WindowEvent::Resized(_) => {
                    if let Some(w) = app.get_webview_window(win.label()) {
                        window::set_memory_low(&w, w.is_minimized().unwrap_or(false));
                        if !w.is_maximized().unwrap_or(false) && !w.is_minimized().unwrap_or(false) && !w.is_fullscreen().unwrap_or(false) {
                            if let Some(r) = window::outer_rect(&w) {
                                app.state::<session::Registry>().set_normal(win.label(), r);
                            }
                        }
                    }
                }
                // Every close first lets the webview write its pending progress/settings/annotation edits; closing
                // the main window then quits the app: save what is open, let the other windows save their reading
                // position and close, and drop the hidden indexer.
                WindowEvent::CloseRequested { api, .. } => {
                    let label = win.label();
                    if label != "indexer" {
                        match app.state::<flush::Flush>().begin(label) {
                            Begin::Flush => {
                                api.prevent_close();
                                flush::flush_then_close(app, label);
                                return;
                            }
                            Begin::AlreadyWaiting => {
                                api.prevent_close();
                                return;
                            }
                            Begin::Proceed => {}
                        }
                    }
                    #[cfg(desktop)]
                    if label == session::MAIN {
                        multiwin::save_session(app);
                        multiwin::close_all_but(app, session::MAIN);
                        if let Some(w) = app.get_webview_window("indexer") {
                            let _ = w.destroy();
                        }
                    }
                }
                // Dropped files open in the window they were dropped on.
                WindowEvent::DragDrop(DragDropEvent::Drop { paths, .. }) => {
                    let allow = app.state::<AllowList>();
                    let paths: Vec<String> = paths.iter().map(|p| p.to_string_lossy().into_owned()).filter(|p| allow.allow(Path::new(p)).is_ok()).collect();
                    if !paths.is_empty() {
                        let _ = OpenFiles(paths).emit_to(app, win.label());
                    }
                }
                _ => {}
            }
        })
        .build(tauri::generate_context!())
        .expect("error while building Quire")
        .run(|app, event| {
            // clean shutdown: fold the WAL into the database file
            if let tauri::RunEvent::Exit = event {
                if let Some(core) = app.try_state::<std::sync::Arc<Core>>() {
                    core.db.checkpoint();
                }
            }
        });
}

/// The bundled dictionary: the Tauri resource dir when installed, the source tree in dev.
fn dictionary_path(app: &AppHandle) -> std::path::PathBuf {
    use tauri::path::BaseDirectory;
    let dev = Path::new(env!("CARGO_MANIFEST_DIR")).join("resources/dictionary.sqlite");
    let p = app.path().resolve("resources/dictionary.sqlite", BaseDirectory::Resource).ok().filter(|p| p.exists()).unwrap_or(dev);
    eprintln!("[dictionary] using {}", p.display());
    p
}
