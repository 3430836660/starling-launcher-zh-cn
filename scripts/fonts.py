# -*- coding: utf-8 -*-
"""Place the full UI font in a new read-only segment of the 0.9.3 ARM64 library.

The offsets below are tied to the official 0.9.3 library. Every original
instruction and font address is validated before any changes are made.
"""

import struct

LOAD_ALIGN = 0x4000
FONT_ADDRESSES = (
    0x171EB78,
    0x173D7D8,
    0x175CA84,
    0x177BE04,
    0x183794D,
    0x18565B9,
    0x1875865,
    0x1894BE5,
)
POINTERS = (
    (0x34841BC, 8),
    (0x34841C8, 8),
    (0x34841E0, 8),
    (0x34841F0, 8),
    (0x5F9AB34, 0),
    (0x5F9ABA0, 0),
    (0x5F9AC0C, 0),
    (0x5F9AC7C, 0),
)


def align(value, alignment=LOAD_ALIGN):
    return (value + alignment - 1) & -alignment


def adrp(pc, address, register):
    delta = ((address & ~4095) - (pc & ~4095)) >> 12
    if not -(1 << 20) <= delta < (1 << 20):
        raise ValueError("Font segment is outside the ADRP range")
    imm = delta & 0x1FFFFF
    return 0x90000000 | ((imm & 3) << 29) | (((imm >> 2) & 0x7FFFF) << 5) | register


def add_address(address, register):
    return 0x91000000 | ((address & 4095) << 10) | (register << 5) | register


def mov_low(value, reg):
    return 0x52800000 | ((value & 0xFFFF) << 5) | reg


def mov_high(value, reg):
    return 0x72A00000 | (((value >> 16) & 0xFFFF) << 5) | reg


def relocate_font(data, font):
    if data[:6] != b"\x7fELF\x02\x01" or struct.unpack_from("<H", data, 18)[0] != 183:
        raise RuntimeError("Expected a little-endian AArch64 ELF")
    phoff = struct.unpack_from("<Q", data, 32)[0]
    phsize, phnum = struct.unpack_from("<HH", data, 54)
    if phsize != 56 or phnum != 10:
        raise RuntimeError("Unexpected program header layout")
    headers = [
        struct.unpack_from("<IIQQQQQQ", data, phoff + i * phsize) for i in range(phnum)
    ]
    if headers[-1][0] != 4 or [h[0] for h in headers].count(1) != 4:
        raise RuntimeError("Unexpected ELF load segments")
    import hashlib

    expected = "3ef4aac055527112b824e6dca9385d7ff2aab4be331e929eac5aa7b99bf1edc6"
    if hashlib.sha256(data).hexdigest() != expected:
        raise RuntimeError(
            "The official 0.9.3 native library does not match the verified release"
        )

    def file_offset(va):
        for typ, flags, off, vaddr, _, filesz, _, _ in headers:
            if typ == 1 and vaddr <= va < vaddr + filesz:
                return off + va - vaddr
        raise RuntimeError("Address is outside the original load segments")

    def replace(va, expected, new):
        off = file_offset(va)
        current = struct.unpack_from("<I", data, off)[0]
        if current != expected:
            raise RuntimeError(
                f"Unexpected instruction at {va:#x}: {current:#x} != {expected:#x}"
            )
        struct.pack_into("<I", data, off, new)

    file_start = align(len(data))
    virtual_start = align(max(h[3] + h[6] for h in headers if h[0] == 1))
    for (pc, reg), old_address in zip(POINTERS, FONT_ADDRESSES):
        replace(pc, adrp(pc, old_address, reg), adrp(pc, virtual_start, reg))
        replace(pc + 4, add_address(old_address, reg), add_address(virtual_start, reg))

    old_lengths = (0x1EC60, 0x1F2AC, 0x1F380, 0x24424)
    new_length = len(font)
    replace(0x3484184, mov_low(old_lengths[0], 9), mov_low(new_length, 9))
    replace(0x34841B0, mov_high(old_lengths[0], 9), mov_high(new_length, 9))
    replace(
        0x34841D0,
        0x91000000 | (0x64C << 10) | (9 << 5) | 10,
        0x91000000 | (9 << 5) | 10,
    )
    replace(
        0x34841D4, 0x91000000 | (0x720 << 10) | (9 << 5) | 9, 0x91000000 | (9 << 5) | 9
    )
    replace(0x34841EC, mov_low(old_lengths[3], 9), mov_low(new_length, 9))
    replace(0x34841F8, mov_high(old_lengths[3], 9), mov_high(new_length, 9))
    for low, high, length in (
        (0x5F9AB28, 0x5F9AB40, old_lengths[0]),
        (0x5F9AB9C, 0x5F9ABAC, old_lengths[1]),
        (0x5F9AC08, 0x5F9AC18, old_lengths[2]),
        (0x5F9AC78, 0x5F9AC88, old_lengths[3]),
    ):
        replace(low, mov_low(length, 1), mov_low(new_length, 1))
        replace(high, mov_high(length, 1), mov_high(new_length, 1))

    # Reuse the optional NOTE header for the new read-only mapping. Existing
    # load segments, section headers and all other program headers stay intact.
    struct.pack_into(
        "<IIQQQQQQ",
        data,
        phoff + (phnum - 1) * phsize,
        1,
        4,
        file_start,
        virtual_start,
        virtual_start,
        new_length,
        new_length,
        LOAD_ALIGN,
    )
    data.extend(b"\0" * (file_start - len(data)))
    data.extend(font)
    return data
