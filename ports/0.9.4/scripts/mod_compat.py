"""0.9.4 arm64 call sites. Keep both upstream installers, validation and file writes."""
import struct

SITES = {
    # newest: return Ok, before releasing the built-source set.
    0x5840060: (0x92800008, "game33"),
    # Show a loading state before the native build index network lookup.
    0x6249CA0: (0x9100E3E8, "picker_loading"),
    # Launcher install: newest has returned, before the stock result check.
    0x6249D0C: (0xF9438BE8, "launcher33"),
    # compile_from_store: after committing native-libs, or dropping a failed request.
    0x5141ED8: (0x910263E8, "success33"),
    0x5142190: (0x9100E3E0, "failure33"),
}
LINKS = {
    "game_done33": 0x58400E8,
    "picker_lookup": 0x6249CA4,
    "launcher_done33": 0x6249D10,
    "success_done33": 0x5141EDC,
    "failure_done33": 0x5142194,
    "alloc33": 0x98E0EB0,
    "revoked33": 0x984C400,
    "contains33": 0x57D05D0,
    "try_context33": 0x8E0B204,
}
# Call sites for the launcher cards and in-game catalog. The callee returns
# owned fitted text. Keep the temporary UTF-8 buffer alive through that call.
CARDS = [
    (0x5488DE4, 0x9510AA4F, 28, 2, 2, 0x98B3720),
    (0x5488E68, 0x9510AA16, 28, 3, 3, 0x98B36C0),
]


def catalog_assembly():
    code = ".text\n"
    for pc, opcode, project, field, arg, target in CARDS:
        name = f"card34_{field}"
        SITES[pc] = (opcode, name)
        LINKS[f"fit34_{field}"] = target
        LINKS[f"resume34_{field}"] = pc + 4
        code += f"""
.global {name}
{name}:
    sub sp,sp,#608
    stp x0,x1,[sp]
    stp x2,x3,[sp,#16]
    stp x4,x8,[sp,#32]
    stp q0,q1,[sp,#48]
    mov x0,x{project}
    mov w1,#{field}
    ldp x2,x3,[sp,#{arg*8}]
    add x4,sp,#96
    bl catalog_label
    stp x0,x1,[sp,#{arg*8}]
    ldp x0,x1,[sp]
    ldp x2,x3,[sp,#16]
    ldp x4,x8,[sp,#32]
    ldp q0,q1,[sp,#48]
    bl fit34_{field}
    add sp,sp,#608
    b resume34_{field}
"""
    return code


# 0.9.4 inlines fit_text in launcher pages. Its six-word closure has the
# UTF-8 slice in words 3 and 4. Fit a private copy, preserving the caller's
# buffer and the original function's owned result in x8.
def launcher_cards():
    code = ""
    for pc, op, project, field in [
        (0x61B1F2C, 0x9402B131, "add x0,x27,#0x5d8", 6),
        (0x61B21EC, 0x9402B081, "add x0,x27,#0x5d8", 8),
        (0x61B8A68, 0x94029662, "mov x0,x26", 0),
        (0x61B8BC4, 0x9402960B, "mov x0,x26", 1),
    ]:
        SITES[pc] = (op, f"label94_{field}")
        LINKS[f"done94_{field}"] = pc + 4
        code += f"""
.global label94_{field}
label94_{field}:
    sub sp,sp,#576
    stp x0,x8,[sp]
    ldp q0,q1,[x1]
    ldr q2,[x1,#32]
    stp q0,q1,[sp,#16]
    str q2,[sp,#48]
    ldp x2,x3,[x1,#24]
    {project}
    mov w1,#{field}
    add x4,sp,#64
    bl catalog_label
    stp x0,x1,[sp,#40]
    ldp x0,x8,[sp]
    add x1,sp,#16
    bl fit_closure94
    add sp,sp,#576
    b done94_{field}
"""
    return code


# wrap_text_lines is a distinct call again. Preserve the complete upstream
# call on a translation miss, including face, font size and text width.
SITES[0x61B22AC] = (0x97F31136, "modal_description")
LINKS.update(wrap_original=0x5E76784, wrap_done=0x61B22B0,
             measure_detail=0x9856350, fit_closure94=0x625E3F0)
def notice_wrappers():
    code = ""
    for pc, op in [(0x61B616C, 0x97F30186), (0x61B6304, 0x97F30120),
                   (0x61B6AE8, 0x97F2FF27), (0x61B6B14, 0x97F2FF1C)]:
        name = f"notice_{pc:x}"
        SITES[pc] = (op, name)
        LINKS[name + "_done"] = pc + 4
        code += f"""
.global {name}
{name}:
    sub sp,sp,#64
    stp x0,x1,[sp]
    stp x2,x3,[sp,#16]
    str x8,[sp,#32]
    stp d0,d1,[sp,#48]
    mov x4,x8
    bl team_lines
    cbnz w0,1f
    ldp x0,x1,[sp]
    ldp x2,x3,[sp,#16]
    ldr x8,[sp,#32]
    ldp d0,d1,[sp,#48]
    bl wrap_original
1:
    add sp,sp,#64
    b {name}_done
"""
    return code


# Only the subtitle below Starling in launcher_pages. Replace the borrowed
# slice before the original width fitting, leaving self.app_version intact.
HEADER = "0.9.4 · 小白汉化版".encode("utf-8")
SITES[0x61B033C] = (0xF95F2A89, "header94")
LINKS["header_done94"] = 0x61B0340
HEADER_ASM = f"""
.balign 4
.global header94
header94:
    adr x9, header_text94
    mov x8, #{len(HEADER)}
    b header_done94
header_text94:
    .byte {",".join(str(value) for value in HEADER)}
.balign 4
"""

ASM = catalog_assembly() + HEADER_ASM + launcher_cards() + notice_wrappers() + """
.text
.global modal_description
modal_description:
    sub sp,sp,#64
    stp x0,x1,[sp]
    stp x2,x3,[sp,#16]
    str x8,[sp,#32]
    stp d0,d1,[sp,#48]
    mov x4,x0
    add x0,x27,#0x5d8
    mov x1,x2
    mov x2,x3
    mov x3,x8
    fmov s0,s1
    bl description_lines
    cbnz w0,1f
    ldp x0,x1,[sp]
    ldp x2,x3,[sp,#16]
    ldr x8,[sp,#32]
    ldp d0,d1,[sp,#48]
    bl wrap_original
1:
    add sp,sp,#64
    b wrap_done


.global game33
game33:
    mov x8,#-1
    stp x8,x26,[x19]
    mov x0,x21
    mov x1,x20
    mov x2,x26
    mov x3,sp
    mov x4,x19
    mov w5,#0
    bl choose33
    b game_done33

.global picker_loading
picker_loading:
    mov x0,x22
    bl loading33
    add x8,sp,#0x38
    b picker_lookup

.global launcher33
launcher33:
    add x0,x25,#0x10
    mov x1,x22
    add x3,sp,#0x38
    add x4,sp,#0x710
    ldp x8,x2,[x4]
    cmn x8,#1
    csel x2,x2,xzr,eq
    mov w5,#1
    bl choose33
    ldr x8,[sp,#0x710]
    b launcher_done33

.global success33
success33:
    ldp x0,x1,[sp,#0x40]
    mov w2,#1
    bl report33
    add x8,sp,#0x98
    b success_done33

.global failure33
failure33:
    ldr x8,[x19]
    cmp x8,#1
    b.ne failure_restore33
    ldp x0,x1,[sp,#0x40]
    mov w2,#2
    bl report33
failure_restore33:
    add x0,sp,#0x38
    b failure_done33

.global context33
context33:
    mov x8,x0
    b try_context33
""" + "".join(f".global {n}\n{n}:\n    nop\n" for n in LINKS)


def apply(data, obj, sym, va, branch):
    # Cross-check the native discriminant, version vector, revocation check,
    # membership test, HA result call, wanted id and ndk_context prologue.
    checks = {0x583FF90: 0xF940F02C, 0x583FFCC: 0xF9408A9A, 0x584002C: 0x950030F5,
              0x5840044: 0x97FE4163, 0x5840064: 0xA9006A68, 0x6249D08: 0x94D8461A,
              0x513DF88: 0x9100A118, 0x8E0B204: 0xD10183FF}
    checks.update({
        0x61B1E9C: 0xF9430B69, 0x61B1EB4: 0xF9430F68, 0x61B89F4: 0xA943A349,
        0x61B2288: 0xF9437362, 0x61B2290: 0xF9437763, 0x61B22A0: 0xD10243A8,
        0x61B22A4: 0x910B23E0, 0x61B22A8: 0x2A1F03E1,
        0x61B8A5C: 0x911743E1, 0x61B8BB8: 0x911743E1,
        0x61B1F28: 0x911743E1, 0x61B21E8: 0x911743E1,
        0x5140EC8: 0xAD0207E0, 0x5141EB8: 0xA9440FE2,
        0x5140E84: 0xAA0803F3, 0x5142194: 0x97F38E25,
    })
    for addr, value in checks.items():
        assert struct.unpack_from("<I", data, addr - 0x4000)[0] == value
    for name, dest in LINKS.items():
        offset = sym[name]
        assert struct.unpack_from("<I", obj, offset)[0] == 0xD503201F
        struct.pack_into("<I", obj, offset, branch(va + offset, dest))
    for pc, (word, name) in SITES.items():
        assert struct.unpack_from("<I", data, pc - 0x4000)[0] == word
        struct.pack_into("<I", data, pc - 0x4000, branch(pc, va + sym[name]))
