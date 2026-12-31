//! Fixed Starling 0.9.3 v2 endpoints only. No custom origin, token or query forwarding.
use crate::is_label;

const ROOT: &[u8] = b"https://tailamods.cn/starling/r35/";
const WORKER: &[u8] = b"https://starling-compile.starling-client.workers.dev";
const BUILD: &[u8] = b"e8f7d1528fd3384287110e52b62f770e0bae0df6";

fn take<'a>(url: &'a [u8], part: &[u8]) -> Option<&'a [u8]> {
    if url.len() < part.len() || !is_label(unsafe { url.get_unchecked(..part.len()) }, part) {
        return None;
    }
    Some(unsafe { url.get_unchecked(part.len()..) })
}

fn route<'a>(url: &'a [u8], kind: u32, libs: &[u8]) -> Option<(&'static [u8], u8, &'a [u8])> {
    if kind == 11 {
        let path = take(url, WORKER)?;
        let (action, rest): (&[u8], _) = if let Some(q) = take(path, b"/v2/mod?build=") {
            (b"one", q)
        } else {
            (b"set", take(path, b"/v2/mods?build=")?)
        };
        return is_label(take(rest, BUILD)?, b"&abi=arm64-v8a").then_some((action, 0, b""));
    }
    let mut slot = 0;
    let file = match kind {
        7 => take(take(url, libs)?, b"/")?,
        8 => take(take(take(take(url, WORKER)?, b"/v2/mod/")?, BUILD)?, b"/")?,
        10 => {
            let mut tail = take(url, libs)?;
            if let Some(s) = take(tail, b"-lib") {
                slot = *s.first()?;
                if !slot.is_ascii_digit() { return None; }
                tail = unsafe { s.get_unchecked(1..) };
            }
            take(tail, b"/")?
        }
        _ => return None,
    };
    if file.len() < 32 { return None; }
    let hex = unsafe { file.get_unchecked(..32) };
    if !hex.iter().all(|b| matches!(b, b'0'..=b'9' | b'a'..=b'f')) { return None; }
    let ext = take(unsafe { file.get_unchecked(32..) }, b".arm64-v8a")?;
    let op: &[u8] = match kind {
        7 if is_label(ext,b".json") => b"done",
        7 if is_label(ext,b".failed.json") => b"fail",
        8 if ext.is_empty() => b"poll",
        10 if is_label(ext,b".so") => b"lib",
        _ => return None,
    };
    Some((op, slot, hex))
}

// ROOT + "done/" + 32 hex bytes fits the adapter's 80-byte buffer.
pub unsafe fn resolve(url: &[u8], kind: u32, libs: &[u8], out: *mut u8) -> usize {
    let Some((op, slot, id)) = route(url, kind, libs) else { return 0 };
    let mut n = 0;
    let mut emit = |b| { core::ptr::write_volatile(out.add(n), b); n += 1; };
    for b in ROOT { emit(*b); }
    for b in op { emit(*b); }
    if slot != 0 { emit(slot); }
    if !id.is_empty() { emit(b'/'); }
    for b in id { emit(*b); }
    n
}
