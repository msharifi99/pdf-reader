//! Web UI shell: sign in, the page frame and nav, and Devices (create a pairing code, list, rename or revoke).
//! The Library, Trash, Collections and Conflicts pages live in `library.rs`.
//! Cloudflare Access guards it on the public hostname; the admin token guards it everywhere (incl. the LAN).
//! `web_user` is the one auth interface, so OIDC can replace the token later.

use crate::{client_ip, lock, now_ms, random_hex, sha256_hex, Error, Shared};
use axum::extract::{ConnectInfo, Form, Path, Query, State};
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
        .route("/devices", get(devices))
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

pub(crate) fn esc(s: &str) -> String {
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
th{{color:var(--muted);font-weight:500;font-size:13px}}h2{{font-size:17px;margin:28px 0 10px}}a{{color:var(--accent)}}.small{{font-size:13px}}
nav{{display:flex;gap:4px 16px;flex-wrap:wrap;align-items:center;border-bottom:1px solid var(--line);padding-bottom:10px;margin-bottom:20px}}nav a{{text-decoration:none;color:var(--muted)}}nav a.on{{color:var(--fg);font-weight:600}}nav form{{margin-left:auto}}
.head{{justify-content:space-between}}.grid{{list-style:none;padding:0;margin:16px 0;display:grid;grid-template-columns:repeat(auto-fill,minmax(132px,1fr));gap:20px 16px}}
.grid a{{display:flex;flex-direction:column;gap:2px;text-decoration:none;color:inherit}}.grid b{{font-weight:600;line-height:1.3;overflow:hidden;display:-webkit-box;-webkit-line-clamp:2;-webkit-box-orient:vertical}}
.cover{{width:100%;aspect-ratio:2/3;object-fit:cover;border-radius:4px;background:var(--line);margin-bottom:6px}}.cover.big{{width:160px;flex:none}}
.blank{{display:flex;flex-direction:column;justify-content:space-between;padding:10px;box-sizing:border-box;font:600 14px/1.3 Georgia,serif;overflow:hidden}}.blank small{{color:var(--muted);font:12px system-ui}}
.book{{display:flex;gap:20px;align-items:flex-start}}.book h1{{margin-bottom:4px}}@media (max-width:560px){{.book{{flex-direction:column}}}}
.drop{{border:1.5px dashed var(--line);border-radius:8px;padding:14px;margin:16px 0;color:var(--muted)}}.drop.on{{border-color:var(--accent);color:var(--fg)}}
.link{{color:var(--accent);cursor:pointer}}.btn{{background:var(--accent);color:var(--bg);border-radius:6px;padding:6px 12px;text-decoration:none}}
.chip{{border:1px solid var(--line);border-radius:16px;padding:3px 10px}}.fields{{display:grid;grid-template-columns:1fr 1fr;gap:10px 16px}}.fields label{{display:flex;flex-direction:column;font-size:13px;color:var(--muted)}}
.fields input,.fields select{{color:var(--fg);font-size:16px}}@media (max-width:560px){{.fields{{grid-template-columns:1fr}}}}
.ann{{border-bottom:1px solid var(--line);padding:10px 0}}blockquote{{margin:0 0 4px;padding:2px 0 2px 12px;border-left:3px solid #e6c34a;font-family:Georgia,serif}}
.hl-green{{border-color:#6bbf6b}}.hl-blue{{border-color:#5b9bd5}}.hl-pink{{border-color:#e27ba5}}.hl-purple{{border-color:#a07cd8}}.hl-orange{{border-color:#e8964a}}.hl-red{{border-color:#d9534f}}
button.danger{{background:#c0392b;color:#fff}}select{{font:inherit;background:transparent;color:inherit;border:1px solid var(--line);border-radius:6px;padding:5px 8px}}select option{{background:var(--bg)}}.muted{{color:var(--muted)}}.code{{font:600 40px/1.2 ui-monospace,monospace;letter-spacing:4px;margin:8px 0}}
button,input{{font:inherit}}button{{background:var(--accent);color:var(--bg);border:0;border-radius:6px;padding:6px 12px;cursor:pointer}}
button.plain{{background:none;color:var(--accent);padding:4px 6px}}input{{background:transparent;color:inherit;border:1px solid var(--line);border-radius:6px;padding:5px 8px}}
form{{display:inline}}.row{{display:flex;gap:8px;align-items:center;flex-wrap:wrap}}.box{{border:1px solid var(--line);border-radius:8px;padding:16px;margin:16px 0}}
.pair{{display:flex;gap:24px;align-items:center;justify-content:space-between;flex-wrap:wrap}}.qr{{width:300px;max-width:100%;flex:none;line-height:0;border-radius:8px;overflow:hidden}}.qr svg{{width:100%;height:auto}}
.err{{color:#c0392b}}@media (max-width:560px){{.hide-sm{{display:none}}}}
</style></head><body><main>{body}</main>
<script>document.querySelectorAll('time[data-ms]').forEach(t=>{{const m=+t.dataset.ms;if(m)t.textContent=new Date(m).toLocaleString()}})</script></body></html>"#
    ))
}

/// A signed-in page: the nav, with `active` (library, collections, trash, conflicts or devices) marked.
pub(crate) fn shell(active: &str, body: &str) -> Html<String> {
    let link = |key: &str, href: &str, label: &str| format!(r#"<a href="{href}"{}>{label}</a>"#, if key == active { r#" class="on" aria-current="page""# } else { "" });
    page(&format!(
        r#"<nav>{}{}{}{}{}<form method="post" action="/logout"><button class="plain">Sign out</button></form></nav>{body}"#,
        link("library", "/", "Library"),
        link("collections", "/collections", "Collections"),
        link("trash", "/trash", "Trash"),
        link("conflicts", "/conflicts", "Conflict log"),
        link("devices", "/devices", "Devices"),
    ))
}

fn login_page(err: &str) -> Html<String> {
    page(&format!(
        r#"<h1>Quire Server</h1><form class="row" method="post" action="/login"><label>Admin token <input type="password" name="token" autocomplete="current-password" required autofocus></label><button>Sign in</button></form>{}"#,
        if err.is_empty() { String::new() } else { format!(r#"<p class="err">{}</p>"#, esc(err)) }
    ))
}

/// The address the browser used to reach this page (behind a proxy or tunnel: the forwarded host and scheme).
fn origin(headers: &HeaderMap) -> String {
    let first = |name: &str| headers.get(name).and_then(|v| v.to_str().ok()).and_then(|v| v.split(',').next()).map(str::trim).unwrap_or("");
    let host = [first("x-forwarded-host"), first("host")].into_iter().find(|h| !h.is_empty()).unwrap_or("localhost");
    let proto = if first("x-forwarded-proto").eq_ignore_ascii_case("https") { "https" } else { "http" };
    format!("{proto}://{host}")
}

/// `quire://pair?server=<origin>&code=<code>` as an inline SVG: black on white with its quiet zone, in both page themes.
fn pairing_qr(origin: &str, code: &str) -> String {
    let enc: String = origin.bytes().map(|b| if b.is_ascii_alphanumeric() || b"-._~".contains(&b) { (b as char).to_string() } else { format!("%{b:02X}") }).collect();
    let link = format!("quire://pair?server={enc}&code={code}");
    let open = format!(r#"<p class="small"><a href="{}">Open in Quire on this phone</a></p>"#, esc(&link));
    let Ok(qr) = qrcode::QrCode::new(link.as_bytes()) else { return open };
    let svg = qr.render::<qrcode::render::svg::Color>().min_dimensions(300, 300).dark_color(qrcode::render::svg::Color("#000")).light_color(qrcode::render::svg::Color("#fff")).build();
    let svg = &svg[svg.find("<svg").unwrap_or(0)..]; // without the XML declaration
    format!(r#"<div><div class="qr" role="img" aria-label="QR code with this server's address and the pairing code">{svg}</div>{open}</div>"#)
}

async fn devices_page(s: &Shared, headers: &HeaderMap, code: Option<String>) -> Result<Html<String>, Error> {
    type Row = (String, String, String, i64, Option<i64>, Option<i64>, i64, Option<i64>);
    let rows: Vec<Row> = s
        .db(|c| {
            Ok(c.prepare("SELECT id, name, kind, created_at, last_seen_at, revoked_at,
                (SELECT count(*) FROM device_downloads d JOIN books b ON b.user_id = devices.user_id AND b.id = d.book_id AND coalesce(b.purged, 0) = 0 WHERE d.device_id = devices.id),
                (SELECT sum(b.size) FROM device_downloads d JOIN books b ON b.user_id = devices.user_id AND b.id = d.book_id AND coalesce(b.purged, 0) = 0 WHERE d.device_id = devices.id)
             FROM devices WHERE user_id = ?1 AND kind != 'webui' ORDER BY revoked_at IS NOT NULL, created_at")?
                .query_map(params![crate::db::USER], |r| Ok((r.get(0)?, r.get(1)?, r.get(2)?, r.get(3)?, r.get(4)?, r.get(5)?, r.get(6)?, r.get(7)?)))?
                .collect::<Result<_, _>>()?)
        })
        .await?;
    let mut body = String::from("<h1>Devices</h1>");
    body += &match code {
        Some(c) => format!(
            r#"<div class="box pair"><div><div class="muted">Pairing code, valid for 10 minutes and one Device:</div><div class="code">{}-{}</div><div class="muted">On the Device, open Settings › Sync and scan the QR code, or enter this server's address and the code.</div></div>{}</div>"#,
            &c[..4],
            &c[4..],
            pairing_qr(&origin(headers), &c)
        ),
        None => r#"<form method="post" action="/pairing-codes" class="box row"><button>Pair a Device</button><span class="muted">Creates a one-time code for Settings › Sync.</span></form>"#.into(),
    };
    if rows.is_empty() {
        body += r#"<p class="muted">No Devices yet.</p>"#;
    } else {
        body += r#"<table><tr><th>Name</th><th class="hide-sm">Kind</th><th class="hide-sm">Paired</th><th>Last synced</th><th>Downloaded</th><th></th></tr>"#;
        for (id, name, kind, created, seen, revoked, n, bytes) in rows {
            let downloaded = if n == 0 { r#"<span class="muted">none</span>"#.to_string() } else { format!("{n} {} · {}", if n == 1 { "book" } else { "books" }, crate::library::fmt_size(bytes.unwrap_or(0))) };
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
                r#"<tr><td>{}</td><td class="hide-sm">{}</td><td class="hide-sm"><time data-ms="{created}"></time></td><td><time data-ms="{}">never</time></td><td>{downloaded}</td><td>{actions}</td></tr>"#,
                esc(&name),
                esc(&kind),
                seen.unwrap_or(0)
            );
        }
        body += "</table>";
    }
    Ok(shell("devices", &body))
}

async fn home(State(s): State<Shared>, headers: HeaderMap, Query(q): Query<crate::library::LibQuery>) -> Result<Response, Error> {
    if s.cfg.admin_token.is_none() {
        return Ok(page(r#"<h1>Quire Server</h1><p>The web UI is off. Set <code>QUIRE_ADMIN_TOKEN</code> to turn it on.</p>"#).into_response());
    }
    if web_user(&s, &headers).is_none() {
        return Ok(login_page("").into_response());
    }
    Ok(crate::library::library_page(&s, q).await?.into_response())
}

async fn devices(State(s): State<Shared>, headers: HeaderMap) -> Result<Response, Error> {
    if web_user(&s, &headers).is_none() {
        return Ok(Redirect::to("/").into_response());
    }
    Ok(devices_page(&s, &headers, None).await?.into_response())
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

pub(crate) fn require(s: &Shared, headers: &HeaderMap) -> Result<&'static str, Error> {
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
    devices_page(&s, &headers, Some(code)).await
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
    Ok(Redirect::to("/devices"))
}

async fn revoke(State(s): State<Shared>, headers: HeaderMap, Path(id): Path<String>) -> Result<Redirect, Error> {
    let user = require(&s, &headers)?;
    s.db(move |c| Ok(c.execute("UPDATE devices SET revoked_at = ?1 WHERE id = ?2 AND user_id = ?3 AND revoked_at IS NULL", params![now_ms() as i64, id, user])?))
        .await?;
    Ok(Redirect::to("/devices"))
}
