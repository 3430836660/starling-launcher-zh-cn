"""Compile the Chinese UI layer for the official Android 0.9.4 arm64 build."""

import io
import os
import struct
import subprocess
import tempfile
from pathlib import Path

from elftools.elf.elffile import ELFFile
from fonts import align
import mod_compat
import mirror
import settings_glyphs

BASE = Path(__file__).resolve().parents[1]
# Entry arguments for the two 0.9.4 Ui implementations. The argument after
# text.ptr is its byte length. fit_text also passes its result address in x8.
UI = [
    (0x61A7C54, 4, 0xD10343FF),
    (0x61A7E7C, 3, 0xD10303FF),
    (0x61AB8EC, 3, 0xD10403FF),
    (0x61AB0E4, 2, 0xD10143FF),
    (0x61AB4A4, 2, 0xD10143FF),
    (0x6290928, 3, 0x6DB63BEF),
    (0x628FE60, 2, 0x6DB733ED),
    # native_builds::wrapped(ui, face, size, width, text). Translate the
    # complete result before the upstream word wrap splits compiler messages.
    (0x5146C4C, 2, 0xD10503FF),
]


def table(pairs):
    data = bytearray(4 + len(pairs) * 16)
    struct.pack_into("<I", data, 0, len(pairs))
    for i, (english, chinese) in enumerate(sorted(pairs.items())):
        a, b = english.encode(), chinese.encode()
        struct.pack_into(
            "<IIII", data, 4 + 16 * i, len(data), len(a), len(data) + len(a), len(b)
        )
        data.extend(a + b)
    return data


def compile_ui(pairs, glyphs):
    # Statically link the no_std Rust source. The result has no interpreter,
    # system imports or dynamic relocations. Scratch space is per call.
    tc = Path(os.environ["STARLING_RUST"])
    rust = tc / "bin/rustc.exe"
    lld = tc / "lib/rustlib/x86_64-pc-windows-msvc/bin/rust-lld.exe"
    asm = mod_compat.ASM + mirror.ASM + settings_glyphs.assembly(glyphs)
    for i, (_, r, original) in enumerate(UI):
        asm += f"""
        .balign 16
        .global entry{i}
        entry{i}:
        sub sp,sp,#672
        stp x0,x1,[sp]
        stp x2,x3,[sp,#16]
        stp x4,x5,[sp,#32]
        stp x6,x7,[sp,#48]
        stp x8,x30,[sp,#64]
        stp d0,d1,[sp,#80]
        stp d2,d3,[sp,#96]
        stp d4,d5,[sp,#112]
        stp d6,d7,[sp,#128]
        mov x0,x{r}
        mov x1,x{r + 1}
        add x2,sp,#160
        bl {"translate_build" if UI[i][0] == 0x5146C4C else "translate"}
        stp x0,x1,[sp,#{8 * r}]
        ldp x0,x1,[sp]
        ldp x2,x3,[sp,#16]
        ldp x4,x5,[sp,#32]
        ldp x6,x7,[sp,#48]
        ldr x8,[sp,#64]
        ldp d0,d1,[sp,#80]
        ldp d2,d3,[sp,#96]
        ldp d4,d5,[sp,#112]
        ldp d6,d7,[sp,#128]
        bl original{i}
        ldr x30,[sp,#72]
        add sp,sp,#672
        ret
        original{i}:
        .inst {original:#x}
        .global resume{i}
        resume{i}:
        nop
"""
    with tempfile.TemporaryDirectory() as name:
        tmp = Path(name)
        (tmp / "table").write_bytes(table(pairs))
        (tmp / "entry.S").write_text(asm, encoding="ascii")
        env = dict(
            os.environ, ZH_TABLE=str(tmp / "table"), ZH_ENTRY=str(tmp / "entry.S")
        )
        (tmp / "link.ld").write_text(
            "SECTIONS { . = 0; .ui : { *(.text*) *(.rodata*) } /DISCARD/ : { *(.eh_frame*) *(.comment*) } }"
        )
        subprocess.run(
            [
                rust,
                "--edition=2021",
                "--crate-type=lib",
                "--target=aarch64-linux-android",
                "-Cpanic=abort",
                "-Copt-level=2",
                "-Crelocation-model=pic",
                "--emit=obj",
                "-o",
                "ui.o",
                BASE / "native/launcher_zh.rs",
            ],
            env=env,
            cwd=tmp,
            check=True,
        )
        subprocess.run(
            [
                lld,
                "-flavor",
                "gnu",
                "-T",
                "link.ld",
                "--entry=entry0",
                "--no-undefined",
                "ui.o",
                "-o",
                "ui.elf",
            ],
            cwd=tmp,
            check=True,
        )
        elf = ELFFile(io.BytesIO((tmp / "ui.elf").read_bytes()))
        assert all(
            s.name == ".ui" or not s["sh_size"] or not s["sh_flags"] & 2
            for s in elf.iter_sections()
        )
        symbols = {
            s.name: s["st_value"]
            for s in elf.get_section_by_name(".symtab").iter_symbols()
        }
        return bytearray(elf.get_section_by_name(".ui").data()), symbols


def branch(pc, to):
    delta = to - pc
    assert delta % 4 == 0 and -(1 << 27) <= delta < (1 << 27)
    return 0x14000000 | ((delta // 4) & 0x3FFFFFF)


def apply(data, pairs, glyphs):
    obj, sym = compile_ui(pairs, glyphs)
    hdr = 64 + 9 * 56
    h = list(struct.unpack_from("<IIQQQQQQ", data, hdr))
    assert h[:2] == [1, 4] and h[2] + h[5] == len(data)
    start = align(len(data))
    va = start - h[2] + h[3]
    mod_compat.apply(data, obj, sym, va, branch)
    mirror.apply(data, obj, sym, va, branch)
    settings_glyphs.apply(data, obj, sym, va, branch)
    for i, (pc, reg, prologue) in enumerate(UI):
        pos = pc - 0x4000
        old = struct.unpack_from("<I", data, pos)[0]
        if old != prologue:
            raise RuntimeError(f"Unexpected UI entry {pc:x}: {old:x}")
        target = sym[f"resume{i}"]
        assert struct.unpack_from("<I", obj, target)[0] == 0xD503201F
        struct.pack_into("<I", obj, target, branch(va + target, pc + 4))
        struct.pack_into("<I", data, pos, branch(pc, va + sym[f"entry{i}"]))
    data.extend(bytes(start - len(data)))
    data.extend(obj)
    h[1] = 5  # static linked code and immutable constants, never writable
    h[5] = h[6] = len(data) - h[2]
    struct.pack_into("<IIQQQQQQ", data, hdr, *h)
