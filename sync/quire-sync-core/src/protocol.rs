//! Wire types for HTTP API v1 (PRD "HTTP API (v1)"). JSON, UTF-8.

use crate::hlc::Hlc;
use serde::{Deserialize, Serialize};
use serde_json::Value;
use std::collections::BTreeMap;

/// One last-writer-wins register.
#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
pub struct Register {
    pub value: Value,
    pub hlc: Hlc,
}

pub type Fields = BTreeMap<String, Register>;

/// A Device's change: `{op_id, entity, id, fields: {name: {value, hlc}}}`.
#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
pub struct Op {
    pub op_id: String,
    pub entity: String,
    pub id: String,
    pub fields: Fields,
}

/// A merged record as the server sends it back: every register it holds.
#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
pub struct Record {
    pub entity: String,
    pub id: String,
    pub fields: Fields,
}

/// Ops per sync request, and records per response page.
pub const MAX_OPS: usize = 500;
pub const PAGE: usize = 500;

#[derive(Clone, Debug, Default, Serialize, Deserialize)]
pub struct SyncRequest {
    #[serde(default)]
    pub cursor: u64,
    /// The Device's current clock, so the server's next HLC is above it.
    #[serde(default)]
    pub hlc: Option<Hlc>,
    #[serde(default)]
    pub ops: Vec<Op>,
}

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
pub struct Applied {
    pub op_id: String,
    pub ok: bool,
    /// A `Reject` code when `ok` is false. The Device drops the op (or, for `clock_ahead`,
    /// re-stamps it with its corrected clock and sends it again).
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub error: Option<String>,
}

#[derive(Clone, Debug, Serialize, Deserialize)]
pub struct SyncResponse {
    pub server_hlc: Hlc,
    pub server_time: u64,
    pub applied: Vec<Applied>,
    pub changes: Vec<Record>,
    pub next_cursor: u64,
    pub more: bool,
}

#[derive(Clone, Debug, Serialize, Deserialize)]
pub struct PairRequest {
    pub code: String,
    pub device_name: String,
    pub kind: String,
}

#[derive(Clone, Debug, Serialize, Deserialize)]
pub struct PairResponse {
    pub device_id: String,
    pub token: String,
}

/// `POST /api/v1/uploads`. `metadata` may set any Device-writable book field (title, author, ...).
#[derive(Clone, Debug, Serialize, Deserialize)]
pub struct UploadStart {
    pub sha256: String,
    pub size: u64,
    #[serde(default)]
    pub format: Option<String>,
    #[serde(default)]
    pub metadata: BTreeMap<String, Value>,
}

/// Either `book_id` (the server already has the file) or `upload_id` + `chunk_size`.
#[derive(Clone, Debug, Default, Serialize, Deserialize)]
pub struct UploadStarted {
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub book_id: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub upload_id: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub chunk_size: Option<u64>,
    /// Chunks the server already holds (for resuming).
    #[serde(default, skip_serializing_if = "Vec::is_empty")]
    pub received: Vec<u64>,
}

#[derive(Clone, Debug, Serialize, Deserialize)]
pub struct UploadDone {
    pub book_id: String,
}

pub const CHUNK_SIZE: u64 = 32 * 1024 * 1024;

#[derive(Clone, Debug, Serialize, Deserialize)]
pub struct ApiError {
    pub error: String,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub message: Option<String>,
}
