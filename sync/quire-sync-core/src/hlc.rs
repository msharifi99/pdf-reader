//! Hybrid logical clock (ADR 0003). An `Hlc` is `(wall_ms, counter, device)`, compared in that order.
//! Its string form (`0001764240000000-0000-<device>`) sorts the same way, so it can be compared as text.

use serde::{Deserialize, Deserializer, Serialize, Serializer};
use std::fmt;
use std::str::FromStr;

#[derive(Clone, Debug, PartialEq, Eq, PartialOrd, Ord, Hash)]
pub struct Hlc {
    pub wall_ms: u64,
    pub counter: u16,
    pub device: String,
}

impl Hlc {
    pub fn new(wall_ms: u64, counter: u16, device: impl Into<String>) -> Self {
        Hlc { wall_ms, counter, device: device.into() }
    }
}

impl fmt::Display for Hlc {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        write!(f, "{:016}-{:04x}-{}", self.wall_ms, self.counter, self.device)
    }
}

impl FromStr for Hlc {
    type Err = String;
    fn from_str(s: &str) -> Result<Self, String> {
        let bad = || format!("bad hlc {s:?}");
        let (wall, rest) = s.split_once('-').ok_or_else(bad)?;
        let (counter, device) = rest.split_once('-').ok_or_else(bad)?;
        if wall.len() != 16 || counter.len() != 4 || device.is_empty() || !wall.bytes().all(|b| b.is_ascii_digit()) {
            return Err(bad());
        }
        Ok(Hlc {
            wall_ms: wall.parse().map_err(|_| bad())?,
            counter: u16::from_str_radix(counter, 16).map_err(|_| bad())?,
            device: device.to_string(),
        })
    }
}

impl Serialize for Hlc {
    fn serialize<S: Serializer>(&self, s: S) -> Result<S::Ok, S::Error> {
        s.collect_str(self)
    }
}

impl<'de> Deserialize<'de> for Hlc {
    fn deserialize<D: Deserializer<'de>>(d: D) -> Result<Self, D::Error> {
        String::deserialize(d)?.parse().map_err(serde::de::Error::custom)
    }
}

/// One Device's (or the server's) clock. Pure: callers pass the local wall time in.
#[derive(Clone, Debug)]
pub struct Clock {
    device: String,
    last: Hlc,
    offset_ms: i64,
    synced: bool,
}

impl Clock {
    /// `last` is the highest HLC this clock has issued or seen (persist it); `offset_ms` the stored server offset.
    pub fn new(device: impl Into<String>, last: Option<Hlc>, offset_ms: i64) -> Self {
        let device = device.into();
        let last = last.unwrap_or_else(|| Hlc::new(0, 0, device.clone()));
        Clock { device, last, offset_ms, synced: offset_ms != 0 }
    }

    pub fn device(&self) -> &str {
        &self.device
    }
    pub fn last(&self) -> &Hlc {
        &self.last
    }
    pub fn offset_ms(&self) -> i64 {
        self.offset_ms
    }

    /// Corrected wall time: local time plus the smoothed offset to the server.
    pub fn wall(&self, local_ms: u64) -> u64 {
        (local_ms as i64 + self.offset_ms).max(0) as u64
    }

    /// A new HLC, higher than anything issued or seen before.
    pub fn now(&mut self, local_ms: u64) -> Hlc {
        let wall = self.wall(local_ms);
        let next = if wall > self.last.wall_ms {
            Hlc::new(wall, 0, self.device.clone())
        } else if self.last.counter == u16::MAX {
            Hlc::new(self.last.wall_ms + 1, 0, self.device.clone())
        } else {
            Hlc::new(self.last.wall_ms, self.last.counter + 1, self.device.clone())
        };
        self.last = next.clone();
        next
    }

    /// Remember a remote HLC so the next `now()` is above it.
    pub fn observe(&mut self, h: &Hlc) {
        if h.wall_ms > self.last.wall_ms || (h.wall_ms == self.last.wall_ms && h.counter > self.last.counter) {
            self.last = Hlc::new(h.wall_ms, h.counter, self.device.clone());
        }
    }

    /// Record the server time from a sync response. The first sample is taken as is, later ones are smoothed
    /// (3/4 old + 1/4 new), so one slow response can't swing the clock.
    pub fn server_time(&mut self, server_ms: u64, local_ms: u64) {
        let sample = server_ms as i64 - local_ms as i64;
        self.offset_ms = if self.synced { (self.offset_ms * 3 + sample) / 4 } else { sample };
        self.synced = true;
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn string_order_is_clock_order() {
        let a = Hlc::new(1_764_240_000_000, 0xffff, "zz");
        let b = Hlc::new(1_764_240_000_001, 0, "aa");
        let c = Hlc::new(1_764_240_000_001, 1, "aa");
        let d = Hlc::new(1_764_240_000_001, 1, "ab");
        for (x, y) in [(&a, &b), (&b, &c), (&c, &d)] {
            assert!(x < y);
            assert!(x.to_string() < y.to_string());
            assert_eq!(x.to_string().parse::<Hlc>().unwrap(), *x);
        }
        assert!("1-0000-x".parse::<Hlc>().is_err());
        assert!("0001764240000000-0000-".parse::<Hlc>().is_err());
    }

    #[test]
    fn device_ids_may_contain_dashes() {
        let h = Hlc::new(5, 2, "0193b2c4-aaaa-7bbb-8ccc-000000000001");
        assert_eq!(h.to_string().parse::<Hlc>().unwrap(), h);
    }

    #[test]
    fn never_goes_backwards() {
        let mut c = Clock::new("d1", None, 0);
        let a = c.now(1000);
        let b = c.now(900); // local clock jumped back
        assert!(b > a);
        c.observe(&Hlc::new(5000, 7, "d2"));
        let x = c.now(1000);
        assert!(x > Hlc::new(5000, 7, "d2"));
        assert_eq!((x.wall_ms, x.counter, x.device.as_str()), (5000, 8, "d1"));
    }

    #[test]
    fn slow_device_clock_is_corrected_by_server_time() {
        let day: u64 = 86_400_000;
        let mut c = Clock::new("fidibook", None, 0);
        c.server_time(10 * day, 7 * day); // device is three days behind
        assert_eq!(c.now(7 * day + 5).wall_ms, 10 * day + 5);
        c.server_time(10 * day + 1000, 7 * day + 1000 - 40); // later sample smoothed in
        assert_eq!(c.offset_ms(), 3 * day as i64 + 10);
    }
}
