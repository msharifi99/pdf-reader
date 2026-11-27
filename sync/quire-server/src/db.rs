//! SQLite storage. Entity tables are built from `quire_sync_core::schema`: every field `f` is a column
//! `f` plus `f_hlc` (its last-writer-wins register), and every row carries `user_id`.

use quire_sync_core::merge::{Conflict, Scan, Store};
use quire_sync_core::protocol::{Fields, Register};
use quire_sync_core::schema::{self, Kind, ENTITIES};
use quire_sync_core::{Clock, Hlc};
use rusqlite::types::{Value as Sql, ValueRef};
use rusqlite::{params, Connection, OptionalExtension};
use serde_json::Value;

/// Single user for now (PRD D6); the column is there so more users need no migration.
pub const USER: &str = "default";

pub fn open(path: &std::path::Path) -> rusqlite::Result<Connection> {
    let c = Connection::open(path)?;
    c.pragma_update(None, "journal_mode", "WAL")?;
    c.pragma_update(None, "synchronous", "NORMAL")?;
    c.busy_timeout(std::time::Duration::from_secs(5))?;
    migrate(&c)?;
    Ok(c)
}

fn sql_type(k: Kind) -> &'static str {
    match k {
        Kind::Int | Kind::Bool => "INTEGER",
        Kind::Real => "REAL",
        _ => "TEXT",
    }
}

fn migrate(c: &Connection) -> rusqlite::Result<()> {
    c.execute_batch(
        "CREATE TABLE IF NOT EXISTS devices(id TEXT PRIMARY KEY, user_id TEXT NOT NULL, name TEXT NOT NULL, kind TEXT NOT NULL,
            token_sha256 TEXT NOT NULL UNIQUE, created_at INTEGER NOT NULL, last_seen_at INTEGER, revoked_at INTEGER);
         CREATE TABLE IF NOT EXISTS pairing_codes(code_sha256 TEXT PRIMARY KEY, user_id TEXT NOT NULL, expires_at INTEGER NOT NULL, used_at INTEGER);
         CREATE TABLE IF NOT EXISTS changes(seq INTEGER PRIMARY KEY AUTOINCREMENT, user_id TEXT NOT NULL, entity TEXT NOT NULL,
            entity_id TEXT NOT NULL, UNIQUE(user_id, entity, entity_id));
         CREATE TABLE IF NOT EXISTS conflicts(id INTEGER PRIMARY KEY, user_id TEXT NOT NULL, entity TEXT NOT NULL, entity_id TEXT NOT NULL,
            field TEXT NOT NULL, value TEXT, hlc TEXT NOT NULL, device_id TEXT NOT NULL, winner_value TEXT, winner_hlc TEXT NOT NULL);
         CREATE TABLE IF NOT EXISTS uploads(id TEXT PRIMARY KEY, user_id TEXT NOT NULL, device_id TEXT NOT NULL, sha256 TEXT NOT NULL,
            size INTEGER NOT NULL, metadata TEXT NOT NULL, received TEXT NOT NULL DEFAULT '[]', expires_at INTEGER NOT NULL);
         CREATE TABLE IF NOT EXISTS meta(key TEXT PRIMARY KEY, value TEXT NOT NULL);
         CREATE TABLE IF NOT EXISTS device_downloads(device_id TEXT NOT NULL, book_id TEXT NOT NULL, PRIMARY KEY(device_id, book_id));",
    )?;
    for e in ENTITIES {
        c.execute_batch(&format!(
            "CREATE TABLE IF NOT EXISTS {}(user_id TEXT NOT NULL, id TEXT NOT NULL, PRIMARY KEY(user_id, id))",
            e.table
        ))?;
        // Add any column the schema gained since the table was made.
        let have: Vec<String> = c.prepare(&format!("PRAGMA table_info({})", e.table))?.query_map([], |r| r.get(1))?.collect::<Result<_, _>>()?;
        for f in e.fields {
            if !have.iter().any(|h| h == f.name) {
                c.execute_batch(&format!("ALTER TABLE {t} ADD COLUMN {n} {ty}; ALTER TABLE {t} ADD COLUMN {n}_hlc TEXT;", t = e.table, n = f.name, ty = sql_type(f.kind)))?;
            }
        }
    }
    c.execute_batch(
        "CREATE UNIQUE INDEX IF NOT EXISTS books_sha256 ON books(user_id, sha256) WHERE coalesce(purged, 0) = 0;
         CREATE INDEX IF NOT EXISTS annotations_book ON annotations(user_id, book_id);",
    )
}

fn to_sql(k: Kind, v: &Value) -> Sql {
    match (k, v) {
        (_, Value::Null) => Sql::Null,
        (Kind::Text, Value::String(s)) => Sql::Text(s.clone()),
        (Kind::Int, Value::Number(n)) => Sql::Integer(n.as_i64().unwrap_or_default()),
        (Kind::Real, Value::Number(n)) => Sql::Real(n.as_f64().unwrap_or_default()),
        (Kind::Bool, Value::Bool(b)) => Sql::Integer(i64::from(*b)),
        (_, v) => Sql::Text(v.to_string()),
    }
}

fn from_sql(k: Kind, v: ValueRef<'_>) -> Value {
    match (k, v) {
        (_, ValueRef::Null) => Value::Null,
        (Kind::Bool, ValueRef::Integer(i)) => Value::Bool(i != 0),
        (Kind::Text, ValueRef::Text(t)) => Value::String(String::from_utf8_lossy(t).into_owned()),
        (_, ValueRef::Integer(i)) => Value::from(i),
        (_, ValueRef::Real(f)) => Value::from(f),
        (_, ValueRef::Text(t)) => serde_json::from_slice(t).unwrap_or(Value::Null),
        (_, ValueRef::Blob(_)) => Value::Null,
    }
}

fn hlc_text(h: &Hlc) -> String {
    h.to_string()
}

/// The core merge rules' view of one user's records, inside the caller's transaction.
pub struct SqlStore<'a> {
    pub c: &'a Connection,
    pub user: &'a str,
}

impl SqlStore<'_> {
    fn ent(entity: &str) -> &'static schema::Entity {
        schema::entity(entity).expect("entity validated before storage")
    }

    fn cols(e: &schema::Entity) -> String {
        e.fields.iter().map(|f| format!("{n}, {n}_hlc", n = f.name)).collect::<Vec<_>>().join(", ")
    }

    fn row(e: &schema::Entity, r: &rusqlite::Row<'_>, from: usize) -> rusqlite::Result<Fields> {
        let mut out = Fields::new();
        for (i, f) in e.fields.iter().enumerate() {
            let hlc: Option<String> = r.get(from + 2 * i + 1)?;
            if let Some(h) = hlc.and_then(|h| h.parse().ok()) {
                out.insert(f.name.to_string(), Register { value: from_sql(f.kind, r.get_ref(from + 2 * i)?), hlc: h });
            }
        }
        Ok(out)
    }
}

impl Store for SqlStore<'_> {
    type Error = rusqlite::Error;

    fn get(&self, entity: &str, id: &str) -> rusqlite::Result<Option<Fields>> {
        let e = Self::ent(entity);
        self.c
            .prepare_cached(&format!("SELECT {} FROM {} WHERE user_id = ?1 AND id = ?2", Self::cols(e), e.table))?
            .query_row(params![self.user, id], |r| Self::row(e, r, 0))
            .optional()
    }

    fn put(&mut self, entity: &str, id: &str, fields: &Fields) -> rusqlite::Result<()> {
        let e = Self::ent(entity);
        let mut vals: Vec<Sql> = vec![Sql::Text(self.user.into()), Sql::Text(id.into())];
        for f in e.fields {
            let r = fields.get(f.name);
            vals.push(r.map_or(Sql::Null, |r| to_sql(f.kind, &r.value)));
            vals.push(r.map_or(Sql::Null, |r| Sql::Text(hlc_text(&r.hlc))));
        }
        let names: Vec<String> = e.fields.iter().flat_map(|f| [f.name.to_string(), format!("{}_hlc", f.name)]).collect();
        let marks = (1..=vals.len()).map(|i| format!("?{i}")).collect::<Vec<_>>().join(", ");
        let set = names.iter().map(|n| format!("{n} = excluded.{n}")).collect::<Vec<_>>().join(", ");
        self.c
            .prepare_cached(&format!(
                "INSERT INTO {t}(user_id, id, {cols}) VALUES ({marks}) ON CONFLICT(user_id, id) DO UPDATE SET {set}",
                t = e.table,
                cols = names.join(", ")
            ))?
            .execute(rusqlite::params_from_iter(vals))?;
        self.c
            .prepare_cached("INSERT OR REPLACE INTO changes(user_id, entity, entity_id) VALUES (?1, ?2, ?3)")?
            .execute(params![self.user, entity, id])?;
        Ok(())
    }

    fn scan(&self, entity: &str, scan: Scan<'_>) -> rusqlite::Result<Vec<(String, Fields)>> {
        let e = Self::ent(entity);
        let (cond, arg) = match scan {
            Scan::All => ("1 = 1", String::new()),
            Scan::BookId(b) => ("book_id = ?2", b.to_string()),
            Scan::IdPrefix(p) => ("substr(id, 1, length(?2)) = ?2", p.to_string()),
        };
        let sql = format!("SELECT id, {} FROM {} WHERE user_id = ?1 AND ({cond} OR ?2 IS NULL)", Self::cols(e), e.table);
        let arg = if matches!(scan, Scan::All) { None } else { Some(arg) };
        let mut st = self.c.prepare_cached(&sql)?;
        let rows = st.query_map(params![self.user, arg], |r| Ok((r.get::<_, String>(0)?, Self::row(e, r, 1)?)))?;
        rows.collect()
    }

    fn conflict(&mut self, c: Conflict) -> rusqlite::Result<()> {
        self.c.execute(
            "INSERT INTO conflicts(user_id, entity, entity_id, field, value, hlc, device_id, winner_value, winner_hlc)
             VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9)",
            params![self.user, c.entity, c.id, c.field, c.loser.value.to_string(), hlc_text(&c.loser.hlc), c.loser.hlc.device, c.winner.value.to_string(), hlc_text(&c.winner.hlc)],
        )?;
        Ok(())
    }
}

/// The server's clock, persisted so it never goes back across restarts.
pub fn load_clock(c: &Connection) -> rusqlite::Result<Clock> {
    let last: Option<String> = c.query_row("SELECT value FROM meta WHERE key = 'server_hlc'", [], |r| r.get(0)).optional()?;
    Ok(Clock::new("server", last.and_then(|s| s.parse().ok()), 0))
}

pub fn save_clock(c: &Connection, clock: &Clock) -> rusqlite::Result<()> {
    c.execute("INSERT OR REPLACE INTO meta(key, value) VALUES ('server_hlc', ?1)", params![clock.last().to_string()])?;
    Ok(())
}
