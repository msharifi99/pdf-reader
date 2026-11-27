//! The two-simulated-Devices convergence test over real HTTP. Runs in-process by default; set
//! `QUIRE_URL` and `QUIRE_ADMIN_TOKEN` to run it against a deployed server (Docker, the home lab).

mod common;

use quire_sync_core::sim::{check, run, Rng, SimDevice};
use std::collections::HashMap;

#[test]
fn two_devices_converge_through_the_server() {
    let s = common::start_or_external();
    let seed = quire_server::now_ms();
    let (pc, pc_token) = s.pair("sim Desktop");
    let (eink, eink_token) = s.pair("sim Fidibook");
    s.upload(&pc_token, &common::pdf("convergence-1", 0), "Convergence one");
    s.upload(&eink_token, &common::pdf("convergence-2", 0), "Convergence two");

    let mut http = common::Http { server: &s, tokens: HashMap::from([(pc.clone(), pc_token), (eink.clone(), eink_token)]) };
    // The Fidibook's clock is three days slow; the PC's a little fast.
    let mut devices = vec![SimDevice::new(pc, 90_000), SimDevice::new(eink, -3 * 86_400_000)];
    let mut clock = quire_server::now_ms;
    let mut rng = Rng::new(seed);
    run(&mut rng, &mut devices, &mut http, 400, &mut clock).unwrap_or_else(|e| panic!("seed {seed}: {e}"));

    // A third Device pulling everything from scratch sees the server's state.
    let (obs, obs_token) = s.pair("sim observer");
    http.tokens.insert(obs.clone(), obs_token);
    let mut observer = SimDevice::new(obs, 0);
    observer.sync(&mut http, quire_server::now_ms()).unwrap();
    check(&observer.store.records, &devices).unwrap_or_else(|e| panic!("seed {seed}: {e}"));
    let ops: usize = devices.iter().map(|d| d.issued.len()).sum();
    eprintln!("converged: seed {seed}, {ops} ops, {} records on the server", observer.store.records.len());
}
