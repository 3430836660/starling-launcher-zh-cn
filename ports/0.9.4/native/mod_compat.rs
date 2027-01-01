//! Adapter for the two signed-registry install workers and the per-mod build worker.
//! All offsets are specific to the SHA-pinned 0.9.4 Android arm64 release.
use core::{
    mem::{transmute, MaybeUninit},
    ptr, slice,
};

type P = *const u8;
extern "C" {
    fn context33(p: *mut usize);
    fn revoked33(index: P, id: P, len: usize, sha: P, size: usize) -> usize;
    fn contains33(set: P, sha: P) -> usize;
    fn alloc33(size: usize, align: usize) -> *mut u8;
}

// JNI 1.6 indices. Use the Application class loader even on Rust-created threads.
unsafe fn slot(obj: usize, n: usize) -> usize {
    *((*(obj as *const *const usize)).add(n))
}
type GetId = unsafe extern "C" fn(usize, usize, P, P) -> usize;
type ObjectCall = unsafe extern "C" fn(usize, usize, usize, *const usize) -> usize;
unsafe fn clean(env: usize) -> bool {
    let check: unsafe extern "C" fn(usize) -> u8 = transmute(slot(env, 228));
    if check(env) == 0 {
        return true;
    }
    let clear: unsafe extern "C" fn(usize) = transmute(slot(env, 17));
    clear(env);
    false
}
unsafe fn java(env: usize, app: usize, data: P, event: i32, out: *mut u8) -> i32 {
    let class: unsafe extern "C" fn(usize, usize) -> usize = transmute(slot(env, 31));
    let method: GetId = transmute(slot(env, 33));
    let static_id: GetId = transmute(slot(env, 113));
    let call: ObjectCall = transmute(slot(env, 36));
    let string: unsafe extern "C" fn(usize, P) -> usize = transmute(slot(env, 167));
    let dispatch: unsafe extern "C" fn(usize, usize, usize, *const usize) -> i32 =
        transmute(slot(env, 131));
    macro_rules! get {
        ($val:expr) => {{
            let v = $val;
            if !clean(env) || v == 0 {
                return -2;
            }
            v
        }};
    }
    let ac = get!(class(env, app));
    let mid = get!(method(
        env,
        ac,
        b"getClassLoader\0".as_ptr(),
        b"()Ljava/lang/ClassLoader;\0".as_ptr()
    ));
    let loader = get!(call(env, app, mid, ptr::null()));
    let lc = get!(class(env, loader));
    let load = get!(method(
        env,
        lc,
        b"loadClass\0".as_ptr(),
        b"(Ljava/lang/String;)Ljava/lang/Class;\0".as_ptr()
    ));
    let name = get!(string(
        env,
        b"io.github.juanluci.starling.ModCompat\0".as_ptr()
    ));
    let cls = get!(call(env, loader, load, &name));
    if event >= 34 {
        let lookup = get!(static_id(env, cls, b"catalog\0".as_ptr(), b"(Ljava/lang/String;I)[B\0".as_ptr()));
        let input = get!(string(env, data));
        let invoke: ObjectCall = transmute(slot(env, 116));
        let result = invoke(env, cls, lookup, [input, (event-34) as usize].as_ptr());
        if !clean(env) || result == 0 || out.is_null() {return 0;}
        let length: unsafe extern "C" fn(usize,usize)->i32 = transmute(slot(env,171));
        let n = length(env,result);
        if !clean(env) || n <= 0 || n > (if event == 41 || event == 42 { 24576 } else { 512 }) {return 0;}
        let copy: unsafe extern "C" fn(usize,usize,i32,i32,*mut u8) = transmute(slot(env,200));
        copy(env,result,0,n,out);
        return if clean(env) { n } else { 0 };
    }
    let run = get!(static_id(
        env,
        cls,
        b"dispatch\0".as_ptr(),
        b"(Ljava/lang/String;I)I\0".as_ptr()
    ));
    let input = get!(string(env, data));
    let result = dispatch(env, cls, run, [input, event as usize].as_ptr());
    if clean(env) {
        result
    } else {
        -2
    }
}

#[inline(never)]
unsafe fn notify(data: P, event: i32) -> i32 {
    bridge(data, event, ptr::null_mut())
}

pub(super) unsafe fn bridge(data: P, event: i32, out: *mut u8) -> i32 {
    let mut ctx = [0usize; 3];
    context33(ctx.as_mut_ptr());
    let [present, vm, app] = ctx;
    if present != 1 || vm == 0 || app == 0 {
        return -2;
    }
    let current: unsafe extern "C" fn(usize, *mut usize, i32) -> i32 = transmute(slot(vm, 6));
    let mut env = 0;
    let status = current(vm, &mut env, 0x10006);
    if status == -2 {
        let attach: unsafe extern "C" fn(usize, *mut usize, usize) -> i32 = transmute(slot(vm, 4));
        if attach(vm, &mut env, 0) != 0 {
            return -2;
        }
    } else if status != 0 {
        return -2;
    }
    let push: unsafe extern "C" fn(usize, i32) -> i32 = transmute(slot(env, 19));
    let pop: unsafe extern "C" fn(usize, usize) -> usize = transmute(slot(env, 20));
    let check: unsafe extern "C" fn(usize) -> u8 = transmute(slot(env, 228));
    let mut result = -2;
    if check(env) == 0 {
        if push(env, 16) == 0 {
            result = java(env, app, data, event, out);
            pop(env, 0);
        } else {
            clean(env);
        }
    }
    if status == -2 {
        let detach: unsafe extern "C" fn(usize) -> i32 = transmute(slot(vm, 5));
        detach(vm);
    }
    result
}

unsafe fn num(p: P, offset: usize) -> usize {
    ptr::read_unaligned(p.add(offset).cast())
}
unsafe fn field<'a>(p: P, offset: usize) -> &'a [u8] {
    let len = num(p, offset + 16);
    let addr = num(p, offset + 8);
    if len == 0 || len > 512 || addr < 4096 {
        return b"";
    }
    slice::from_raw_parts(addr as P, len)
}

struct Message {
    buf: MaybeUninit<[u8; 16384]>,
    size: usize,
}
impl Message {
    fn add(&mut self, s: &[u8]) -> bool {
        if s.is_empty() || self.size + s.len() >= 16384 {
            return false;
        }
        for ch in s {
            unsafe {
                ptr::write_volatile(self.buf.as_mut_ptr().cast::<u8>().add(self.size), *ch);
            }
            self.size += 1;
        }
        true
    }
    unsafe fn send(&mut self, event: i32) -> i32 {
        let p = self.buf.as_mut_ptr().cast::<u8>();
        *p.add(self.size) = 0;
        notify(p, event)
    }
}
fn token(s: &[u8]) -> bool {
    !s.is_empty() && s.iter().all(|c| c.is_ascii_graphic())
}

// Only the native-mod branch fetches built_here() before newest().
#[no_mangle]
pub unsafe extern "C" fn loading33(p: P) {
    let mut msg = Message { buf: MaybeUninit::uninit(), size: 0 };
    project_header(&mut msg, p);
    msg.send(5);
}

unsafe fn project_header(msg: &mut Message, p: P) {
    let id = field(p, 0);
    if !token(id) {
        return;
    }
    let name = field(p, 24);
    msg.add(id);
    msg.add(b" ");
    msg.add(if !name.is_empty() && name.len() <= 90 && name.iter().all(|c| *c >= 32 && *c < 127) {
        name
    } else {
        id
    });
}

// The launcher enters here after newest() and before install_version().
// Only a confirmed row may produce Ok for a downloadable mod. Leave unrelated
// projects, upstream errors and the game's non-native path untouched.
#[no_mangle]
pub unsafe extern "C" fn choose33(
    index: P, p: P, selected: P, set: P, out: *mut usize, launcher: u32,
) {
    let native = match num(p, 0x1e0) {
        0x8000000000000001 => true,                   // Kind::NativeMod
        0x8000000000000000 if launcher != 0 => false, // Kind::Mod
        _ => return,
    };
    if selected.is_null() {
        // Keep the host's original Err(String) and its ownership.
        notify(b"\0".as_ptr(), 4);
        return;
    }
    let text = match pick(index, p, selected, set, native) {
        Ok(version) => {
            *out.add(1) = version as usize;
            return;
        }
        Err(-1) => "已取消下载，原有模组未更改。",
        Err(_) => {
            notify(b"\0".as_ptr(), 6);
            "无法选择模组版本，下载已停止。请返回列表后重试。"
        }
    };
    // Result<&Version, String>::Err with the host's own allocator. Even
    // allocation failure must not turn a cancellation into a download.
    let buf = alloc33(text.len(), 1);
    if buf.is_null() {
        *out = 0;
        *out.add(1) = 1; // String::new() uses a non-null dangling u8 pointer
        *out.add(2) = 0;
        return;
    }
    for (i, ch) in text.as_bytes().iter().enumerate() {
        ptr::write_volatile(buf.add(i), *ch);
    }
    *out = text.len();
    *out.add(1) = buf as usize;
    *out.add(2) = text.len();
}

unsafe fn pick(index: P, p: P, selected: P, set: P, native: bool) -> Result<P, i32> {
    let id = field(p, 0);
    let count = num(p, 0x118);
    if !token(id) || count == 0 || count > isize::MAX as usize / 0x1a8 {
        return Err(-2);
    }
    let first = num(p, 0x110) as P;
    let mut msg = Message { buf: MaybeUninit::uninit(), size: 0 };
    project_header(&mut msg, p);
    // One complete message holds fewer than 256 rows, even with 1-byte
    // version labels. Never substitute another file for an invalid choice.
    let mut rows = MaybeUninit::<[P; 256]>::uninit();
    let table = rows.as_mut_ptr().cast::<P>();
    let mut used = 0;
    let mut found = false;
    for i in 0..count {
        let v = first.add(i * 0x1a8);
        if field(v, 0x90) != b"26.3" {
            continue;
        }
        let sha = field(v, 0x120);
        if sha.len() != 64 || !sha.iter().all(u8::is_ascii_hexdigit) {
            return Err(-2);
        }
        if revoked33(index, id.as_ptr(), id.len(), sha.as_ptr(), 64) != 0 {
            continue;
        }
        let ver = field(v, 0);
        if !token(ver) {
            return Err(-2);
        }
        let built = native && num(set, 16) != 0 && contains33(set, v.add(0x120)) != 0;
        if used >= 256 || !(msg.add(b"\n")
            && msg.add(ver)
            && msg.add(b" ")
            && msg.add(sha)
            && msg.add(if built { b" 1" } else { b" 0" }))
        {
            return Err(-2);
        }
        *table.add(used) = v;
        used += 1;
        found |= v == selected;
    }
    if !found {
        return Err(-2);
    }
    let choice = msg.send(if native { 0 } else { 3 });
    if choice >= 0 && (choice as usize) < used {
        Ok(*table.add(choice as usize))
    } else {
        Err(choice)
    }
}

#[no_mangle]
pub unsafe extern "C" fn report33(wanted: P, count: usize, event: i32) {
    // Borrow Vec<(PathBuf, Wanted)> only while compile_from_store owns it.
    if count == 0 || count > 1024 {
        return;
    }
    let mut msg = Message {
        buf: MaybeUninit::uninit(),
        size: 0,
    };
    for i in 0..count {
        let id = field(wanted.add(i * 72), 24);
        if !token(id) || id.iter().any(|c| *c == b'/') || id == b".." || !msg.add(id) || !msg.add(b"\n") {
            return;
        }
    }
    msg.send(event);
}
