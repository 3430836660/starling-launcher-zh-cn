"""Starling 0.9.4 only. Mirror the two v2 uploads with the original body and agent."""
import struct

# Agent.post, request after set(), send_bytes result, body slice load, first unchanged PC
POST = {
    0x513AF2C: (0x270, 0x160, "ldp x12,x13,[sp,#0x78]", 0x513AF64),
    0x51404AC: (0x140, 0x300, "ldr x12,[sp,#0x240]\n    ldr x13,[sp,#0x248]", 0x51404E8),
}
LINKS = {"r_post": 0x985CFB0, "r_send": 0x985D020}
ASM = """
.balign 4
r_headers:
    .ascii "Content-Typeapplication/octet-stream"
"""
for pc, (second, result, body, end) in POST.items():
    name = f"r{pc:x}"
    LINKS[name + "_next"] = pc + 4
    LINKS[name + "_end"] = end
    ASM += f"""
.global {name}
{name}:
    {body}
    add x9,sp,#{second}
    add x10,sp,#{result}
    bl r_submit
    cbnz w9,{name}_end_local
    bl r_post
    b {name}_next
{name}_end_local:
    b {name}_end
"""

# Slots inside the original stack frame only ever contain the original ureq types.
# The two request objects are consumed by set and send. Never follow an endpoint
# supplied by the caller other than the exact published v2 build+ABI pair.
ASM += """
r_submit:
    sub sp,sp,#160
    stp x0,x1,[sp]
    stp x2,x8,[sp,#16]
    stp x9,x10,[sp,#32]
    stp x12,x13,[sp,#48]
    str x30,[sp,#64]
    mov x0,x1
    mov x1,x2
    add x2,sp,#80
    mov w3,#11
    bl mirror_url
    cbz x0,r_original
    mov x2,x0
    add x1,sp,#80
    ldr x0,[sp]
    ldr x8,[sp,#24]
    bl r_post
    ldp x0,x8,[sp,#24]
    adr x1,r_headers
    mov w2,#12
    add x3,x1,#12
    mov w4,#24
    bl m_set
    ldp x0,x8,[sp,#32]
    ldp x1,x2,[sp,#48]
    bl r_send
    ldr x0,[sp,#40]
    ldr x8,[x0]
    cmn x8,#2
    b.eq r_answer
    cmn x8,#1
    b.eq r_transport
    // Do not retry rejected or ambiguous upstream submissions. Retry routes
    // that are absent, unavailable before submission, or outside policy.
    ldrh w9,[x0,#264]
    cmp w9,#404
    b.eq r_retry
    cmp w9,#413
    b.eq r_retry
    cmp w9,#422
    b.eq r_retry
    cmp w9,#502
    b.eq r_retry
    cmp w9,#503
    b.ne r_answer
r_retry:
    bl m_status
    b r_original
r_transport:
    add x0,x0,#8
    bl m_transport
r_original:
    ldp x0,x1,[sp]
    ldp x2,x8,[sp,#16]
    mov w9,#0
    b r_leave
r_answer:
    mov w9,#1
r_leave:
    ldr x30,[sp,#64]
    add sp,sp,#160
    ret
"""


def apply(data, sym, va, branch, check):
    for pc, (_, result, _, end) in POST.items():
        check(pc, branch(pc, LINKS['r_post']) | 0x80000000)
        check(end - 4, branch(end - 4, LINKS['r_send']) | 0x80000000)
        check(end, 0xF94003E8 | ((result // 8) << 10))
        struct.pack_into('<I', data, pc - 0x4000, branch(pc, va + sym[f'r{pc:x}']))
    for pc, op in [(0x513AF54, 0xA9478BE1), (0x51404D4, 0xF94123E1),
                   (0x51404D8, 0xF94127E2), (0x51481FC, 0x794323E8),
                   (0x513A368, 0x7946D3E8)]:
        check(pc, op)
