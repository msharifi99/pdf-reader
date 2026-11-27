//! Magic-byte format sniffing, ported from `src/lib/engines/sniff.ts` (`sniffBytes`). Uploads whose
//! bytes aren't a format Quire opens are rejected. `head`: first 16 KB; `tail`: last 64 KB.

pub const HEAD: usize = 16 * 1024;
pub const TAIL: usize = 64 * 1024;

fn at(b: &[u8], sig: &[u8], off: usize) -> bool {
    b.len() >= off + sig.len() && &b[off..off + sig.len()] == sig
}

fn be32(b: &[u8], o: usize) -> u32 {
    u32::from_be_bytes([b[o], b[o + 1], b[o + 2], b[o + 3]])
}

fn le16(b: &[u8], o: usize) -> usize {
    u16::from_le_bytes([b[o], b[o + 1]]) as usize
}

pub fn image(head: &[u8]) -> Option<&'static str> {
    if at(head, b"\x89PNG\r\n\x1a\n", 0) {
        Some("image/png")
    } else if at(head, b"\xff\xd8\xff", 0) {
        Some("image/jpeg")
    } else if at(head, b"GIF87a", 0) || at(head, b"GIF89a", 0) {
        Some("image/gif")
    } else if at(head, b"RIFF", 0) && at(head, b"WEBP", 8) {
        Some("image/webp")
    } else if at(head, b"ftyp", 4) && (at(head, b"avif", 8) || at(head, b"avis", 8)) {
        Some("image/avif")
    } else {
        None
    }
}

/// Zip central-directory entry names found in `tail`.
fn zip_names(tail: &[u8]) -> Vec<String> {
    let mut pos = None;
    if tail.len() >= 22 {
        for i in (0..=tail.len() - 22).rev() {
            if at(tail, b"PK\x05\x06", i) {
                let cd = u32::from_le_bytes([tail[i + 12], tail[i + 13], tail[i + 14], tail[i + 15]]) as usize;
                if i >= cd && at(tail, b"PK\x01\x02", i - cd) {
                    pos = Some(i - cd);
                }
                break;
            }
        }
    }
    let mut pos = pos.or_else(|| (0..tail.len().saturating_sub(3)).find(|&i| at(tail, b"PK\x01\x02", i)));
    let mut names = vec![];
    while let Some(p) = pos {
        if p + 46 > tail.len() || !at(tail, b"PK\x01\x02", p) {
            break;
        }
        let (n, extra, comment) = (le16(tail, p + 28), le16(tail, p + 30), le16(tail, p + 32));
        if p + 46 + n > tail.len() {
            break;
        }
        names.push(String::from_utf8_lossy(&tail[p + 46..p + 46 + n]).into_owned());
        pos = Some(p + 46 + n + extra + comment);
    }
    names
}

fn is_image_name(n: &str) -> bool {
    let n = n.to_ascii_lowercase();
    [".png", ".jpg", ".jpeg", ".gif", ".webp", ".avif", ".bmp", ".tif", ".tiff"].iter().any(|e| n.ends_with(e))
}

/// The book format, or `None` for bytes Quire can't open.
pub fn format(head: &[u8], tail: &[u8]) -> Option<&'static str> {
    let first_k = &head[..head.len().min(1024)];
    if first_k.windows(5).any(|w| w == b"%PDF-") {
        return Some("pdf");
    }
    if at(head, b"Rar!\x1a\x07\x00", 0) || at(head, b"Rar!\x1a\x07\x01\x00", 0) {
        return Some("cbr");
    }
    if at(head, b"PK\x03\x04", 0) || at(head, b"PK\x05\x06", 0) {
        if at(head, b"mimetype", 30) && at(head, b"application/epub+zip", 38) {
            return Some("epub");
        }
        let names = zip_names(tail);
        if names.iter().any(|n| n == "META-INF/container.xml") {
            return Some("epub");
        }
        let files: Vec<&String> = names.iter().filter(|n| !n.ends_with('/')).collect();
        if files.iter().any(|n| n.to_ascii_lowercase().ends_with(".fb2")) && files.len() <= 3 {
            return Some("fbz");
        }
        let imgs = files.iter().filter(|n| is_image_name(n)).count();
        return (imgs > 0 && imgs * 2 >= files.len()).then_some("cbz");
    }
    if at(head, b"BOOKMOBI", 60) {
        if head.len() >= 82 {
            let rec0 = be32(head, 78) as usize;
            if rec0 + 40 <= head.len() && at(head, b"MOBI", rec0 + 16) && be32(head, rec0 + 36) == 8 {
                return Some("azw3");
            }
        }
        return Some("mobi");
    }
    if image(head).is_some() {
        return Some("image");
    }
    let text = &head[..head.len().min(4096)];
    if text.windows(13).any(|w| &w[..12] == b"<FictionBook" && (w[12] == b'>' || w[12].is_ascii_whitespace())) {
        return Some("fb2");
    }
    None
}

#[cfg(test)]
mod tests {
    use super::*;

    fn fixture(name: &str) -> Vec<u8> {
        std::fs::read(std::path::Path::new(env!("CARGO_MANIFEST_DIR")).join("../../public/fixtures/reflow").join(name)).unwrap()
    }

    #[test]
    fn fixtures_sniff_like_the_app() {
        for (name, want) in [("epub2.epub", "epub"), ("mobi.mobi", "mobi"), ("azw3.azw3", "azw3"), ("fb2.fb2", "fb2"), ("fb2.fbz", "fbz")] {
            let b = fixture(name);
            let tail = &b[b.len().saturating_sub(TAIL)..];
            assert_eq!(format(&b[..b.len().min(HEAD)], tail), Some(want), "{name}");
        }
        assert_eq!(format(b"%PDF-1.7\n", b""), Some("pdf"));
        assert_eq!(format(b"hello world", b""), None);
        assert_eq!(format(b"<?xml version='1.0'?><FictionBook xmlns='x'>", b""), Some("fb2"));
    }
}
