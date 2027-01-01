"""Keep first-use Chinese glyphs on a drawable batch in Starling 0.9.4 ARM64.

OptionsUi::collect_page_widgets draws into a disposable HudBatch during
hit testing. Draining Font::region.pending into it leaves the CPU cache
populated but the corresponding atlas rectangles blank on the GPU.
"""

import struct

from fonts import adrp, add_address, align


def characters(game, android):
    """Short labels and hints, including the phone-specific Display rows."""
    chars = set()
    for key, text in (game | android).items():
        if key.startswith(("starling.", "sunrise.")) and not key.startswith(
            ("sunrise.settings.", "sunrise.pages.", "sunrise.extras.", "starling.calibrate.")
        ):
            continue
        if len(text) <= 18:
            chars.update(c for c in text if ord(c) > 127)
    if not chars or len(chars) > 512:
        raise ValueError(f"Review the settings glyph budget ({len(chars)} characters)")
    return "".join(sorted(chars)).encode("utf-8")


# Preserve upstream mod dispatch, borrow checks and nested FontDraw handling.
# At DRAIN the host is about to move the pending Vec<Patch> to the caller.
DRAIN = 0x723D2D4
BACKGROUND = 0x73BD7C0  # OptionsUi::draw_background, after its collector early return
LINKS = {
    "sg_collecting": 0x75B98C8,  # widgets::is_collecting_widgets (thread-local)
    "sg_empty": 0x723D2C8,  # host's empty Vec return after length was set to zero
    "sg_move": DRAIN + 4,
    "sg_width": 0x7121C88,  # HudBatch::text_width(&HudAtlas, &str)
    "sg_background": BACKGROUND + 4,
}


def assembly(glyphs):
    # Call the original font provider once per atlas generation. Width measures
    # through Font::glyph and queues pixels without emitting offscreen quads.
    return f"""
.text
.balign 16
.global sg_drain
sg_drain:
    ldr x9,[x0,#0xc8]
    cbz x9,1f
    stp x0,x8,[sp,#-32]!
    str x30,[sp,#16]
    bl sg_collecting
    mov w9,w0
    ldr x30,[sp,#16]
    ldp x0,x8,[sp],#32
    tbz w9,#0,1f
    str xzr,[x8,#16]
    b sg_empty
1:
    ldur q0,[x0,#0xb8]
    b sg_move

.balign 16
.global sg_prepare
sg_prepare:
    // x20 = HudAtlas. Font at +0x78, generation at Font+0x108.
    ldr x10,[x20,#0x180]
    add x10,x10,#1
.global sg_epoch_addr
sg_epoch_addr:
    nop
    nop
    ldar x11,[x9]
    cmp x10,x11
    b.eq 2f
    stp x9,x10,[sp,#-16]!
    mov x0,x20
    adr x1,sg_chars
    mov x2,#{len(glyphs)}
    bl sg_width
    ldp x9,x10,[sp],#16
    stlr x10,[x9]
2:
    ldr q1,[x19,#0x1500]
    b sg_background
sg_chars:
    .byte {','.join(map(str, glyphs))}
.balign 4
""" + "".join(f".global {key}\n{key}:\n    nop\n" for key in LINKS)


def apply(data, obj, sym, va, branch):
    for pc, op in {
        0x723D2B8: 0xB40000E9,  # nested draws already defer uploads
        0x723D2C8: 0x52800109,
        0x723D2CC: 0xA900251F,
        0x723D2D0: 0xD65F03C0,
        DRAIN: 0x3CCB8000,
        DRAIN + 4: 0xF9406409,
        0x75B98C8: 0xA9BF7BFD,
        0x73BD7A4: 0xAA0403F4,
        0x73BD7B8: 0x9492C0AE,
        0x73BD7BC: 0x370021E0,
        BACKGROUND: 0x3DC54261,
        0x7121C88: 0x9101E000,
        0x723CA20: 0xF900866A,
    }.items():
        if struct.unpack_from("<I", data, pc - 0x4000)[0] != op:
            raise ValueError(f"Unexpected settings font code at {pc:#x}")

    # Reserve one aligned zero-initialized u64 after the last writable segment's
    # original BSS. Do not claim existing padding within Rust objects or alter RX.
    hdr = 64 + 4 * 56
    typ, flags, _, addr, _, _, size, _ = struct.unpack_from("<II6Q", data, hdr)
    epoch = addr + size
    if (typ, flags, epoch) != (1, 6, 0x9D27948) or epoch + 8 > align(epoch):
        raise ValueError("Unexpected 0.9.4 BSS layout")
    struct.pack_into("<Q", data, hdr + 40, size + 8)
    pos = sym["sg_epoch_addr"]
    assert struct.unpack_from("<II", obj, pos) == (0xD503201F,) * 2
    struct.pack_into("<II", obj, pos, adrp(va + pos, epoch, 9), add_address(epoch, 9))
    for name, target in LINKS.items():
        offset = sym[name]
        assert struct.unpack_from("<I", obj, offset)[0] == 0xD503201F
        struct.pack_into("<I", obj, offset, branch(va + offset, target))
    for pc, entry in ((DRAIN, "sg_drain"), (BACKGROUND, "sg_prepare")):
        struct.pack_into("<I", data, pc - 0x4000, branch(pc, va + sym[entry]))
