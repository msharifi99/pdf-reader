//! Skeleton commands proving the specta pipeline. T4 adds the library/DB commands.

use std::path::Path;
use std::sync::Mutex;

use tauri::{AppHandle, Manager, State, WebviewWindow};

use crate::protocol::AllowList;
use crate::window::{self, Backdrop};

/// Files passed on the command line at first launch; drained by `take_launch_files`.
#[derive(Default)]
pub struct LaunchFiles(pub Mutex<Vec<String>>, pub std::sync::atomic::AtomicBool);

#[tauri::command]
#[specta::specta]
pub fn app_version(app: AppHandle) -> String {
    app.package_info().version.to_string()
}

/// Frontend timing marks for `QUIRE_PERF=1` runs (a no-op otherwise); `at` is epoch ms.
#[tauri::command]
#[specta::specta]
pub fn perf_mark(name: String, at: f64) {
    if std::env::var_os("QUIRE_PERF").is_some() || std::env::var_os("QUIRE_STARTUP_LOG").is_some() {
        crate::startup_log(&format!("web:{name} at={}", at as u64));
    }
}

/// Returns (and clears) the file paths the app was launched with.
#[tauri::command]
#[specta::specta]
pub fn take_launch_files(files: State<LaunchFiles>) -> Vec<String> {
    files.1.store(true, std::sync::atomic::Ordering::SeqCst); // later intents are events, not launch files
    std::mem::take(&mut *files.0.lock().unwrap())
}

/// Let the `quire://file?path=` protocol serve this file. Returns false if the path is unreadable.
#[tauri::command]
#[specta::specta]
pub fn allow_path(allow: State<AllowList>, path: String) -> bool {
    allow.allow(Path::new(&path)).is_ok()
}

/// "mica" | "none". When "none" the frontend must paint an opaque background.
#[tauri::command]
#[specta::specta]
pub fn window_backdrop(app: AppHandle) -> String {
    app.state::<Backdrop>().0.lock().unwrap().clone()
}

#[tauri::command]
#[specta::specta]
pub fn window_minimize(window: WebviewWindow) {
    #[cfg(desktop)]
    let _ = window.minimize();
    #[cfg(not(desktop))]
    let _ = window;
}

#[tauri::command]
#[specta::specta]
pub fn window_toggle_maximize(window: WebviewWindow) {
    window::toggle_maximize(&window);
}

#[tauri::command]
#[specta::specta]
pub fn window_close(window: WebviewWindow) {
    let _ = window.close();
}

#[tauri::command]
#[specta::specta]
pub fn window_toggle_fullscreen(window: WebviewWindow) {
    #[cfg(desktop)]
    {
        let on = window.is_fullscreen().unwrap_or(false);
        let _ = window.set_fullscreen(!on);
    }
    #[cfg(not(desktop))]
    let _ = window;
}

#[tauri::command]
#[specta::specta]
pub fn window_start_drag(window: WebviewWindow) {
    #[cfg(desktop)]
    let _ = window.start_dragging();
    #[cfg(not(desktop))]
    let _ = window;
}

/// Report the HTML maximize button's rect (CSS px, viewport coords) so Windows 11 shows the
/// snap-layout flyout over it. Pass width 0 to disable (e.g. while fullscreen).
#[tauri::command]
#[specta::specta]
pub fn window_set_maxbtn_rect(window: WebviewWindow, x: i32, y: i32, w: i32, h: i32) {
    window::set_maxbtn_rect(&window, x as f64, y as f64, w as f64, h as f64);
}
