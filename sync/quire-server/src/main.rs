//! `quire-server`. Environment: `QUIRE_DATA` (default `/data`), `QUIRE_BIND` (default `0.0.0.0:8080`),
//! `QUIRE_ADMIN_TOKEN` (web UI password; the web UI and pairing are off without it).

use quire_server::{serve, AppState, Config};

#[tokio::main]
async fn main() -> std::io::Result<()> {
    let data = std::env::var("QUIRE_DATA").unwrap_or_else(|_| "/data".into());
    let bind = std::env::var("QUIRE_BIND").unwrap_or_else(|_| "0.0.0.0:8080".into());
    let admin_token = std::env::var("QUIRE_ADMIN_TOKEN").ok().filter(|t| !t.trim().is_empty());
    if admin_token.as_ref().is_some_and(|t| t.len() < 16) {
        eprintln!("QUIRE_ADMIN_TOKEN must be at least 16 characters");
        std::process::exit(2);
    }
    if admin_token.is_none() {
        eprintln!("QUIRE_ADMIN_TOKEN is not set: the web UI and pairing are off");
    }
    let state = AppState::open(Config { data: data.into(), admin_token })?;
    let listener = tokio::net::TcpListener::bind(&bind).await?;
    eprintln!("quire-server listening on {bind}");
    serve(listener, state, async {
        let ctrl_c = tokio::signal::ctrl_c();
        #[cfg(unix)]
        {
            let mut term = tokio::signal::unix::signal(tokio::signal::unix::SignalKind::terminate()).expect("signal handler");
            tokio::select! { _ = ctrl_c => {}, _ = term.recv() => {} }
        }
        #[cfg(not(unix))]
        let _ = ctrl_c.await;
    })
    .await
}
