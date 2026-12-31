"""0.9.3 arm64 call sites. Keep both upstream installers, validation and file writes."""
import struct

SITES = {
    # newest: return Ok, before releasing the built-source set.
    0x5849A78: (0x92800008, "game33"),
    # Launcher install: newest has returned, before the stock result check.
    0x5F72AD8: (0xF9438BE8, "launcher33"),
    # compile_from_store: after committing native-libs, or dropping a failed request.
    0x5144A30: (0x9102E3E8, "success33"),
    0x5144CE8: (0x910163E0, "failure33"),
}
LINKS = {
    "game_done33": 0x5849B00,
    "launcher_done33": 0x5F72ADC,
    "success_done33": 0x5144A34,
    "failure_done33": 0x5144CEC,
    "alloc33": 0x98E0BF0,
    "revoked33": 0x984C230,
    "contains33": 0x57D9FE8,
    "try_context33": 0x8E0B078,
}
# Call sites for the launcher cards and in-game catalog. The callee returns
# owned fitted text. Keep the temporary UTF-8 buffer alive through that call.
CARDS = [
    # Project modal: base x27 + 0x5d8. Hook before upstream fitting.
    (0x5E8A138, 0x94E73022, 27, 6, 2, 0x98561C0),
    (0x5E8A390, 0x94E72F8C, 27, 8, 2, 0x98561C0),
    (0x5E8F330, 0x94E71BA4, 26, 0, 2, 0x98561C0),
    (0x5E8F428, 0x94E71B66, 26, 1, 2, 0x98561C0),
    (0x5689B60, 0x9508A648, 28, 2, 2, 0x98B3480),
    (0x5689BE4, 0x9508A60F, 28, 3, 3, 0x98B3420),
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
    {"add x0,x0,#0x5d8" if field in (6,8) else ""}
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


# The 0.9.3 compiler inlined wrap_text_lines. Its empty Vec<String> lives
# at fp-0xb0. Fall through to the original loop when a project has no body.
SITES[0x5E8A484] = (0x14000011, "modal_description")
LINKS.update(wrap_original=0x5E8A4C8, wrap_done=0x5E8AEA8, measure_detail=0x98561A0)
ASM = catalog_assembly() + """
.text
.global modal_description
modal_description:
    add x0,x27,#0x5d8
    mov x1,x22
    mov x2,x23
    sub x3,x29,#0xb0
    add x4,sp,#0x318
    fmov s0,s8
    bl description_lines
    cbnz w0,1f
    b wrap_original
1:
    b wrap_done

.text
.global game33
game33:
    mov x8,#-1
    stp x8,x26,[x19]
    mov x0,x21
    mov x1,x20
    mov x2,x26
    mov x3,sp
    mov x4,x19
    bl choose33
    b game_done33

.global launcher33
launcher33:
    ldr x8,[sp,#0x710]
    cmn x8,#1
    b.ne launcher_restore33
    add x0,x25,#0x10
    mov x1,x22
    ldr x2,[sp,#0x718]
    add x3,sp,#0x38
    add x4,sp,#0x710
    bl choose33
launcher_restore33:
    ldr x8,[sp,#0x710]
    b launcher_done33

.global success33
success33:
    ldp x0,x1,[sp,#0x60]
    mov w2,#1
    bl report33
    add x8,sp,#0xb8
    b success_done33

.global failure33
failure33:
    ldr x8,[x19]
    cmp x8,#1
    b.ne failure_restore33
    ldp x0,x1,[sp,#0x60]
    mov w2,#2
    bl report33
failure_restore33:
    add x0,sp,#0x58
    b failure_done33

.global context33
context33:
    mov x8,x0
    b try_context33
""" + "".join(f".global {n}\n{n}:\n    nop\n" for n in LINKS)


def apply(data, obj, sym, va, branch):
    # Cross-check the native discriminant, version vector, revocation check,
    # membership test, HA result call, wanted id and ndk_context prologue.
    checks = {0x58499A8: 0xF940F02C, 0x58499E4: 0xF9408A9A, 0x5849A44: 0x950009FB,
              0x5849A5C: 0x97FE4163, 0x5849A7C: 0xA9006A68, 0x5F72AD4: 0x94E3A217,
              0x5140A4C: 0x9100A118, 0x8E0B078: 0xD10183FF}
    for addr, value in checks.items():
        assert struct.unpack_from("<I", data, addr - 0x4000)[0] == value
    for name, dest in LINKS.items():
        offset = sym[name]
        assert struct.unpack_from("<I", obj, offset)[0] == 0xD503201F
        struct.pack_into("<I", obj, offset, branch(va + offset, dest))
    for pc, (word, name) in SITES.items():
        assert struct.unpack_from("<I", data, pc - 0x4000)[0] == word
        struct.pack_into("<I", data, pc - 0x4000, branch(pc, va + sym[name]))
