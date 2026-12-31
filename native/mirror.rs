//! Resolve only public catalog GETs. Never rewrite an index entry or a user's URL in place.
use crate::is_label;
use core::{ptr, slice};

const SITE: &[u8] = b"https://tailamods.cn/starling/m093/";
const SOURCES: &[u8] = b"https://tailamods.cn/starling/d035/";
const CATALOG: &[u8] = b"https://sunrise-org.github.io/sunrise-mods/v2/index.signed";
const RATINGS: &[u8] = b"https://playsunrise.net/api/mods/ratings";
const STORE: &[u8] = b"https://github.com/starling-client/mod-builds/releases/download/mods-e8f7d1528fd3384287110e52b62f770e0bae0df6/index.json";
const BUILDS: &[u8] = b"https://github.com/starling-client/mod-builds/releases/download/store/builds.json";
const LIBS: &[u8] = b"https://github.com/starling-client/mod-builds/releases/download/mods-e8f7d1528fd3384287110e52b62f770e0bae0df6";
const GH: &[u8] = b"https://github.com/";

fn at(url: &[u8], i: usize, part: &[u8]) -> bool {
    i <= url.len() && part.len() <= url.len() - i &&
        unsafe { is_label(url.get_unchecked(i..i + part.len()), part) }
}

fn release(url: &[u8], kind: u32) -> bool {
    if !at(url, 0, GH) || !url.iter().all(|c| c.is_ascii_alphanumeric() ||
        matches!(*c, b':' | b'/' | b'.' | b'-' | b'_' | b'+' | b'%')) {
        return false;
    }
    let mut separators = 0;
    for (i, c) in url.iter().enumerate() {
        if *c == b'/' {
            separators += 1;
            if separators == 5 && !at(url, i, b"/releases/download/") {
                return false;
            }
        }
    }
    (separators == 8 || (kind == 4 && separators == 9)) && match kind {
        4 => at(url, url.len() - 5, b".smod"),
        5 => at(url, 0, LIBS) && at(url, url.len() - 13, b".arm64-v8a.so"),
        _ => false,
    }
}

// The caller owns 80 bytes of scratch space. Zero selects the unmodified request.
#[no_mangle]
pub unsafe extern "C" fn mirror_url(p: *const u8, len: usize, out: *mut u8, kind: u32) -> usize {
    if p.is_null() || len < 20 || len > 1024 {
        return 0;
    }
    let url = slice::from_raw_parts(p, len);
    if kind >= 7 { return crate::relay::resolve(url, kind, LIBS, out); }
    let mut n = 0;
    let mut push = |b| {
        ptr::write_volatile(out.add(n), b);
        n += 1;
    };
    // Kind 0 is the source-package fallback, never a library or compilation request.
    let site = if kind == 0 { SOURCES } else { SITE };
    for b in site { push(*b); }
    let kind = if kind == 0 { 4 } else { kind };
    let name: &[u8] = match kind {
        1 if is_label(url, CATALOG) => b"catalog",
        2 if is_label(url, RATINGS) => b"ratings",
        3 if is_label(url, STORE) => b"store",
        // github_text is shared by builds.json and the compiler's per-build index.
        6 if is_label(url, STORE) => b"compile",
        6 if is_label(url, BUILDS) => b"builds",
        4 | 5 if release(url, kind) => {
            // Only a routing key. The installer still checks the original SHA-256.
            let mut key = 14695981039346656037u64;
            for b in url { key = (key ^ *b as u64).wrapping_mul(1099511628211); }
            push(b'f');
            for i in (0..16).rev() {
                let v = ((key >> (4 * i)) & 15) as u8;
                push(if v < 10 { b'0' + v } else { b'a' + v - 10 });
            }
            b""
        }
        _ => return 0,
    };
    for b in name { push(*b); }
    for b in b".bin" { push(*b); }
    n
}

// The caller provides 32 bytes. "bytes=" + 20 decimal digits + "-" fits.
#[no_mangle]
pub unsafe extern "C" fn mirror_range(mut start: u64, out: *mut u8) -> usize {
    for (i, &b) in b"bytes=".iter().enumerate() {
        ptr::write_volatile(out.add(i), b);
    }
    let mut n = 6;
    loop {
        ptr::write_volatile(out.add(n), b'0' + (start % 10) as u8);
        start /= 10;
        n += 1;
        if start == 0 { break; }
    }
    let (mut a, mut b) = (6, n - 1);
    while a < b {
        ptr::swap(out.add(a), out.add(b));
        a += 1;
        b -= 1;
    }
    ptr::write_volatile(out.add(n), b'-');
    n + 1
}
