//! Quire sync core: protocol types, hybrid logical clock, per-field last-writer-wins merge and
//! Portable Position types. No I/O. See docs/sync/PRD.md and docs/adr/0003.

pub mod hlc;
pub mod mem;
pub mod merge;
pub mod position;
pub mod protocol;
pub mod schema;
#[cfg(feature = "sim")]
pub mod sim;

pub use hlc::{Clock, Hlc};
pub use protocol::{Fields, Op, Record, Register};
