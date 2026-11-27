//! Desktop locators and anchors <-> Portable Positions (PRD "Portable Position and anchors").
//!
//! Desktop locators are `{kind:"fixed", page, y}` (0-based page) or `{kind:"reflow", cfi, fraction}`; a reflow locator
//! may also carry `quote` (the first words on screen, added by the reader so other engines can find the place).
//! Positions written by another engine come back as a locator the reader resolves itself: fixed layouts get a page,
//! reflowable books get `{kind:"reflow", cfi:"", fraction, spine, quote}` and the reader searches for the quote.

use serde_json::{json, Map, Value};

use crate::backend::model::Format;

/// This app's engine name in `native`: its value is the desktop locator as JSON text.
pub const ENGINE: &str = "quire-desktop";
/// foliate-js writes CFIs; other Devices that also run foliate (a future phone client) can use them directly.
pub const FOLIATE: &str = "foliate";

pub fn is_fixed_format(f: Format) -> bool {
    matches!(f, Format::Pdf | Format::Cbz | Format::Cbr | Format::Image)
}

/// Spine index from a CFI's first step: `epubcfi(/6/14!...)` -> 6 (the step is `(index + 1) * 2`).
pub fn cfi_spine(cfi: &str) -> Option<u32> {
    let rest = cfi.strip_prefix("epubcfi(")?.strip_prefix("/6/")?;
    let n: u32 = rest.split(|c: char| !c.is_ascii_digit()).next()?.parse().ok()?;
    (n >= 2 && n % 2 == 0).then(|| n / 2 - 1)
}

fn clamp01(v: f64) -> f64 {
    if v.is_finite() { v.clamp(0.0, 1.0) } else { 0.0 }
}

fn cut(s: &str, max: usize) -> String {
    s.chars().take(max).collect()
}

/// A desktop progress locator (or annotation locator) as a Portable Position.
pub fn to_portable(loc: &Value, fraction: f64) -> Value {
    let mut p = Map::new();
    p.insert("fraction".into(), json!(clamp01(fraction)));
    match loc["kind"].as_str() {
        Some("fixed") => {
            let page = loc["page"].as_u64().unwrap_or(0);
            p.insert("fixed".into(), json!({ "page": page, "y": clamp01(loc["y"].as_f64().unwrap_or(0.0)) }));
            p.insert("native".into(), json!({ "engine": ENGINE, "value": loc.to_string() }));
        }
        Some("reflow") => {
            let cfi = loc["cfi"].as_str().unwrap_or("");
            let spine = cfi_spine(cfi).or_else(|| loc["spine"].as_u64().map(|s| s as u32));
            if let Some(spine) = spine {
                let mut r = Map::new();
                r.insert("spine".into(), json!(spine));
                r.insert("quote".into(), json!(cut(loc["quote"].as_str().unwrap_or(""), 64)));
                if let Some(pre) = loc["prefix"].as_str().filter(|s| !s.is_empty()) {
                    r.insert("prefix".into(), json!(cut(pre, 64)));
                }
                p.insert("reflow".into(), Value::Object(r));
            }
            if !cfi.is_empty() {
                p.insert("native".into(), json!({ "engine": FOLIATE, "value": cfi }));
            }
        }
        _ => {}
    }
    Value::Object(p)
}

/// A Portable Position as a desktop locator, for a book of format `format`.
pub fn from_portable(p: &Value, format: Format) -> Value {
    let fraction = clamp01(p["fraction"].as_f64().unwrap_or(0.0));
    let native = &p["native"];
    match native["engine"].as_str() {
        Some(ENGINE) => {
            if let Ok(v) = serde_json::from_str::<Value>(native["value"].as_str().unwrap_or("")) {
                if v["kind"].is_string() {
                    return v;
                }
            }
        }
        Some(FOLIATE) if !is_fixed_format(format) => {
            if let Some(cfi) = native["value"].as_str().filter(|c| !c.is_empty()) {
                return json!({ "kind": "reflow", "cfi": cfi, "fraction": fraction });
            }
        }
        _ => {}
    }
    if is_fixed_format(format) {
        if let Some(page) = p["fixed"]["page"].as_u64() {
            return json!({ "kind": "fixed", "page": page, "y": clamp01(p["fixed"]["y"].as_f64().unwrap_or(0.0)) });
        }
        // Only a fraction: the reader maps it to a page once it knows the page count.
        return json!({ "kind": "fixed", "page": 0, "y": 0.0, "fraction": fraction, "unresolved": true });
    }
    let mut l = json!({ "kind": "reflow", "cfi": "", "fraction": fraction });
    if let Some(r) = p["reflow"].as_object() {
        l["spine"] = r.get("spine").cloned().unwrap_or(Value::Null);
        l["quote"] = r.get("quote").cloned().unwrap_or(json!(""));
        if let Some(pre) = r.get("prefix") {
            l["prefix"] = pre.clone();
        }
    }
    l
}

/// A desktop annotation anchor `{locator, quote, pdfQuads?, cfiRange?}` as a portable anchor
/// `{quote, start, pdfQuads?}` (plus `cfiRange` for other foliate readers).
pub fn anchor_to_portable(a: &Value, fraction: f64) -> Value {
    let loc = &a["locator"];
    let mut start = to_portable(loc, loc["fraction"].as_f64().unwrap_or(fraction));
    if loc["kind"] == "reflow" {
        // The highlight's own text is the best quote for finding it on another engine.
        if let (Some(r), Some(exact)) = (start.get_mut("reflow").and_then(Value::as_object_mut), a["quote"]["exact"].as_str()) {
            if !exact.is_empty() {
                r.insert("quote".into(), json!(cut(exact, 64)));
            }
        }
    }
    let q = &a["quote"];
    let mut out = json!({
        "quote": { "exact": q["exact"].as_str().unwrap_or(""), "prefix": q["prefix"].as_str().unwrap_or(""), "suffix": q["suffix"].as_str().unwrap_or("") },
        "start": start,
    });
    if a["pdfQuads"].is_array() {
        out["pdfQuads"] = a["pdfQuads"].clone();
    }
    if let Some(r) = a["cfiRange"].as_str() {
        out["cfiRange"] = json!(r);
    }
    out
}

/// A portable anchor as a desktop anchor.
pub fn anchor_from_portable(a: &Value, format: Format) -> Value {
    let q = &a["quote"];
    let mut out = json!({
        "locator": from_portable(&a["start"], format),
        "quote": { "exact": q["exact"].as_str().unwrap_or(""), "prefix": q["prefix"].as_str().unwrap_or(""), "suffix": q["suffix"].as_str().unwrap_or("") },
    });
    if a["pdfQuads"].is_array() {
        out["pdfQuads"] = a["pdfQuads"].clone();
    }
    if let Some(r) = a["cfiRange"].as_str() {
        if !is_fixed_format(format) {
            out["cfiRange"] = json!(r);
        }
    }
    out
}

/// 0..1 position of a desktop anchor (for annotations the fraction lives on the locator or, fixed, page-based).
pub fn anchor_fraction(a: &Value, page_count: Option<i32>) -> f64 {
    let l = &a["locator"];
    match l["kind"].as_str() {
        Some("reflow") => clamp01(l["fraction"].as_f64().unwrap_or(0.0)),
        Some("fixed") => {
            let n = page_count.unwrap_or(0).max(1) as f64;
            clamp01((l["page"].as_f64().unwrap_or(0.0) + l["y"].as_f64().unwrap_or(0.0).clamp(0.0, 0.999)) / n)
        }
        _ => 0.0,
    }
}

/// Desktop highlight colours by e-ink style index (the e-ink app stores 0-3).
pub const COLORS: [&str; 4] = ["yellow", "green", "blue", "pink"];

#[cfg(test)]
mod tests {
    use super::*;
    use quire_sync_core::position::{validate_anchor, validate_position};

    #[test]
    fn cfi_spine_index() {
        assert_eq!(cfi_spine("epubcfi(/6/14!/4/2/8:0)"), Some(6));
        assert_eq!(cfi_spine("epubcfi(/6/2!/4)"), Some(0));
        assert_eq!(cfi_spine("epubcfi(/6/3!/4)"), None);
        assert_eq!(cfi_spine("nope"), None);
    }

    #[test]
    fn fixed_round_trip_is_exact() {
        let loc = json!({"kind": "fixed", "page": 210, "y": 0.18});
        let p = to_portable(&loc, 0.43);
        validate_position(&p).unwrap();
        assert_eq!(p["fixed"], json!({"page": 210, "y": 0.18}));
        assert_eq!(from_portable(&p, Format::Pdf), loc);
        // Another engine's fixed position (the e-ink "p:210") lands on the same page.
        let eink = json!({"fraction": 0.43, "fixed": {"page": 210, "y": 0.0}, "native": {"engine": "mupdf", "value": "p:210"}});
        assert_eq!(from_portable(&eink, Format::Pdf), json!({"kind": "fixed", "page": 210, "y": 0.0}));
    }

    #[test]
    fn reflow_keeps_cfi_and_gives_others_spine_and_quote() {
        let loc = json!({"kind": "reflow", "cfi": "epubcfi(/6/14!/4/2/8:0)", "fraction": 0.5, "quote": "It was the best of times"});
        let p = to_portable(&loc, 0.5);
        validate_position(&p).unwrap();
        assert_eq!(p["reflow"], json!({"spine": 6, "quote": "It was the best of times"}));
        assert_eq!(from_portable(&p, Format::Epub), json!({"kind": "reflow", "cfi": "epubcfi(/6/14!/4/2/8:0)", "fraction": 0.5}));
        // From MuPDF: no CFI, so the reader searches for the quote in spine 6.
        let eink = json!({"fraction": 0.5, "reflow": {"spine": 6, "quote": "It was the best"}, "native": {"engine": "mupdf", "value": "t:6:3:20:It was the best"}});
        assert_eq!(from_portable(&eink, Format::Epub), json!({"kind": "reflow", "cfi": "", "fraction": 0.5, "spine": 6, "quote": "It was the best"}));
    }

    #[test]
    fn anchors_round_trip_and_validate() {
        let a = json!({"locator": {"kind": "fixed", "page": 3, "y": 0.2}, "quote": {"exact": "hello", "prefix": "say ", "suffix": " world"}, "pdfQuads": [[1.0, 2.0, 3.0, 4.0]]});
        let p = anchor_to_portable(&a, 0.1);
        validate_anchor(&p).unwrap();
        assert_eq!(anchor_from_portable(&p, Format::Pdf), a);
        let r = json!({"locator": {"kind": "reflow", "cfi": "epubcfi(/6/4!/4/2/1:0)", "fraction": 0.2}, "quote": {"exact": "a quote", "prefix": "", "suffix": ""}, "cfiRange": "epubcfi(/6/4!/4/2,/1:0,/1:7)"});
        let p = anchor_to_portable(&r, 0.2);
        validate_anchor(&p).unwrap();
        assert_eq!(p["start"]["reflow"]["quote"], "a quote");
        assert_eq!(anchor_from_portable(&p, Format::Epub), r);
    }
}
