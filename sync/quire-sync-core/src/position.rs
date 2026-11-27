//! Portable Positions (PRD "Portable Position and anchors"). Only shape validation lives here;
//! resolving a position against a book is engine work on each Device.
//!
//! Spike S2 (docs/sync/spikes.md): foliate-js and MuPDF agree on `reflow.spine` for EPUB only. For MOBI,
//! AZW3 and FB2 MuPDF has one chapter, so resolvers must treat `spine` as a hint and fall back to a
//! whole-book quote search.

use serde::{Deserialize, Serialize};
use serde_json::Value;

/// Longest `quote`/`prefix` a position may carry (the PRD asks for ~64 chars; leave room for UTF-16 quirks).
pub const MAX_QUOTE: usize = 256;

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
pub struct PortablePosition {
    pub fraction: f64,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub fixed: Option<Fixed>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub reflow: Option<Reflow>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub native: Option<Native>,
}

/// PDF, comics, XPS: a page plus the vertical fraction on it.
#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
pub struct Fixed {
    pub page: u32,
    #[serde(default)]
    pub y: f64,
}

/// Reflowable books: spine item, the text at the position, and a char offset hint.
#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
pub struct Reflow {
    pub spine: u32,
    pub quote: String,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub prefix: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub offset: Option<u64>,
}

/// The writing engine's own position (`foliate` CFI, `mupdf` location, `pdfjs` page...).
#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
pub struct Native {
    pub engine: String,
    pub value: String,
}

/// An annotation's anchor: the quoted text plus where it starts and ends. `pdfQuads` are in PDF page space.
#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
pub struct Anchor {
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub quote: Option<Quote>,
    pub start: PortablePosition,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub end: Option<PortablePosition>,
    #[serde(default, rename = "pdfQuads", skip_serializing_if = "Option::is_none")]
    pub pdf_quads: Option<Value>,
}

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
pub struct Quote {
    pub exact: String,
    #[serde(default)]
    pub prefix: String,
    #[serde(default)]
    pub suffix: String,
}

impl PortablePosition {
    pub fn validate(&self) -> Result<(), String> {
        if !(0.0..=1.0).contains(&self.fraction) {
            return Err("fraction must be within 0..=1".into());
        }
        if let Some(f) = &self.fixed {
            if !(0.0..=1.0).contains(&f.y) {
                return Err("fixed.y must be within 0..=1".into());
            }
        }
        if let Some(r) = &self.reflow {
            if r.quote.chars().count() > MAX_QUOTE || r.prefix.as_ref().is_some_and(|p| p.chars().count() > MAX_QUOTE) {
                return Err("reflow quote too long".into());
            }
        }
        Ok(())
    }
}

/// Validate a progress value (a Portable Position; extra keys such as `device_id` are allowed).
pub fn validate_position(v: &Value) -> Result<(), String> {
    serde_json::from_value::<PortablePosition>(v.clone()).map_err(|e| e.to_string())?.validate()
}

pub fn validate_anchor(v: &Value) -> Result<(), String> {
    let a = serde_json::from_value::<Anchor>(v.clone()).map_err(|e| e.to_string())?;
    a.start.validate()?;
    a.end.as_ref().map_or(Ok(()), |e| e.validate())
}

#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::json;

    #[test]
    fn prd_example_parses() {
        let v = json!({
          "fraction": 0.4312,
          "fixed":  { "page": 211, "y": 0.18 },
          "reflow": { "spine": 7, "quote": "It was the best of times", "prefix": "…", "offset": 18234 },
          "native": { "engine": "foliate", "value": "epubcfi(/6/16!/4/2/8:0)" },
          "device_id": "d1"
        });
        validate_position(&v).unwrap();
        assert!(validate_position(&json!({"fraction": 1.5})).is_err());
        assert!(validate_position(&json!({"page": 3})).is_err());
        validate_anchor(&json!({"quote": {"exact": "x"}, "start": {"fraction": 0.1}, "pdfQuads": [[1, 2]]})).unwrap();
    }
}
