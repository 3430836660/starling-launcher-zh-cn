//! Starling 0.9.4 arm64 ProjectModal only. Never replace project state, links or files.
use super::{catalog::catalog_label, is_label, Text};
use core::{mem::MaybeUninit,ptr,slice};

type P = *const u8;
extern "C" {
    fn alloc33(size:usize, align:usize) -> *mut u8;
    fn measure_detail(ui:P, face:usize, text:P, len:usize, size:f32) -> f32;
}

unsafe fn copy(dst:*mut u8, src:P, len:usize) {
    for i in 0..len {
        ptr::write_volatile(dst.add(i), *src.add(i));
    }
}

unsafe fn at(p:P, n:usize, s:&[u8]) -> bool {
    n >= s.len() && is_label(slice::from_raw_parts(p,s.len()), s)
}

// Only called for the fitted author line. Leave the author and licence intact.
pub unsafe fn meta(p:P, n:usize, out:*mut u8) -> Text {
    if p.is_null() || n > 480 || !at(p,n,b"by ") { return Text(p,n); }
    let mut pos = 0usize;
    let mut i = 0usize;
    while i < n {
        let s = p.add(i);
        let (skip, replacement) = if i == 0 {
            (3, "作者：".as_bytes())
        } else if at(s,n-i,b" downloads") {
            (10, " 次下载".as_bytes())
        } else if at(s,n-i,b"Syncing Modrinth details...") {
            (b"Syncing Modrinth details...".len(), "正在同步 Modrinth 详情…".as_bytes())
        } else {
            (1, slice::from_raw_parts(s,1))
        };
        if pos + replacement.len() > 512 { return Text(p,n); }
        copy(out.add(pos),replacement.as_ptr(),replacement.len());
        pos += replacement.len();
        i += skip;
    }
    Text(out,pos)
}

// Rust String and Vec have this field order in the pinned Android binary.
// Every allocation uses the original allocator and is released by the host.
#[repr(C)]
pub struct Words { cap:usize, data:*mut u8, len:usize }

unsafe fn wrap(ui:P, width:f32, face:usize, size_px:f32, p:P, len:usize, ends:*mut usize, mut count:usize) -> usize {
    let mut i=0;
    while i < len {
        let start=i;
        let mut last_break=i;
        let mut estimate=0.0f32;
        while i<len {
            let byte=*p.add(i);
            if byte==10 {break;}
            let size=if byte<128 {1} else if byte<224 {2} else if byte<240 {3} else {4};
            if i+size>len {return 0;}
            let pixels = if byte==32 {4.0} else if size==1 {7.6} else {13.1};
            if i>start && estimate+pixels*(size_px/13.0)>width {
                if last_break>start && last_break+20>=i {i=last_break;}
                break;
            }
            estimate+=pixels;
            i+=size;
            if size>1 || byte==32 || byte==b'/' || byte==b'-' {last_break=i;}
        }
        // Especially wide Latin tokens and paths may exceed the estimate.
        while i>start && measure_detail(ui,face,p.add(start),i-start,size_px)>width {
            let mut prev=i-1;
            while prev>start && *p.add(prev)&0xc0==0x80 {prev-=1;}
            if prev==start {break;}
            i=prev;
        }
        if count>=1024 {return 0;}
        *ends.add(count*2)=p.add(start) as usize;
        *ends.add(count*2+1)=i-start;
        count+=1;
        if i<len && *p.add(i)==10 {i+=1;}
    }
    count
}

// Only localize messages that the host actually provided. Never source a
// verification status from a translation pack. Unknown clauses stay verbatim.
unsafe fn notice(p: P, len: usize, out: *mut u8) -> Text {
    let mut i = 0;
    let mut pos = 0;
    while i < len {
        let tail = p.add(i);
        let mut skip = 1;
        let mut value = slice::from_raw_parts(tail, 1);
        macro_rules! phrase {
            ($from:literal, $to:literal) => {
                if at(tail, len - i, $from.as_bytes()) {
                    skip = $from.len();
                    value = $to.as_bytes();
                }
            };
        }
        if i == 0 {
            phrase!("Made by ", "制作方：");
        } else if at(tail, len-i, b". Not made or endorsed by the Sunrise project (") {
            phrase!(". Not made or endorsed by the Sunrise project (", "。本项目并非由 Sunrise 团队制作或背书 (");
        } else if i >= 5 && at(p.add(i-5), 5, " • ".as_bytes()) {
            phrase!("Listed in the registry's signed index: the launcher checks its checksum against it",
                    "已收录于签名索引，启动器会对照索引校验文件摘要");
            phrase!("Signed by its author: the launcher checks the signature",
                    "作者已签名，启动器会验证签名");
            phrase!("Unsigned: the launcher checks its checksum only",
                    "没有签名，启动器仅校验文件摘要");
            phrase!("Native code: it is compiled into the game and runs with full access to your computer. Its source was reviewed before it was listed",
                    "原生代码会编译进游戏，运行时拥有对你设备的完全访问权限。收录前已审核其源代码");
            phrase!("Built by the launcher on Sunrise ", "由启动器基于 Sunrise 构建，版本 ");
            phrase!("Asks for nothing beyond its own log", "仅请求访问自身日志");
        }
        if pos + value.len() > 8192 { return Text(p,len); }
        copy(out.add(pos), value.as_ptr(), value.len());
        pos += value.len();
        i += skip;
    }
    Text(out,pos)
}

#[no_mangle]
pub unsafe extern "C" fn description_lines(project:P, original:P, len:usize,
                                          rows:*mut Words, ui:P, width:f32) -> usize {
    if original.is_null() || !(width>=64.0 && width<=2048.0) {return 0;}
    let mut scratch=MaybeUninit::<[u8;24576]>::uninit();
    let out=scratch.as_mut_ptr().cast::<u8>();
    let Text(body,n)=catalog_label(project,7,original,len,out);
    if body!=out || n==0 {return 0;}
    let mut ranges=MaybeUninit::<[usize;2048]>::uninit();
    let ends=ranges.as_mut_ptr().cast::<usize>();
    let mut count=0;
    // The upstream enrichment worker can prepend per-project trust and
    // permission information. Keep this outside the ZIP.
    let mut notice_buf = MaybeUninit::<[u8;8192]>::uninit();
    if *project.add(0xf8) == 2 && at(original,len,b"Made by ") {
        let mut k=0;
        while k+1<len && k<4096 {
            if *original.add(k)==10 && *original.add(k+1)==10 {break;}
            k+=1;
        }
        if k+1>=len || k>=4096 {return 0;}
        let Text(info, ninfo) = notice(original,k+2,notice_buf.as_mut_ptr().cast());
        count=wrap(ui,width,0,13.0,info,ninfo,ends,0);
        if count==0 {return 0;}
    }
    count=wrap(ui,width,0,13.0,body,n,ends,count);
    if count==0 {return 0;}
    emit(rows, ends, count)
}

// Look up only full upstream titles, popup text or individual news paragraphs.
// An unknown message is wrapped by the original Starling code.
#[no_mangle]
pub unsafe extern "C" fn team_lines(ui:P, face:usize, original:P, len:usize,
                                     rows:*mut Words, size:f32, width:f32) -> usize {
    if original.is_null() || len == 0 || len > 1019 || !(width>=64.0 && width<=4096.0)
        || !(size>=10.0 && size<=24.0) { return 0; }
    let mut key=MaybeUninit::<[u8;1024]>::uninit();
    let p=key.as_mut_ptr().cast::<u8>();
    copy(p,b"news|".as_ptr(),5);
    copy(p.add(5),original,len);
    let Some(zh)=super::find(slice::from_raw_parts(p,len+5)) else {return 0;};
    let mut ranges=MaybeUninit::<[usize;2048]>::uninit();
    let ends=ranges.as_mut_ptr().cast::<usize>();
    let count=wrap(ui,width,face,size,zh.as_ptr(),zh.len(),ends,0);
    if count==0 {return 0;}
    emit(rows,ends,count)
}

unsafe fn emit(rows:*mut Words, ends:*const usize, count:usize) -> usize {
    let strings=alloc33(count*24,8).cast::<Words>();
    if strings.is_null() {return 0;}
    ptr::write(rows,Words{cap:count,data:strings.cast(),len:0});
    for i in 0..count {
        let src=*ends.add(i*2) as P;
        let size=*ends.add(i*2+1);
        let dest=if size==0 {1usize as *mut u8} else {alloc33(size,1)};
        if dest.is_null() {return 0;}
        copy(dest,src,size);
        ptr::write(strings.add(i),Words{cap:size,data:dest,len:size});
        (*rows).len=i+1;
    }
    1
}
