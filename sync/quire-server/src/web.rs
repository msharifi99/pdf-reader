//! Minimal web UI (phase 1): sign in, create a pairing code, and list, rename or revoke Devices.
//! Cloudflare Access guards it on the public hostname; the admin token guards it everywhere (incl. the LAN).
//! `web_user` is the one auth interface, so OIDC can replace the token later.

use crate::{client_ip, lock, now_ms, random_hex, sha256_hex, Error, Shared};
use axum::extract::{ConnectInfo, Form, Path, State};
use axum::http::{header, HeaderMap, StatusCode};
use axum::response::{Html, IntoResponse, Redirect, Response};
use axum::routing::{get, post};
use axum::Router;
use rand::Rng;
use rusqlite::params;
use serde::Deserialize;
use std::net::SocketAddr;

const COOKIE: &str = "quire_session";
const SESSION_MS: u64 = 30 * 86_400_000;
const CODE_MS: i64 = 10 * 60_000;
/// No 0/O, 1/I/L or U: easy to read off a screen and type on an e-reader.
const CODE_ALPHABET: &[u8] = b"ABCDEFGHJKMNPQRSTVWXYZ23456789";

pub fn routes() -> Router<Shared> {
    Router::new()
        .route("/", get(home))
        .route("/login", post(login))
        .route("/logout", post(logout))
        .route("/pairing-codes", post(new_code))
        .route("/devices/{id}/rename", post(rename))
        .route("/devices/{id}/revoke", post(revoke))
}

/// The signed-in web user, if any.
pub fn web_user(s: &Shared, headers: &HeaderMap) -> Option<&'static str> {
    let cookie = headers.get(header::COOKIE)?.to_str().ok()?;
    let sid = cookie.split(';').filter_map(|c| c.trim().strip_prefix(&format!("{COOKIE}="))).next()?;
    let now = now_ms();
    let mut sessions = lock(&s.sessions);
    sessions.retain(|_, exp| *exp > now);
    sessions.contains_key(&sha256_hex(sid.as_bytes())).then_some(crate::db::USER)
}

fn esc(s: &str) -> String {
    s.replace('&', "&amp;").replace('<', "&lt;").replace('>', "&gt;").replace('"', "&quot;").replace('\'', "&#39;")
}

fn page(body: &str) -> Html<String> {
    Html(format!(
        r#"<!doctype html><html lang="en"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1">
<title>Quire Server</title><style>
:root{{color-scheme:light dark;--bg:#fbfaf7;--fg:#1d1b18;--muted:#6b665e;--line:#e4e0d8;--accent:#8a4b2a}}
@media (prefers-color-scheme:dark){{:root{{--bg:#191816;--fg:#ece8e1;--muted:#9d978d;--line:#34312c;--accent:#e0a47e}}}}
body{{margin:0;background:var(--bg);color:var(--fg);font:16px/1.5 system-ui,sans-serif}}main{{max-width:760px;margin:0 auto;padding:24px 16px}}
h1{{font-size:22px;margin:0 0 16px}}table{{width:100%;border-collapse:collapse}}td,th{{text-align:left;padding:8px 6px;border-bottom:1px solid var(--line);vertical-align:middle}}
th{{color:var(--muted);font-weight:500;font-size:13px}}.muted{{color:var(--muted)}}.code{{font:600 40px/1.2 ui-monospace,monospace;letter-spacing:4px;margin:8px 0}}
button,input{{font:inherit}}button{{background:var(--accent);color:var(--bg);border:0;border-radius:6px;padding:6px 12px;cursor:pointer}}
button.plain{{background:none;color:var(--accent);padding:4px 6px}}input{{background:transparent;color:inherit;border:1px solid var(--line);border-radius:6px;padding:5px 8px}}
form{{display:inline}}.row{{display:flex;gap:8px;align-items:center;flex-wrap:wrap}}.box{{border:1px solid var(--line);border-radius:8px;padding:16px;margin:16px 0}}
.err{{color:#c0392b}}@media (max-width:560px){{.hide-sm{{display:none}}}}
</style></head><body><main>{body}</main>
<script>document.querySelectorAll('time[data-ms]').forEach(t=>{{const m=+t.dataset.ms;if(m)t.textContent=new Date(m).toLocaleString()}})</script></body></html>"#
    ))
}

fn login_page(err: &str) -> Html<String> {
    page(&format!(
        r#"<h1>Quire Server</h1><form class="row" method="post" action="/login"><label>Admin token <input type="password" name="token" autocomplete="current-password" required autofocus></label><button>Sign in</button></form>{}"#,
        if err.is_empty() { String::new() } else { format!(r#"<p class="err">{}</p>"#, esc(err)) }
    ))
}

async fn devices_page(s: &Shared, code: Option<String>) -> Result<Html<String>, Error> {
    type Row = (String, String, String, i64, Option<i64>, Option<i64>);
    let rows: Vec<Row> = s
        .db(|c| {
            Ok(c.prepare("SELECT id, name, kind, created_at, last_seen_at, revoked_at FROM devices WHERE user_id = ?1 ORDER BY revoked_at IS NOT NULL, created_at")?
                .query_map(params![crate::db::USER], |r| Ok((r.get(0)?, r.get(1)?, r.get(2)?, r.get(3)?, r.get(4)?, r.get(5)?)))?
                .collect::<Result<_, _>>()?)
        })
        .await?;
    let mut body = String::from(r#"<div class="row" style="justify-content:space-between"><h1>Devices</h1><form method="post" action="/logout"><button class="plain">Sign out</button></form></div>"#);
    body += &match code {
        Some(c) => format!(
            r#"<div class="box"><div class="muted">Pairing code, valid for 10 minutes and one Device:</div><div class="code">{}-{}</div><div class="muted">On the Device, open Settings › Sync and enter this server's address and the code.</div></div>"#,
            &c[..4],
            &c[4..]
        ),
        None => r#"<form method="post" action="/pairing-codes" class="box row"><button>Pair a Device</button><span class="muted">Creates a one-time code for Settings › Sync.</span></form>"#.into(),
    };
    if rows.is_empty() {
        body += r#"<p class="muted">No Devices yet.</p>"#;
    } else {
        body += r#"<table><tr><th>Name</th><th class="hide-sm">Kind</th><th class="hide-sm">Paired</th><th>Last synced</th><th></th></tr>"#;
        for (id, name, kind, created, seen, revoked) in rows {
            let id = esc(&id);
            let actions = if revoked.is_some() {
                format!(r#"<span class="muted">Revoked <time data-ms="{}"></time></span>"#, revoked.unwrap_or(0))
            } else {
                format!(
                    r#"<form method="post" action="/devices/{id}/rename" class="row"><input name="name" value="{n}" aria-label="Name" size="12" maxlength="64" required><button class="plain">Rename</button></form>
                    <form method="post" action="/devices/{id}/revoke" onsubmit="return confirm('Revoke {n}? It keeps its books but stops syncing.')"><button class="plain">Revoke</button></form>"#,
                    n = esc(&name)
                )
            };
            body += &format!(
                r#"<tr><td>{}</td><td class="hide-sm">{}</td><td class="hide-sm"><time data-ms="{created}"></time></td><td><time data-ms="{}">never</time></td><td>{actions}</td></tr>"#,
                esc(&name),
                esc(&kind),
                seen.unwrap_or(0)
            );
        }
        body += "</table>";
    }
    Ok(page(&body))
}

async fn home(State(s): State<Shared>, headers: HeaderMap) -> Result<Response, Error> {
    if s.cfg.admin_token.is_none() {
        return Ok(page(r#"<h1>Quire Server</h1><p>The web UI is off. Set <code>QUIRE_ADMIN_TOKEN</code> to turn it on.</p>"#).into_response());
    }
    if web_user(&s, &headers).is_none() {
        return Ok(login_page("").into_response());
    }
    Ok(devices_page(&s, None).await?.into_response())
}

#[derive(Deserialize)]
struct TokenForm {
    token: String,
}

async fn login(State(s): State<Shared>, ConnectInfo(peer): ConnectInfo<SocketAddr>, headers: HeaderMap, Form(f): Form<TokenForm>) -> Result<Response, Error> {
    let Some(admin) = &s.cfg.admin_token else { return Err(Error::not_found()) };
    // Only wrong tokens count toward the limit, so signing in often is fine and guessing is not.
    let ip = client_ip(&headers, Some(peer));
    s.rate_limit("login", &ip, 5, 30, false)?;
    // Compare digests so the comparison time doesn't depend on how much of the token matched.
    if sha256_hex(f.token.as_bytes()) != sha256_hex(admin.as_bytes()) {
        s.rate_limit("login", &ip, 5, 30, true)?;
        return Ok((StatusCode::UNAUTHORIZED, login_page("Wrong token.")).into_response());
    }
    let sid = random_hex(32);
    lock(&s.sessions).insert(sha256_hex(sid.as_bytes()), now_ms() + SESSION_MS);
    let https = headers.get("x-forwarded-proto").is_some_and(|v| v == "https");
    let cookie = format!("{COOKIE}={sid}; Path=/; HttpOnly; SameSite=Strict; Max-Age={}{}", SESSION_MS / 1000, if https { "; Secure" } else { "" });
    Ok(([(header::SET_COOKIE, cookie)], Redirect::to("/")).into_response())
}

async fn logout(State(s): State<Shared>, headers: HeaderMap) -> Response {
    if let Some(sid) = headers.get(header::COOKIE).and_then(|c| c.to_str().ok()).and_then(|c| c.split(';').find_map(|c| c.trim().strip_prefix(&format!("{COOKIE}=")).map(String::from))) {
        lock(&s.sessions).remove(&sha256_hex(sid.as_bytes()));
    }
    ([(header::SET_COOKIE, format!("{COOKIE}=; Path=/; Max-Age=0"))], Redirect::to("/")).into_response()
}

fn require(s: &Shared, headers: &HeaderMap) -> Result<&'static str, Error> {
    web_user(s, headers).ok_or(Error(StatusCode::UNAUTHORIZED, "unauthorized", "Sign in first.".into()))
}

/// Create a pairing code (8 characters, single use, 10 minutes). Only its hash is stored.
pub async fn create_code(s: &Shared, user: &'static str) -> Result<String, Error> {
    let code: String = {
        let mut rng = rand::rng(); // not Send: keep it out of the await below
        (0..8).map(|_| CODE_ALPHABET[rng.random_range(0..CODE_ALPHABET.len())] as char).collect()
    };
    let h = sha256_hex(code.as_bytes());
    s.db(move |c| Ok(c.execute("INSERT INTO pairing_codes(code_sha256, user_id, expires_at) VALUES (?1, ?2, ?3)", params![h, user, now_ms() as i64 + CODE_MS])?))
        .await?;
    Ok(code)
}

async fn new_code(State(s): State<Shared>, headers: HeaderMap) -> Result<Html<String>, Error> {
    let user = require(&s, &headers)?;
    let code = create_code(&s, user).await?;
    devices_page(&s, Some(code)).await
}

#[derive(Deserialize)]
struct NameForm {
    name: String,
}

async fn rename(State(s): State<Shared>, headers: HeaderMap, Path(id): Path<String>, Form(f): Form<NameForm>) -> Result<Redirect, Error> {
    let user = require(&s, &headers)?;
    let name = f.name.trim().to_string();
    if name.is_empty() || name.chars().count() > 64 {
        return Err(Error::bad("bad_name", "Names are 1-64 characters."));
    }
    s.db(move |c| Ok(c.execute("UPDATE devices SET name = ?1 WHERE id = ?2 AND user_id = ?3", params![name, id, user])?)).await?;
    Ok(Redirect::to("/"))
}

async fn revoke(State(s): State<Shared>, headers: HeaderMap, Path(id): Path<String>) -> Result<Redirect, Error> {
    let user = require(&s, &headers)?;
    s.db(move |c| Ok(c.execute("UPDATE devices SET revoked_at = ?1 WHERE id = ?2 AND user_id = ?3 AND revoked_at IS NULL", params![now_ms() as i64, id, user])?))
        .await?;
    Ok(Redirect::to("/"))
}
