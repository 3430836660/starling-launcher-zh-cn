//! UI translation for Starling 0.9.4. Exact matches are looked up
//! before both measurement and drawing, following wenrongxx/starling-zh-cn.
//! The separate mod_compat adapter handles native mod selection and reporting.
#![no_std]
mod build_zh;
mod mod_compat;
mod mirror;
mod relay;
mod catalog;
mod detail;
use core::{ptr, slice};
core::arch::global_asm!(include_str!(env!("ZH_ENTRY")));
static TABLE: &[u8] = include_bytes!(env!("ZH_TABLE"));

#[inline(always)]
unsafe fn word(p: *const u8, i: usize) -> usize {
    ptr::read_unaligned(p.add(i).cast::<u32>()) as usize
}

#[inline(never)]
unsafe fn find(t: &[u8]) -> Option<&'static [u8]> {
    let data = TABLE.as_ptr();
    let mut low = 0;
    let mut high = word(data, 0);
    while low < high {
        let mid = (low + high) / 2;
        let row = data.add(4 + mid * 16);
        let key = data.add(word(row, 0));
        let n = word(row, 4);
        let mut i = 0;
        while i < n && i < t.len() && *key.add(i) == *t.get_unchecked(i) {
            i += 1;
        }
        if i == n && i == t.len() {
            return Some(slice::from_raw_parts(data.add(word(row, 8)), word(row, 12)));
        }
        if i == n || (i < t.len() && *key.add(i) < *t.get_unchecked(i)) {
            low = mid + 1;
        } else {
            high = mid;
        }
    }
    None
}
#[repr(C)]
pub struct Text(*const u8, usize);

unsafe fn join(out: *mut u8, a: &[u8], b: &[u8], c: &[u8], orig: &[u8]) -> Text {
    if a.len() + b.len() + c.len() > 512 {
        return Text(orig.as_ptr(), orig.len());
    }
    let mut n = 0;
    for part in [a, b, c] {
        for x in part {
            ptr::write_volatile(out.add(n), *x);
            n += 1;
        }
    }
    Text(out, n)
}

// This standalone no_std UI segment cannot link libc memcmp.
#[inline(never)]
fn is_label(text: &[u8], label: &[u8]) -> bool {
    if text.len() != label.len() {
        return false;
    }
    for (a, b) in text.iter().zip(label) {
        if unsafe { ptr::read_volatile(a) } != *b {
            return false;
        }
    }
    true
}

#[no_mangle]
pub unsafe extern "C" fn translate(p: *const u8, n: usize, out: *mut u8, font_size: f32) -> Text {
    if n == 0 || n > 1024 || p.is_null() {
        return Text(p, n);
    }
    let t = slice::from_raw_parts(p, n);
    // Card pages share the same sidebar label. Only the page heading uses
    // size 19 here (s0 is preserved by the text adapter).
    if (font_size == 19.0 && is_label(t, b"Resource Packs"))
        || is_label(t, "Sunrise • Tap for versions, description & screenshots".as_bytes())
        || is_label(t, b"Search mods or paste .smod HTTPS link...")
        || is_label(t, b"Search mods, or paste .smod HTTPS link...")
    {
        mod_compat::bridge(b"\0".as_ptr(), 37, ptr::null_mut());
    }
    if let Some(z) = find(t) {
        return Text(z.as_ptr(), z.len());
    }
    if let Some(z) = build_zh::progress(t, out) {
        return z;
    }
    if t.ends_with(b")") {
        // The details view only knows the newest release. The actual file
        // is chosen from the signed registry in the version picker.
        if t.starts_with(b"Download Mods (") {
            let label = "选择版本并下载";
            return Text(label.as_ptr(), label.len());
        }
        for (label, zh) in [
            ("Download Resource packs (", "下载资源包（"),
            ("Download Shader packs (", "下载光影包（"),
            ("Enable Built-in (", "启用内置模组（"),
        ] {
            if n > label.len() && is_label(t.get_unchecked(..label.len()),label.as_bytes()) {
                let version = t.get_unchecked(label.len()..n - 1);
                let value = if is_label(version,b"Latest") { "最新版本".as_bytes() } else { version };
                return join(out,zh.as_bytes(),value,"）".as_bytes(),t);
            }
        }
    }
    if n > 4 && t.ends_with(" ›".as_bytes()) {
        if let Some(z) = find(t.get_unchecked(..n - 4)) {
            return join(out, z, " ›".as_bytes(), b"", t);
        }
    }
    if t.starts_with(b"No completion record for the previous session; last phase: ") {
        let z = "上次运行未正常结束，可能是安卓关闭了后台进程。";
        return Text(z.as_ptr(), z.len());
    }
    for key in [
        "Shader Pack (.zip)",
        "Resource Pack (.zip)",
        "Sunrise Mod (.smod)",
    ] {
        if t.starts_with(key.as_bytes()) && n > key.len() && *p.add(key.len()) == b' ' {
            if let Some(z) = find(key.as_bytes()) {
                return join(out, z, t.get_unchecked(key.len()..), b"", t);
            }
        }
    }
    for suffix in [
        " mods available - select Install to download",
        " results - select Install to download",
    ] {
        if t.ends_with(suffix.as_bytes()) && n > suffix.len() && (*p).is_ascii_digit() {
            return join(
                out,
                "找到 ".as_bytes(),
                t.get_unchecked(..n - suffix.len()),
                " 项，点击“安装”即可下载".as_bytes(),
                t,
            );
        }
    }
    // Only format known counter labels. Leave arbitrary user names, URLs,
    // file paths and the contents of game data untouched.
    if *p.add(n - 1) == b')' && n > 4 {
        let mut i = n - 2;
        while i > 1 && ((*p.add(i)).is_ascii_digit() || *p.add(i) == b',') {
            i -= 1;
        }
        if i > 1 && i < n - 2 && *p.add(i) == b'(' && *p.add(i - 1) == b' ' {
            if let Some(z) = find(t.get_unchecked(..i - 1)) {
                return join(out, z, t.get_unchecked(i - 1..), b"", t);
            }
        }
    }
    if n > 8 && t.ends_with(b" elapsed") {
        return join(out, "已用时 ".as_bytes(), t.get_unchecked(..n - 8), b"", t);
    }
    if n > 7 && t.ends_with(b" MB") && (*p).is_ascii_digit() {
        for i in 1..n - 4 {
            if t.get_unchecked(i..i + 4) == b" of " {
                return join(
                    out,
                    t.get_unchecked(..i),
                    b" / ",
                    t.get_unchecked(i + 4..),
                    t,
                );
            }
        }
    }
    Text(p, n)
}
