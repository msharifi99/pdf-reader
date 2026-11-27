//! Convergence property: N simulated Devices make random ops with random partitions, offline periods
//! and skewed clocks, then all sync. Every Device must end with the server's state, every write must be
//! resolved by last-writer-wins, and no deleted record may come back.

use quire_sync_core::mem::MemServer;
use quire_sync_core::sim::{check, run, Rng, SimDevice};

const DAY: i64 = 86_400_000;

/// Returns how many records the server merged away (D14 + D15), to show the rules were exercised.
fn scenario(seed: u64, devices: usize, steps: usize) -> Result<usize, String> {
    let mut rng = Rng::new(seed);
    let mut server = MemServer::default();
    let mut t = 1_764_240_000_000u64;
    for b in ["book-1", "book-2", "book-3"] {
        server.add_book(b, t);
    }
    // One Device three days slow (the Fidibook), one a little fast, the rest close.
    let skews = [-3 * DAY, 90_000, 0, -1500, 4000];
    let mut devs: Vec<SimDevice> = (0..devices).map(|i| SimDevice::new(format!("dev-{i}"), skews[i % skews.len()])).collect();
    for d in devs.iter_mut() {
        d.sync(&mut server, t)?; // pair: pull the library
    }
    let mut clock = || {
        t += 1 + (t % 7) * 300; // irregular steps
        t
    };
    run(&mut rng, &mut devs, &mut server, steps, &mut clock).map_err(|e| format!("seed {seed}: {e}"))?;
    check(&server.store.records, &devs).map_err(|e| format!("seed {seed}: {e}"))?;
    Ok(server.store.records.values().filter(|f| f.contains_key("merged_into")).count())
}

#[test]
fn devices_converge() {
    let merged: usize = (0..300).map(|seed| scenario(seed, 2 + (seed as usize % 4), 400).unwrap()).sum();
    assert!(merged > 100, "same-name collections and duplicate highlights should be merged often, got {merged}");
}

#[test]
fn many_ops_page_through() {
    // Enough edits between syncs to need several pages and several outbox batches.
    scenario(9001, 3, 4000).unwrap();
}
