//! Translate a borrowed card label before the original fitting and wrapping routines.
use super::{mod_compat::bridge, Text};
use core::{ptr, slice};

#[no_mangle]
pub unsafe extern "C" fn catalog_label(
    project: *const u8, field: i32, text: *const u8, size: usize, buffer: *mut u8,
) -> Text {
    let original = Text(text, size);
    if field == 8 {
        return super::detail::meta(text, size, buffer);
    }
    if project.is_null() || text.is_null() || (size > 8192 && field != 7) {
        return original;
    }
    // Starling from_v2 uses the mod slot as Project.id (String: capacity, pointer, length).
    let words = project.cast::<usize>();
    let len = *words.add(2);
    if len == 0 || len > 64 {
        return original;
    }
    // The pinned launcher layout has SourceId and Kind after downloads.
    // Modrinth resource packs (both discriminants zero) use case-sensitive
    // project IDs. Keep the original mod namespace and ignore shaders.
    let modal = field == 6 || field == 7;
    let source = if field < 2 || modal { *project.add(0xf8) } else { 2 };
    let resource = (field < 2 || modal) && source == 0 && *project.add(0xf9) == 0;
    // Only Modrinth resource packs and Sunrise mods have detail dictionaries.
    if !resource && ((modal && source != 2) || (field < 2 && source == 0)) {
        return original;
    }
    if resource && len != 8 {
        return original;
    }
    let id = *words.add(1) as *const u8;
    let mut key = core::mem::MaybeUninit::<[u8; 65]>::uninit();
    let key = key.as_mut_ptr().cast::<u8>();
    for i in 0..len {
        let c = *id.add(i);
        let valid = if resource {
            c.is_ascii_alphanumeric()
        } else {
            c.is_ascii_lowercase() || c.is_ascii_digit() || c == b'_'
        };
        if !valid {
            return original;
        }
        ptr::write_volatile(key.add(i), c);
    }
    ptr::write_volatile(key.add(len), 0);
    let input = slice::from_raw_parts(text, size);
    // Keep compatibility messages when the game replaces a summary with a warning.
    if field == 3 {
        if *words.add(11) != size || size == 0 {
            return original;
        }
        let summary = *words.add(10) as *const u8;
        for i in 0..size {
            if *text.add(i) != *summary.add(i) {
                return original;
            }
        }
    }
    if input.starts_with(b"Native .hnmod temporarily unsupported") {
        return original;
    }
    let index = match field {
        0 | 1 if resource => 4 + field,
        6 if resource => 6,
        7 if resource => 8,
        0 | 6 => 0,
        7 => 7,
        2 if input.ends_with(b" (native mod)") => 2,
        2 => 0,
        _ => 1,
    };
    let n = bridge(key, 34 + index, buffer);
    if n > 0 { Text(buffer, n as usize) } else { original }
}
