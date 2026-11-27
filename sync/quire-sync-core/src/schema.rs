//! The synced entities and their fields. The server builds its SQLite tables from this list,
//! and the merge validates ops against it, so it is the single place a field is declared.

use serde_json::Value;

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Kind {
    Text,
    Int,
    Real,
    Bool,
    /// Any JSON, stored as text.
    Json,
    /// A Portable Position (validated).
    Position,
    /// An annotation anchor (validated).
    Anchor,
}

/// Who may write a field. `Server` fields are set by the server only (uploads, merges, purge).
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Writer {
    Device,
    Server,
}

#[derive(Debug)]
pub struct Field {
    pub name: &'static str,
    pub kind: Kind,
    pub writer: Writer,
}

#[derive(Debug)]
pub struct Entity {
    pub name: &'static str,
    pub table: &'static str,
    pub fields: &'static [Field],
}

const fn d(name: &'static str, kind: Kind) -> Field {
    Field { name, kind, writer: Writer::Device }
}
const fn s(name: &'static str, kind: Kind) -> Field {
    Field { name, kind, writer: Writer::Server }
}

use Kind::*;

pub const BOOK: &str = "book";
pub const PROGRESS: &str = "progress";
pub const ANNOTATION: &str = "annotation";
pub const COLLECTION: &str = "collection";
pub const COLLECTION_BOOK: &str = "collection_book";
pub const READING_SESSION: &str = "reading_session";

/// Ids: progress is keyed by Book ID; a collection membership by `<collection_id>:<book_id>`.
pub const ENTITIES: &[Entity] = &[
    Entity {
        name: BOOK,
        table: "books",
        fields: &[
            s("sha256", Text),
            s("size", Int),
            s("format", Text),
            s("cover_rev", Int),
            s("added_by_device", Text),
            s("added_at", Int),
            s("purged", Bool),
            d("title", Text),
            d("author", Text),
            d("series", Text),
            d("series_index", Real),
            d("status", Text),
            d("meta_user", Json),
            d("deleted", Bool),
        ],
    },
    Entity { name: PROGRESS, table: "progress", fields: &[d("position", Position)] },
    Entity {
        name: ANNOTATION,
        table: "annotations",
        fields: &[
            d("book_id", Text),
            d("kind", Text),
            d("color", Text),
            d("anchor", Anchor),
            d("note", Text),
            d("label", Text),
            d("created_at", Int),
            d("deleted", Bool),
            s("merged_into", Text),
        ],
    },
    Entity {
        name: COLLECTION,
        table: "collections",
        fields: &[d("name", Text), d("keep_offline_devices", Json), d("deleted", Bool), s("merged_into", Text)],
    },
    Entity { name: COLLECTION_BOOK, table: "collection_books", fields: &[d("member", Bool)] },
    Entity {
        name: READING_SESSION,
        table: "reading_sessions",
        fields: &[
            d("book_id", Text),
            d("device_id", Text),
            d("started_at", Int),
            d("ended_at", Int),
            d("amount", Real),
            d("unit", Text),
        ],
    },
];

pub fn entity(name: &str) -> Option<&'static Entity> {
    ENTITIES.iter().find(|e| e.name == name)
}

impl Entity {
    pub fn field(&self, name: &str) -> Option<&'static Field> {
        self.fields.iter().find(|f| f.name == name)
    }
}

/// Longest text or JSON value accepted in one field.
pub const MAX_VALUE_BYTES: usize = 256 * 1024;

impl Field {
    /// Type check one value. `null` clears a field and is always allowed.
    pub fn check(&self, v: &Value) -> Result<(), String> {
        let ok = match (self.kind, v) {
            (_, Value::Null) => true,
            (Text, Value::String(s)) => s.len() <= MAX_VALUE_BYTES,
            (Int, Value::Number(n)) => n.is_i64(),
            (Real, Value::Number(_)) => true,
            (Bool, Value::Bool(_)) => true,
            (Json, v) => v.to_string().len() <= MAX_VALUE_BYTES,
            (Position, v) => return crate::position::validate_position(v).map_err(|e| format!("{}: {e}", self.name)),
            (Anchor, v) => return crate::position::validate_anchor(v).map_err(|e| format!("{}: {e}", self.name)),
            _ => false,
        };
        let enum_ok = match (self.name, v) {
            ("status", Value::String(s)) => ["unread", "reading", "finished"].contains(&s.as_str()),
            ("kind", Value::String(s)) => ["highlight", "note", "bookmark"].contains(&s.as_str()),
            _ => true,
        };
        if ok && enum_ok {
            Ok(())
        } else {
            Err(format!("bad value for {}", self.name))
        }
    }
}
