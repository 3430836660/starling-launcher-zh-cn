"""Narrow 0.9.4 arm64 adapter for paired ureq get/call operations.

The host owns the agent, request and result slots. A miss goes back to the
original get + call sequence with the same URL, proxy and host validation.
"""
import struct
import relay

# pc: (resolver kind, stack result offset, original instructions after Agent.get)
SITES = {
    0x51481D8: (7, 0x88, [0x910223E8, 0x9108C3E0]),  # answer_in, only fixed v2 tag
    0x513A210: (8, 0x260, [0x910983E8, 0x910DE3E0]),  # wait_in_store

    0x6248024: (1, 0x380, [0x910E03E8, 0x9112C3E0]),  # launcher signed index
    0x583E778: (1, 0x380, [0x910E03E8, 0x911303E0]),  # in-game signed index
    0x6246428: (2, 0x140, [0x910503E8, 0xD102C3A0]),  # ratings
    0x583B94C: (2, 0x140, [0x910503E8, 0xD102C3A0]),
    0x62B9B00: (3, 0x120, [0x910483E8, 0x9108E3E0]),  # own_index
    0x6365BDC: (4, 0x130, [0x9104C3E8, 0x910903E0]),  # .smod
    0x57A9720: (4, 0x130, [0x9104C3E8, 0x910903E0]),
    0x51381B8: (5, 0x220, []),  # fetch_library, including resumptions
    0x5136A94: (6, 0, [0x910003E8, 0x910443E0, 0x910003F4]),  # github_text
}
LINKS = {
    **relay.LINKS,
    "m_get": 0x985CF80, "m_call": 0x985D050,
    "m_set": 0x985D040,
    # The same drop glue as ratings().ok() for Status and Transport respectively.
    "m_status": 0x61F7580, "m_transport": 0x61F7340,
}
ASM = "\n.text\n" + relay.ASM
for pc, (kind, result, ops) in SITES.items():
    label = f"m{pc:x}"
    LINKS[label + "_next"] = pc + 4
    LINKS[label + "_ok"] = 0x5138294 if kind == 5 else pc + 8 + 4 * len(ops)
    retry = ""
    if kind == 4:
        # Preserve the original mirror on success. Only a miss tries the new
        # signed-catalog source archive service before the stock GitHub URL.
        retry = f"""
    cbnz w9,{label}_ok_local
    mov x11,xzr
    add x9,sp,#{result}
    mov w10,wzr
    bl m_try
{label}_ok_local:"""
    if kind == 5:
        retry = f"""
    cbnz w9,{label}_ok_local
    ldr x11,[sp,#0x78]
    add x9,sp,#{result}
    mov w10,#10
    bl m_try
{label}_ok_local:"""
    # Only fetch_library has an offset. Keep the original file and response handling.
    ASM += f"""
.global {label}
{label}:
    {"ldr x11,[sp,#0x78]" if kind == 5 else "mov x11,xzr"}
    add x9,sp,#{result}
    mov w10,#{kind}
    bl m_try{retry}
    cbz w9,{label}_original
    {"mov x20,sp" if kind == 6 else ""}
    b {label}_ok
{label}_original:
    bl m_get
    b {label}_next
"""

ASM += """
m_range_key:
    .ascii "Range"
    .balign 4
m_try:
    sub sp,sp,#256
    str w10,[sp,#136]
    str x11,[sp,#128]
    stp x0,x1,[sp]
    stp x2,x8,[sp,#16]
    stp x9,x30,[sp,#32]
    mov x0,x1
    mov x1,x2
    add x2,sp,#48
    mov w3,w10
    bl mirror_url
    cbz x0,m_miss
    mov x2,x0
    add x1,sp,#48
    ldr x0,[sp]
    ldr x8,[sp,#24]
    bl m_get
    ldr x0,[sp,#128]
    cbz x0,m_full
    // Agent.get owns the URL now. Reuse scratch for bytes=N- and move
    // the request through the same Request.set as the stock resume path.
    add x1,sp,#48
    bl mirror_range
    mov x4,x0
    add x3,sp,#48
    mov w2,#5
    adr x1,m_range_key
    ldr x0,[sp,#24]
    add x8,sp,#144
    bl m_set
    add x0,sp,#144
    ldr x8,[sp,#32]
    b m_send
m_full:
    ldp x0,x8,[sp,#24]
m_send:
    bl m_call
    ldr x0,[sp,#32]
    ldr x8,[x0]
    cmn x8,#2
    b.eq m_ok
    cmn x8,#1
    b.eq m_err
    // Relay 410 uniquely denotes a confirmed absent job file. Let Starling
    // try .failed.json or keep waiting. A missing relay itself still falls back.
    ldr w10,[sp,#136]
    cmp w10,#7
    b.ne m_status_drop
    ldrh w10,[x0,#264]
    cmp w10,#410
    b.ne m_status_drop
    mov w10,#404
    strh w10,[x0,#264]
    b m_ok
m_status_drop:
    bl m_status
    b m_miss
m_err:
    add x0,x0,#8
    bl m_transport
m_miss:
    ldp x0,x1,[sp]
    ldp x2,x8,[sp,#16]
    ldr x30,[sp,#40]
    add sp,sp,#256
    mov w9,#0
    ret
m_ok:
    ldr x30,[sp,#40]
    add sp,sp,#256
    mov w9,#1
    ret
""" + "".join(f".global {name}\n{name}:\n    nop\n" for name in LINKS)


def apply(data, obj, sym, va, branch):
    def check(pc, op):
        if struct.unpack_from("<I", data, pc - 0x4000)[0] != op:
            raise ValueError(f"Unexpected mirror call site at {pc:#x}")

    for pc, op in {
        0x5138280: 0x910883E8,
        0x51381BC: 0xF9403FE8, 0x51381C0: 0xB4000548,
        0x5138234: branch(0x5138234, LINKS['m_set']) | 0x80000000,
        0x4E7586C: branch(0x4E7586C, 0x98B40C0) | 0x80000000,
        0x5138290: branch(0x5138290, LINKS['m_call']) | 0x80000000,
        0x5138294: 0xF94113E8, 0x61F7340: 0xA9BD7BFD, 0x61F7580: 0xA9BD7BFD,
    }.items():
        check(pc, op)
    relay.apply(data, sym, va, branch, check)
    for name, target in LINKS.items():
        offset = sym[name]
        assert struct.unpack_from("<I", obj, offset)[0] == 0xD503201F
        struct.pack_into("<I", obj, offset, branch(va + offset, target))
    for pc, (kind, _, ops) in SITES.items():
        check(pc, branch(pc, LINKS["m_get"]) | 0x80000000)
        for i, op in enumerate(ops, start=1):
            check(pc + 4 * i, op)
        if kind != 5:
            call = pc + 4 + 4 * len(ops)
            check(call, branch(call, LINKS["m_call"]) | 0x80000000)
        struct.pack_into("<I", data, pc - 0x4000, branch(pc, va + sym[f"m{pc:x}"]))
