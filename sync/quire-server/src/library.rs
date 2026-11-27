//! Web UI, phase 4 (PRD D13): library browsing and search, drag-and-drop upload, metadata and cover edits,
//! collections, Trash, the conflict log and highlight export. Server-rendered like the Devices page.
//! Every edit is an op from a hidden "web" Device through the same merge as Device ops, so it syncs,
//! wins or loses by HLC, and lands in the conflict log like any other edit.

use crate::db::{self, SqlStore, USER};
use crate::files;
use crate::web::{esc, require, shell, web_user};
use crate::{now_ms, random_hex, sha256_hex, Error, Shared};
use axum::body::Bytes;
use axum::extract::{DefaultBodyLimit, Form, Path, Query, Request, State};
use axum::http::{header, HeaderMap, StatusCode};
use axum::response::{Html, IntoResponse, Redirect, Response};
use axum::routing::{get, post, put};
use axum::{Json, Router};
use quire_sync_core::merge::{self, ApplyError};
use quire_sync_core::protocol::{Op, Register, CHUNK_SIZE};
use quire_sync_core::schema::{BOOK, COLLECTION, COLLECTION_BOOK};
use quire_sync_core::Clock;
use rusqlite::{params, Connection, OptionalExtension};
use serde::Deserialize;
use serde_json::{json, Value};
use std::collections::HashMap;

const DAY_MS: u64 = 86_400_000;

pub fn routes() -> Router<Shared> {
    const MB: usize = 1024 * 1024;
    Router::new()
        .route("/books/{id}", get(book_page).post(save_book))
        .route("/books/{id}/collections", post(save_memberships))
        .route("/books/{id}/trash", post(trash))
        .route("/books/{id}/restore", post(restore))
        .route("/books/{id}/highlights.md", get(export))
        .route("/books/{id}/file", get(file))
        .route("/books/{id}/cover", get(cover).put(put_cover).layer(DefaultBodyLimit::max(10 * MB)))
        .route("/trash", get(trash_page))
        .route("/collections", get(collections_page).post(new_collection))
        .route("/collections/{id}/rename", post(rename_collection))
        .route("/collections/{id}/delete", post(delete_collection))
        .route("/conflicts", get(conflicts_page))
        .route("/uploads", post(upload_start))
        .route("/uploads/{id}/chunks/{n}", put(upload_chunk).layer(DefaultBodyLimit::max(CHUNK_SIZE as usize + MB)))
        .route("/uploads/{id}/complete", post(upload_complete))
}

// ---- writes: the web Device ----

/// The hidden Device that signs web UI edits (its token is random and never handed out).
fn web_device(c: &Connection) -> rusqlite::Result<String> {
    if let Some(id) = c.query_row("SELECT id FROM devices WHERE user_id = ?1 AND kind = 'webui'", params![USER], |r| r.get(0)).optional()? {
        return Ok(id);
    }
    let id = uuid::Uuid::now_v7().to_string();
    c.execute(
        "INSERT INTO devices(id, user_id, name, kind, token_sha256, created_at) VALUES (?1, ?2, 'Web UI', 'webui', ?3, ?4)",
        params![id, USER, sha256_hex(random_hex(32).as_bytes()), now_ms() as i64],
    )?;
    Ok(id)
}

/// One web edit as an op through the core merge, stamped by the web Device's own clock.
pub(crate) fn web_apply(c: &mut Connection, entity: &str, id: &str, vals: &[(&str, Value)]) -> Result<(), Error> {
    let tx = c.transaction()?;
    let dev = web_device(&tx)?;
    let now = now_ms();
    let mut server = db::load_clock(&tx)?;
    let last = tx.query_row("SELECT value FROM meta WHERE key = 'web_hlc'", [], |r| r.get::<_, String>(0)).optional()?.and_then(|s| s.parse().ok());
    let mut clock = Clock::new(dev.clone(), last, 0);
    clock.observe(server.last());
    let hlc = clock.now(now);
    let fields = vals.iter().map(|(k, v)| (k.to_string(), Register { value: v.clone(), hlc: hlc.clone() })).collect();
    let op = Op { op_id: uuid::Uuid::now_v7().to_string(), entity: entity.into(), id: id.into(), fields };
    merge::apply(&mut SqlStore { c: &tx, user: USER }, &mut server, now, &dev, &op).map_err(|e| match e {
        ApplyError::Reject(r) => Error::bad(r.code(), format!("Rejected: {r:?}")),
        ApplyError::Store(e) => e.into(),
    })?;
    db::save_clock(&tx, &server)?;
    tx.execute("INSERT OR REPLACE INTO meta(key, value) VALUES ('web_hlc', ?1)", params![clock.last().to_string()])?;
    tx.commit()?;
    Ok(())
}

async fn apply(s: &Shared, entity: &'static str, id: String, vals: Vec<(&'static str, Value)>) -> Result<(), Error> {
    if vals.is_empty() {
        return Ok(());
    }
    s.db(move |c| web_apply(c, entity, &id, &vals)).await?;
    s.changed(USER);
    Ok(())
}

// ---- reads ----

struct Book {
    id: String,
    title: String,
    author: String,
    format: String,
    size: i64,
    cover_rev: Option<i64>,
    status: String,
    series: String,
    series_index: Option<f64>,
    fraction: Option<f64>,
    read_on: Option<String>,
    deleted_ms: Option<u64>,
}

const BOOK_SQL: &str = "SELECT b.id, coalesce(b.title, ''), coalesce(b.author, ''), coalesce(b.format, ''), coalesce(b.size, 0), b.cover_rev,
    coalesce(b.status, 'unread'), coalesce(b.series, ''), b.series_index, json_extract(p.position, '$.fraction'),
    coalesce((SELECT name FROM devices d WHERE d.id = json_extract(p.position, '$.device_id')), json_extract(p.position, '$.device_name')),
    CASE WHEN b.deleted = 1 THEN b.deleted_hlc END
    FROM books b LEFT JOIN progress p ON p.user_id = b.user_id AND p.id = b.id
    WHERE b.user_id = ?1 AND coalesce(b.purged, 0) = 0";

fn book_row(r: &rusqlite::Row<'_>) -> rusqlite::Result<Book> {
    let deleted: Option<String> = r.get(11)?;
    Ok(Book {
        id: r.get(0)?,
        title: r.get(1)?,
        author: r.get(2)?,
        format: r.get(3)?,
        size: r.get(4)?,
        cover_rev: r.get(5)?,
        status: r.get(6)?,
        series: r.get(7)?,
        series_index: r.get(8)?,
        fraction: r.get(9)?,
        read_on: r.get(10)?,
        deleted_ms: deleted.and_then(|h| h.get(..16)?.parse().ok()),
    })
}

fn get_book(c: &Connection, id: &str) -> Result<Book, Error> {
    c.query_row(&format!("{BOOK_SQL} AND b.id = ?2"), params![USER, id], book_row).optional()?.ok_or_else(Error::not_found)
}

fn collections(c: &Connection) -> rusqlite::Result<Vec<(String, String)>> {
    c.prepare("SELECT id, coalesce(name, '') FROM collections WHERE user_id = ?1 AND coalesce(deleted, 0) = 0 AND merged_into IS NULL ORDER BY name COLLATE NOCASE")?
        .query_map(params![USER], |r| Ok((r.get(0)?, r.get(1)?)))?
        .collect()
}

fn title_of(b: &Book) -> &str {
    if b.title.trim().is_empty() {
        "Untitled"
    } else {
        &b.title
    }
}

pub(crate) fn fmt_size(bytes: i64) -> String {
    let b = bytes as f64;
    if b >= 1e9 {
        format!("{:.1} GB", b / 1e9)
    } else if b >= 1e6 {
        format!("{:.1} MB", b / 1e6)
    } else {
        format!("{} KB", (b / 1e3).ceil() as i64)
    }
}

/// Civil date (UTC) of a Unix time in ms (Howard Hinnant's days-to-civil).
pub fn ymd(ms: u64) -> (i64, u32, u32) {
    let z = (ms / DAY_MS) as i64 + 719_468;
    let era = z.div_euclid(146_097);
    let doe = z.rem_euclid(146_097);
    let yoe = (doe - doe / 1460 + doe / 36_524 - doe / 146_096) / 365;
    let doy = doe - (365 * yoe + yoe / 4 - yoe / 100);
    let mp = (5 * doy + 2) / 153;
    let d = (doy - (153 * mp + 2) / 5 + 1) as u32;
    let m = if mp < 10 { mp + 3 } else { mp - 9 } as u32;
    (yoe + era * 400 + i64::from(m <= 2), m, d)
}

fn cover_html(b: &Book, class: &str) -> String {
    match b.cover_rev {
        Some(rev) => format!(r#"<img class="{class}" src="/books/{}/cover?rev={rev}" alt="" loading="lazy">"#, esc(&b.id)),
        None => format!(r#"<div class="{class} blank"><span>{}</span><small>{}</small></div>"#, esc(title_of(b)), esc(&b.format.to_uppercase())),
    }
}

fn status_text(b: &Book) -> String {
    match (b.status.as_str(), b.fraction) {
        ("finished", _) => "Finished".into(),
        (_, Some(f)) if f > 0.0 => format!("{}%", (f * 100.0).round() as i64),
        _ => "New".into(),
    }
}

// ---- Library ----

#[derive(Deserialize, Default)]
pub struct LibQuery {
    q: Option<String>,
    c: Option<String>,
    sort: Option<String>,
}

pub async fn library_page(s: &Shared, q: LibQuery) -> Result<Html<String>, Error> {
    let (search, coll, sort) = (q.q.unwrap_or_default().trim().to_string(), q.c.unwrap_or_default(), q.sort.unwrap_or_default());
    let (srch, cl, so) = (search.clone(), coll.clone(), sort.clone());
    let (books, cols): (Vec<Book>, Vec<(String, String)>) = s
        .db(move |c| {
            let order = match so.as_str() {
                "title" => "b.title COLLATE NOCASE",
                "author" => "b.author COLLATE NOCASE, b.title COLLATE NOCASE",
                _ => "b.added_at DESC",
            };
            let sql = format!(
                "{BOOK_SQL} AND coalesce(b.deleted, 0) = 0
                 AND (?2 = '' OR b.title LIKE '%' || ?2 || '%' OR b.author LIKE '%' || ?2 || '%' OR b.series LIKE '%' || ?2 || '%')
                 AND (?3 = '' OR EXISTS (SELECT 1 FROM collection_books m WHERE m.user_id = b.user_id AND m.id = ?3 || ':' || b.id AND m.member = 1))
                 ORDER BY {order}"
            );
            let books = c.prepare(&sql)?.query_map(params![USER, srch, cl], book_row)?.collect::<Result<_, _>>()?;
            Ok((books, collections(c)?))
        })
        .await?;
    let opt = |v: &str, label: &str, cur: &str| format!(r#"<option value="{}"{}>{}</option>"#, esc(v), if v == cur { " selected" } else { "" }, esc(label));
    let mut body = format!(
        r#"<div class="row head"><h1>Library</h1><span class="muted">{n} {books}</span></div>
<form class="row" method="get" action="/"><input type="search" name="q" value="{q}" placeholder="Title, author or series" aria-label="Search">
<select name="c" aria-label="Collection" onchange="this.form.submit()">{all}{cols}</select>
<select name="sort" aria-label="Sort" onchange="this.form.submit()">{s1}{s2}{s3}</select><button>Search</button></form>
<div id="drop" class="drop">Drop books anywhere on this page, or <label class="link"><input type="file" id="pick" multiple hidden>choose files</label>. They join your Remote Library and reach every Device on its next sync.</div><div id="up"></div>"#,
        n = books.len(),
        books = if books.len() == 1 { "book" } else { "books" },
        q = esc(&search),
        all = opt("", "All books", &coll),
        cols = cols.iter().map(|(id, name)| opt(id, name, &coll)).collect::<String>(),
        s1 = opt("", "Recently added", &sort),
        s2 = opt("title", "Title", &sort),
        s3 = opt("author", "Author", &sort),
    );
    if books.is_empty() {
        body += if search.is_empty() && coll.is_empty() { r#"<p class="muted">No books yet. Drop some here, or add them from a Device.</p>"# } else { r#"<p class="muted">Nothing matches.</p>"# };
    } else {
        body += r#"<ul class="grid">"#;
        for b in &books {
            body += &format!(
                r#"<li><a href="/books/{id}">{cover}<b>{t}</b><span class="muted">{a}</span><span class="muted small">{f} · {st}</span></a></li>"#,
                id = esc(&b.id),
                cover = cover_html(b, "cover"),
                t = esc(title_of(b)),
                a = esc(&b.author),
                f = esc(&b.format.to_uppercase()),
                st = status_text(b),
            );
        }
        body += "</ul>";
    }
    body += UPLOAD_JS;
    Ok(shell("library", &body))
}

/// Chunked upload from the browser: 32 MiB chunks (under Cloudflare's 100 MB body limit), each retried.
const UPLOAD_JS: &str = r#"<script>
const up=document.getElementById('up'),drop=document.getElementById('drop'),pick=document.getElementById('pick');
async function send(f){const row=document.createElement('div');row.className='muted';up.append(row);const say=t=>row.textContent=f.name+' · '+t;
try{let r=await fetch('/uploads',{method:'POST',headers:{'content-type':'application/json'},body:JSON.stringify({size:f.size,name:f.name})});let j=await r.json();if(!r.ok)throw j.message;
const cs=j.chunk_size,n=Math.ceil(f.size/cs);
for(let i=0;i<n;i++){say('uploading '+Math.floor(i/n*100)+'%');for(let t=1;;t++){try{r=await fetch('/uploads/'+j.upload_id+'/chunks/'+i,{method:'PUT',body:f.slice(i*cs,Math.min(f.size,(i+1)*cs))});if(r.ok)break;if(r.status<500)throw (await r.json()).message}catch(e){if(typeof e==='string'||t>4)throw e;await new Promise(z=>setTimeout(z,2000*t))}}}
say('checking…');r=await fetch('/uploads/'+j.upload_id+'/complete',{method:'POST'});j=await r.json();if(!r.ok)throw j.message;say('in your Library');return 1}
catch(e){say('couldn’t add it: '+e);row.className='err';return 0}}
async function all(fs){let ok=0;for(const f of [...fs])ok+=await send(f);if(ok)setTimeout(()=>location.reload(),900)}
pick.onchange=()=>all(pick.files);
addEventListener('dragover',e=>{e.preventDefault();drop.classList.add('on')});
addEventListener('dragleave',e=>{if(!e.relatedTarget)drop.classList.remove('on')});
addEventListener('drop',e=>{e.preventDefault();drop.classList.remove('on');if(e.dataTransfer.files.length)all(e.dataTransfer.files)});
</script>"#;

// ---- Book ----

struct Ann {
    kind: String,
    color: String,
    quote: String,
    note: String,
    label: String,
    order: f64,
    place: String,
}

fn annotations(c: &Connection, book: &str) -> rusqlite::Result<Vec<Ann>> {
    let mut v: Vec<Ann> = c
        .prepare(
            "SELECT coalesce(kind, 'highlight'), coalesce(color, 'yellow'), anchor, coalesce(note, ''), coalesce(label, '')
             FROM annotations WHERE user_id = ?1 AND book_id = ?2 AND coalesce(deleted, 0) = 0 AND merged_into IS NULL",
        )?
        .query_map(params![USER, book], |r| {
            let anchor: Value = r.get::<_, Option<String>>(2)?.and_then(|a| serde_json::from_str(&a).ok()).unwrap_or(Value::Null);
            let start = &anchor["start"];
            let page = start["fixed"]["page"].as_i64();
            let fraction = start["fraction"].as_f64().unwrap_or(0.0);
            Ok(Ann {
                kind: r.get(0)?,
                color: r.get(1)?,
                quote: anchor["quote"]["exact"].as_str().unwrap_or("").to_string(),
                note: r.get(3)?,
                label: r.get(4)?,
                order: page.map_or(fraction, |p| p as f64 + fraction / 1e3),
                place: page.map_or_else(|| format!("{}%", (fraction * 100.0).round() as i64), |p| format!("p. {}", p + 1)),
            })
        })?
        .collect::<Result<_, _>>()?;
    v.sort_by(|a, b| a.order.total_cmp(&b.order));
    Ok(v)
}

async fn book_page(State(s): State<Shared>, headers: HeaderMap, Path(id): Path<String>) -> Result<Response, Error> {
    if web_user(&s, &headers).is_none() {
        return Ok(Redirect::to("/").into_response());
    }
    let bid = id.clone();
    let (b, anns, cols, member) = s
        .db(move |c| {
            let b = get_book(c, &bid)?;
            let member: Vec<String> = c
                .prepare("SELECT substr(id, 1, instr(id, ':') - 1) FROM collection_books WHERE user_id = ?1 AND substr(id, instr(id, ':') + 1) = ?2 AND member = 1")?
                .query_map(params![USER, bid], |r| r.get(0))?
                .collect::<Result<_, _>>()?;
            Ok((b, annotations(c, &bid)?, collections(c)?, member))
        })
        .await?;
    let id = esc(&id);
    let progress = match (&b.fraction, &b.read_on) {
        (Some(f), Some(dev)) => format!("{}% read, last on {}", (f * 100.0).round() as i64, esc(dev)),
        (Some(f), None) => format!("{}% read", (f * 100.0).round() as i64),
        _ => "Not started".into(),
    };
    let sel = |v: &str| format!(r#"<option value="{v}"{}>{}</option>"#, if b.status == v { " selected" } else { "" }, v[..1].to_uppercase() + &v[1..]);
    let mut body = format!(
        r#"<p><a href="/">← Library</a></p><div class="book">{cover}<div><h1>{t}</h1><p class="muted">{a}</p>
<p class="muted">{f} · {size} · {progress}</p>
<p class="row"><a class="btn" href="/books/{id}/file">Download file</a><label class="link">Change cover<input type="file" id="cover" accept="image/*" hidden></label></p></div></div>"#,
        cover = cover_html(&b, "cover big"),
        t = esc(title_of(&b)),
        a = esc(&b.author),
        f = esc(&b.format.to_uppercase()),
        size = fmt_size(b.size),
    );
    if let Some(ms) = b.deleted_ms {
        let left = (TRASH_DAYS - (now_ms().saturating_sub(ms) / DAY_MS) as i64).max(0);
        body += &format!(
            r#"<div class="box row">In the Trash on every Device; deleted for good in {left} {d}.<form method="post" action="/books/{id}/restore"><button>Restore</button></form></div>"#,
            d = if left == 1 { "day" } else { "days" }
        );
    }
    body += &format!(
        r#"<h2>Details</h2><form method="post" action="/books/{id}" class="fields">
<label>Title<input name="title" value="{t}" maxlength="500"></label><label>Author<input name="author" value="{a}" maxlength="500"></label>
<label>Series<input name="series" value="{se}" maxlength="500"></label><label>Number<input name="series_index" value="{si}" inputmode="decimal" size="5"></label>
<label>Status<select name="status">{s1}{s2}{s3}</select></label><div><button>Save</button></div></form>"#,
        t = esc(&b.title),
        a = esc(&b.author),
        se = esc(&b.series),
        si = b.series_index.map(|v| v.to_string()).unwrap_or_default(),
        s1 = sel("unread"),
        s2 = sel("reading"),
        s3 = sel("finished"),
    );
    body += "<h2>Collections</h2>";
    if cols.is_empty() {
        body += r#"<p class="muted">No collections yet. <a href="/collections">Make one</a>.</p>"#;
    } else {
        body += &format!(r#"<form method="post" action="/books/{id}/collections" class="row">"#);
        for (cid, name) in &cols {
            body += &format!(
                r#"<label class="chip"><input type="checkbox" name="c_{cid}"{}> {}</label>"#,
                if member.contains(cid) { " checked" } else { "" },
                esc(name),
                cid = esc(cid)
            );
        }
        body += "<button>Save</button></form>";
    }
    body += &format!(r#"<div class="row head"><h2>Highlights and notes</h2>{}</div>"#, if anns.is_empty() { String::new() } else { format!(r#"<a href="/books/{id}/highlights.md" download>Export Markdown</a>"#) });
    if anns.is_empty() {
        body += r#"<p class="muted">None yet.</p>"#;
    }
    for a in &anns {
        body += &if a.kind == "bookmark" {
            format!(r#"<div class="ann"><b>Bookmark</b>{} <span class="muted">· {}</span></div>"#, if a.label.is_empty() { String::new() } else { format!(": {}", esc(&a.label)) }, a.place)
        } else {
            format!(
                r#"<div class="ann"><blockquote class="hl-{c}">{q}</blockquote>{n}<div class="muted small">{p} · {c}</div></div>"#,
                c = esc(&a.color),
                q = esc(if a.quote.is_empty() { "…" } else { &a.quote }),
                n = if a.note.trim().is_empty() { String::new() } else { format!("<p>{}</p>", esc(a.note.trim())) },
                p = a.place
            )
        };
    }
    if b.deleted_ms.is_none() {
        body += &format!(
            r#"<h2>Remove</h2><form method="post" action="/books/{id}/trash" onsubmit="return confirm('Move it to the Trash on every Device? You can restore it for 30 days.')"><button class="danger">Move to Trash</button></form>"#
        );
    }
    body += r#"<script>const cv=document.getElementById('cover');cv.onchange=async()=>{const r=await fetch(location.pathname+'/cover',{method:'PUT',body:cv.files[0]});if(r.ok)location.reload();else alert((await r.json()).message)}</script>"#;
    Ok(shell("library", &body).into_response())
}

const TRASH_DAYS: i64 = (files::TRASH_MS / DAY_MS) as i64;

async fn save_book(State(s): State<Shared>, headers: HeaderMap, Path(id): Path<String>, Form(f): Form<HashMap<String, String>>) -> Result<Redirect, Error> {
    require(&s, &headers)?;
    let bid = id.clone();
    let b = s.db(move |c| get_book(c, &bid)).await?;
    let mut vals: Vec<(&'static str, Value)> = vec![];
    let text = |v: Option<&String>| v.map(|v| v.trim().to_string()).unwrap_or_default();
    for (name, cur) in [("title", &b.title), ("author", &b.author), ("series", &b.series)] {
        let new = text(f.get(name));
        if &new != cur {
            vals.push((name, if new.is_empty() && name != "author" { Value::Null } else { json!(new) }));
        }
    }
    let idx = text(f.get("series_index"));
    let idx = if idx.is_empty() { None } else { Some(idx.replace(',', ".").parse::<f64>().map_err(|_| Error::bad("bad_value", "The series number must be a number."))?) };
    if idx != b.series_index {
        vals.push(("series_index", idx.map_or(Value::Null, |v| json!(v))));
    }
    let status = text(f.get("status"));
    if !status.is_empty() && status != b.status {
        vals.push(("status", json!(status)));
    }
    apply(&s, BOOK, id.clone(), vals).await?;
    Ok(Redirect::to(&format!("/books/{id}")))
}

async fn save_memberships(State(s): State<Shared>, headers: HeaderMap, Path(id): Path<String>, Form(f): Form<HashMap<String, String>>) -> Result<Redirect, Error> {
    require(&s, &headers)?;
    let bid = id.clone();
    let (cols, member) = s
        .db(move |c| {
            get_book(c, &bid)?;
            let member: Vec<String> = c
                .prepare("SELECT substr(id, 1, instr(id, ':') - 1) FROM collection_books WHERE user_id = ?1 AND substr(id, instr(id, ':') + 1) = ?2 AND member = 1")?
                .query_map(params![USER, bid], |r| r.get(0))?
                .collect::<Result<_, _>>()?;
            Ok((collections(c)?, member))
        })
        .await?;
    for (cid, _) in cols {
        let want = f.contains_key(&format!("c_{cid}"));
        if want != member.contains(&cid) {
            apply(&s, COLLECTION_BOOK, format!("{cid}:{id}"), vec![("member", json!(want))]).await?;
        }
    }
    Ok(Redirect::to(&format!("/books/{id}")))
}

async fn trash(State(s): State<Shared>, headers: HeaderMap, Path(id): Path<String>) -> Result<Redirect, Error> {
    require(&s, &headers)?;
    apply(&s, BOOK, id, vec![("deleted", json!(true))]).await?;
    Ok(Redirect::to("/trash"))
}

async fn restore(State(s): State<Shared>, headers: HeaderMap, Path(id): Path<String>) -> Result<Redirect, Error> {
    require(&s, &headers)?;
    apply(&s, BOOK, id.clone(), vec![("deleted", json!(false))]).await?;
    Ok(Redirect::to(&format!("/books/{id}")))
}

/// Story 34: the same Markdown the apps export (front matter, quote blocks, place and color tag).
/// The server knows no chapter titles, so there are no chapter headings.
async fn export(State(s): State<Shared>, headers: HeaderMap, Path(id): Path<String>) -> Result<Response, Error> {
    require(&s, &headers)?;
    let (b, anns) = s.db(move |c| Ok((get_book(c, &id)?, annotations(c, &id)?))).await?;
    let one = |s: &str| s.split_whitespace().collect::<Vec<_>>().join(" ");
    let yaml = |s: &str| Value::String(s.to_string()).to_string();
    let (y, m, d) = ymd(now_ms());
    let mut out = vec!["---".to_string(), format!("title: {}", yaml(title_of(&b))), format!("author: {}", yaml(&b.author)), format!("format: {}", b.format), format!("exported: {y:04}-{m:02}-{d:02}"), "tags: [quire]".into(), "---".into(), String::new(), format!("# {}", one(title_of(&b)))];
    if !b.author.is_empty() {
        out.extend([String::new(), format!("*{}*", one(&b.author))]);
    }
    for a in &anns {
        out.push(String::new());
        if a.kind == "bookmark" {
            out.push(format!("- **Bookmark**{} · {}", if a.label.is_empty() { String::new() } else { format!(": {}", one(&a.label)) }, a.place));
            continue;
        }
        let q = if a.quote.trim().is_empty() { "…" } else { a.quote.trim() };
        out.push(q.lines().map(|l| if l.trim().is_empty() { ">".to_string() } else { format!("> {}", l.trim()) }).collect::<Vec<_>>().join("\n"));
        if !a.note.trim().is_empty() {
            out.extend([String::new(), a.note.trim().to_string()]);
        }
        out.extend([String::new(), format!("{} · #highlight/{}", a.place, a.color)]);
    }
    let name: String = one(title_of(&b)).chars().filter(|c| !r#"<>:"/\|?*"#.contains(*c) && !c.is_control()).take(120).collect();
    let disp = format!("attachment; filename*=UTF-8''{}", pct(&format!("{} - highlights.md", if name.is_empty() { "Book" } else { &name })));
    Ok(([(header::CONTENT_TYPE, "text/markdown; charset=utf-8".to_string()), (header::CONTENT_DISPOSITION, disp)], out.join("\n") + "\n").into_response())
}

/// RFC 5987 percent-encoding for a Content-Disposition filename.
fn pct(s: &str) -> String {
    s.bytes().map(|b| if b.is_ascii_alphanumeric() || b"-._~".contains(&b) { (b as char).to_string() } else { format!("%{b:02X}") }).collect()
}

async fn file(State(s): State<Shared>, headers: HeaderMap, Path(id): Path<String>, req: Request) -> Result<Response, Error> {
    require(&s, &headers)?;
    let bid = id.clone();
    let b = s.db(move |c| get_book(c, &bid)).await?;
    let mut res = files::serve_file(&s, USER.into(), id, req).await?;
    let name: String = title_of(&b).chars().filter(|c| !r#"<>:"/\|?*"#.contains(*c) && !c.is_control()).take(120).collect();
    if let Ok(v) = format!("attachment; filename*=UTF-8''{}.{}", pct(name.trim()), pct(&b.format)).parse() {
        res.headers_mut().insert(header::CONTENT_DISPOSITION, v);
    }
    Ok(res)
}

#[derive(Deserialize)]
struct Rev {
    rev: Option<i64>,
}

async fn cover(State(s): State<Shared>, headers: HeaderMap, Path(id): Path<String>, Query(q): Query<Rev>) -> Result<Response, Error> {
    require(&s, &headers)?;
    files::get_cover(&s, USER.into(), id, q.rev).await
}

async fn put_cover(State(s): State<Shared>, headers: HeaderMap, Path(id): Path<String>, body: Bytes) -> Result<Json<Value>, Error> {
    require(&s, &headers)?;
    Ok(Json(json!({ "cover_rev": files::set_cover(&s, USER.into(), id, body).await? })))
}

// ---- Trash ----

async fn trash_page(State(s): State<Shared>, headers: HeaderMap) -> Result<Response, Error> {
    if web_user(&s, &headers).is_none() {
        return Ok(Redirect::to("/").into_response());
    }
    let books: Vec<Book> = s.db(|c| Ok(c.prepare(&format!("{BOOK_SQL} AND b.deleted = 1 ORDER BY b.deleted_hlc DESC"))?.query_map(params![USER], book_row)?.collect::<Result<_, _>>()?)).await?;
    let mut body = String::from(r#"<h1>Trash</h1><p class="muted">Books removed from the Remote Library on any Device. Each is deleted for good 30 days after it was removed; until then Restore brings it back everywhere.</p>"#);
    if books.is_empty() {
        body += r#"<p class="muted">The Trash is empty.</p>"#;
    } else {
        body += "<table><tr><th>Book</th><th>Deleted for good in</th><th></th></tr>";
        for b in &books {
            let left = (TRASH_DAYS - (now_ms().saturating_sub(b.deleted_ms.unwrap_or(0)) / DAY_MS) as i64).max(0);
            body += &format!(
                r#"<tr><td><a href="/books/{id}">{t}</a> <span class="muted">{a}</span></td><td>{left} {d}</td><td><form method="post" action="/books/{id}/restore"><button class="plain">Restore</button></form></td></tr>"#,
                id = esc(&b.id),
                t = esc(title_of(b)),
                a = esc(&b.author),
                d = if left == 1 { "day" } else { "days" }
            );
        }
        body += "</table>";
    }
    Ok(shell("trash", &body).into_response())
}

// ---- Collections ----

async fn collections_page(State(s): State<Shared>, headers: HeaderMap) -> Result<Response, Error> {
    if web_user(&s, &headers).is_none() {
        return Ok(Redirect::to("/").into_response());
    }
    let rows: Vec<(String, String, i64)> = s
        .db(|c| {
            Ok(c.prepare(
                "SELECT c.id, coalesce(c.name, ''), (SELECT count(*) FROM collection_books m JOIN books b ON b.user_id = m.user_id AND m.id = c.id || ':' || b.id
                    WHERE m.user_id = c.user_id AND m.member = 1 AND coalesce(b.deleted, 0) = 0 AND coalesce(b.purged, 0) = 0)
                 FROM collections c WHERE c.user_id = ?1 AND coalesce(c.deleted, 0) = 0 AND c.merged_into IS NULL ORDER BY c.name COLLATE NOCASE",
            )?
            .query_map(params![USER], |r| Ok((r.get(0)?, r.get(1)?, r.get(2)?)))?
            .collect::<Result<_, _>>()?)
        })
        .await?;
    let mut body = String::from(
        r#"<h1>Collections</h1><form method="post" action="/collections" class="row box"><input name="name" placeholder="New collection" maxlength="200" required aria-label="Name"><button>Add</button></form>"#,
    );
    if rows.is_empty() {
        body += r#"<p class="muted">No collections yet.</p>"#;
    } else {
        body += "<table><tr><th>Name</th><th>Books</th><th></th></tr>";
        for (id, name, n) in &rows {
            body += &format!(
                r#"<tr><td><a href="/?c={id}">{n_}</a></td><td>{n}</td><td class="row"><form method="post" action="/collections/{id}/rename" class="row"><input name="name" value="{n_}" size="14" maxlength="200" required aria-label="Name"><button class="plain">Rename</button></form>
<form method="post" action="/collections/{id}/delete" onsubmit="return confirm('Delete this collection on every Device? Its books stay in the Library.')"><button class="plain">Delete</button></form></td></tr>"#,
                id = esc(id),
                n_ = esc(name)
            );
        }
        body += "</table>";
    }
    Ok(shell("collections", &body).into_response())
}

#[derive(Deserialize)]
struct NameForm {
    name: String,
}

fn clean_name(n: &str) -> Result<String, Error> {
    let n = n.trim().to_string();
    if n.is_empty() || n.chars().count() > 200 {
        return Err(Error::bad("bad_name", "Names are 1-200 characters."));
    }
    Ok(n)
}

async fn new_collection(State(s): State<Shared>, headers: HeaderMap, Form(f): Form<NameForm>) -> Result<Redirect, Error> {
    require(&s, &headers)?;
    let name = clean_name(&f.name)?;
    apply(&s, COLLECTION, uuid::Uuid::now_v7().to_string(), vec![("name", json!(name)), ("deleted", json!(false))]).await?;
    Ok(Redirect::to("/collections"))
}

async fn rename_collection(State(s): State<Shared>, headers: HeaderMap, Path(id): Path<String>, Form(f): Form<NameForm>) -> Result<Redirect, Error> {
    require(&s, &headers)?;
    apply(&s, COLLECTION, id, vec![("name", json!(clean_name(&f.name)?))]).await?;
    Ok(Redirect::to("/collections"))
}

async fn delete_collection(State(s): State<Shared>, headers: HeaderMap, Path(id): Path<String>) -> Result<Redirect, Error> {
    require(&s, &headers)?;
    apply(&s, COLLECTION, id, vec![("deleted", json!(true))]).await?;
    Ok(Redirect::to("/collections"))
}

// ---- Conflict log ----

async fn conflicts_page(State(s): State<Shared>, headers: HeaderMap) -> Result<Response, Error> {
    if web_user(&s, &headers).is_none() {
        return Ok(Redirect::to("/").into_response());
    }
    type Row = (String, String, String, Option<String>, String, Option<String>, Option<String>, Option<String>, Option<String>);
    let rows: Vec<Row> = s
        .db(|c| {
            Ok(c.prepare(
                "SELECT k.entity, k.entity_id, k.field, k.value, k.hlc, k.winner_value,
                    (SELECT name FROM devices WHERE id = k.device_id), (SELECT name FROM devices WHERE id = substr(k.winner_hlc, 23)),
                    CASE k.entity WHEN 'book' THEN (SELECT title FROM books WHERE user_id = k.user_id AND id = k.entity_id)
                      WHEN 'annotation' THEN (SELECT b.title FROM annotations a JOIN books b ON b.user_id = a.user_id AND b.id = a.book_id WHERE a.user_id = k.user_id AND a.id = k.entity_id)
                      WHEN 'collection' THEN (SELECT name FROM collections WHERE user_id = k.user_id AND id = k.entity_id) END
                 FROM conflicts k WHERE k.user_id = ?1 ORDER BY k.id DESC LIMIT 300",
            )?
            .query_map(params![USER], |r| Ok((r.get(0)?, r.get(1)?, r.get(2)?, r.get(3)?, r.get(4)?, r.get(5)?, r.get(6)?, r.get(7)?, r.get(8)?)))?
            .collect::<Result<_, _>>()?)
        })
        .await?;
    let shown = |v: &Option<String>| -> String {
        match v.as_deref().map(|t| serde_json::from_str::<Value>(t).unwrap_or(Value::String(t.into()))) {
            Some(Value::String(s)) => esc(&s),
            Some(Value::Null) | None => r#"<span class="muted">(empty)</span>"#.into(),
            Some(v) => esc(&v.to_string()),
        }
    };
    let mut body = String::from(
        r#"<h1>Conflict log</h1><p class="muted">When the same text was changed on two Devices, the later change won everywhere. The text it replaced is kept here.</p>"#,
    );
    if rows.is_empty() {
        body += r#"<p class="muted">No conflicts.</p>"#;
    } else {
        body += r#"<table><tr><th>When</th><th>What</th><th>Kept</th><th>Replaced</th></tr>"#;
        for (entity, id, field, value, hlc, winner, loser_dev, winner_dev, context) in &rows {
            let when: u64 = hlc.get(..16).and_then(|w| w.parse().ok()).unwrap_or(0);
            let what = match entity.as_str() {
                "book" => format!(r#"<a href="/books/{}">{}</a>"#, esc(id), esc(context.as_deref().unwrap_or("A book"))),
                "annotation" => format!("Note in {}", esc(context.as_deref().unwrap_or("a book"))),
                "collection" => format!("Collection {}", esc(context.as_deref().unwrap_or(""))),
                e => esc(e),
            };
            body += &format!(
                r#"<tr><td><time data-ms="{when}"></time></td><td>{what} <span class="muted">· {field}</span></td><td>{w}<div class="muted small">{wd}</div></td><td>{l}<div class="muted small">{ld}</div></td></tr>"#,
                field = esc(field),
                w = shown(winner),
                wd = esc(winner_dev.as_deref().unwrap_or("")),
                l = shown(value),
                ld = esc(loser_dev.as_deref().unwrap_or("")),
            );
        }
        body += "</table>";
    }
    Ok(shell("conflicts", &body).into_response())
}

// ---- Upload (story 8) ----

#[derive(Deserialize)]
struct StartReq {
    size: u64,
    name: String,
}

/// "The_Hobbit.epub" → "The Hobbit". The server can't read book metadata yet (PRD phase 5), so the
/// file name stands in for the title until someone edits it.
fn title_from_name(name: &str) -> String {
    let stem = name.rsplit(['/', '\\']).next().unwrap_or(name);
    let stem = stem.rsplit_once('.').map_or(stem, |(s, _)| s);
    stem.replace('_', " ").split_whitespace().collect::<Vec<_>>().join(" ").chars().take(300).collect()
}

async fn upload_start(State(s): State<Shared>, headers: HeaderMap, Json(r): Json<StartReq>) -> Result<Json<Value>, Error> {
    require(&s, &headers)?;
    if r.size == 0 || r.size > files::MAX_FILE {
        return Err(Error::bad("bad_size", "File size out of range."));
    }
    let title = title_from_name(&r.name);
    let meta = if title.is_empty() { json!({}) } else { json!({ "title": title }) }.to_string();
    let id = uuid::Uuid::now_v7().to_string();
    let (uid, size) = (id.clone(), r.size);
    s.db(move |c| {
        let dev = web_device(c)?;
        c.execute(
            "INSERT INTO uploads(id, user_id, device_id, sha256, size, metadata, expires_at) VALUES (?1, ?2, ?3, '', ?4, ?5, ?6)",
            params![uid, USER, dev, size as i64, meta, (now_ms() + DAY_MS) as i64],
        )?;
        Ok(())
    })
    .await?;
    let f = std::fs::OpenOptions::new().create(true).truncate(true).write(true).open(files::upload_path(&s, &id))?;
    f.set_len(r.size)?;
    Ok(Json(json!({ "upload_id": id, "chunk_size": CHUNK_SIZE })))
}

async fn upload_chunk(State(s): State<Shared>, headers: HeaderMap, Path((id, n)): Path<(String, u64)>, body: Bytes) -> Result<StatusCode, Error> {
    require(&s, &headers)?;
    files::write_chunk(&s, USER.into(), id, n, body).await?;
    Ok(StatusCode::NO_CONTENT)
}

async fn upload_complete(State(s): State<Shared>, headers: HeaderMap, Path(id): Path<String>) -> Result<Json<Value>, Error> {
    require(&s, &headers)?;
    Ok(Json(json!({ "book_id": files::finish(&s, USER.into(), id).await? })))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn dates_and_names() {
        assert_eq!(ymd(0), (1970, 1, 1));
        assert_eq!(ymd(1_795_795_075_408), (2026, 11, 27));
        assert_eq!(ymd(951_782_400_000), (2000, 2, 29));
        assert_eq!(title_from_name("C:\\books\\The_Hobbit.epub"), "The Hobbit");
        assert_eq!(title_from_name("no-extension"), "no-extension");
        assert_eq!(fmt_size(26_492), "27 KB");
        assert_eq!(pct("a b/ü.md"), "a%20b%2F%C3%BC.md");
    }
}
