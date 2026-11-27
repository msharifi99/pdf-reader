# Shared merge fixtures

Each `*.json` file is one scenario for the sync merge rules (ADR 0003, PRD D14/D15). The same files run in
`quire-sync-core` (`cargo test --test fixtures`) and, from phase 3, in the e-ink app's JUnit tests, so the
Rust and Java merges can't drift.

```jsonc
{
  "description": "what the scenario shows",
  "server_time": 1764240600000,          // the server's wall clock (ms) while the ops arrive
  "start": [ { "entity": "book", "id": "b1", "fields": { "title": { "value": "Emma", "hlc": "0001764240000000-0000-server" } } } ],
  "ops": [ { "device": "pc", "op": { "op_id": "p1", "entity": "annotation", "id": "a1", "fields": { "note": { "value": "x", "hlc": "0001764240060000-0000-pc" } } } } ],
  "expect": { "annotation": { "a1": { "note": "x" } } },   // the whole final state: entity -> id -> field -> value
  "expect_rejected": { "p9": "clock_ahead" },              // op_id -> reject code (optional)
  "expect_conflicts": [ { "entity": "annotation", "id": "a1", "field": "note", "loser": "old", "winner": "x" } ]  // in order (optional)
}
```

A runner applies `start`, then each op as the server would (`merge::apply` with a fresh server clock named
`server`), and compares values only: registers the server writes itself (`merged_into`, merge deletes) carry
server HLCs that depend on the clock, not on the rules. HLC strings are `<16-digit wall ms>-<4 hex counter>-<device>`.
