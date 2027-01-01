"""Starling 0.9.4 ARM64 的界面词表和 Android 字符串资源。"""

import io
import json
import struct
import zipfile
from pathlib import Path

import display
import settings_glyphs
from fonts import relocate_font
from fontTools.ttLib import TTFont

ROOT = Path(__file__).resolve().parents[1]
HOST = "lib/arm64-v8a/libsunrise_mod_host.so"
ANDROID = "lib/arm64-v8a/libsunrise_android.so"
LANGUAGE = 0x1A9EAB2
HOST_LOCALE = (0x1DA01A4, 0x1DA7229)
HOST_ENGLISH = (0x1DA722A, 0x1DB1677)
ANDROID_LOCALE = (0x1A5565, 0x1AB8C2)


def dictionary(name):
    def unique(items):
        result = dict(items)
        if len(result) != len(items):
            raise ValueError(f"{name}: duplicate translation key")
        return result

    data = json.loads(
        (ROOT / "i18n" / f"{name}.json").read_text(encoding="utf8"),
        object_pairs_hook=unique,
    )
    if not all(isinstance(item, str) for item in data.values()):
        raise ValueError(f"{name}: expected string values")
    return data


def update_locale(data, bounds, name, padding=b" "):
    start, end = bounds
    original = json.loads(data[start:end])
    translations = dictionary(name)
    unknown = translations.keys() - original.keys()
    if name == "sunrise":
        # Some 0.9.4 settings have only an English fallback in the upstream APK.
        english = json.loads(data[slice(*HOST_ENGLISH)])
        unknown -= english.keys()
        for key, value in translations.items():
            if key in english and english[key].count("%s") != value.count("%s"):
                raise ValueError(f"{name}: mismatched placeholders for {key}")
    if name == "platform":
        unknown -= {"Back", "Catalog", "Open Folder", "starling.restart.native_mods"}
    if unknown:
        raise ValueError(f"{name}: unknown keys {unknown}")
    original.update(translations)
    compact = json.dumps(original, ensure_ascii=False, separators=(",", ":")).encode()
    if len(compact) > end - start:
        raise ValueError(
            f"{name}: locale too large by {len(compact) - (end - start)} bytes"
        )
    data[start:end] = compact.ljust(end - start, padding)
    return original


def libraries(apk, font_path):
    font = font_path.read_bytes()
    strings = dictionary("launcher")
    with TTFont(io.BytesIO(font)) as face:
        cmap = face.getBestCmap()
        missing = {
            c
            for text in strings.values()
            for c in text
            if ord(c) > 127 and ord(c) not in cmap
        }
    if missing:
        raise ValueError(f"Missing glyphs: {sorted(missing)}")
    host = relocate_font(bytearray(apk.read(HOST)), font)
    platform = bytearray(apk.read(ANDROID))
    game = update_locale(host, HOST_LOCALE, "sunrise")
    android = update_locale(platform, ANDROID_LOCALE, "platform", b"\n")
    if host[LANGUAGE : LANGUAGE + 5] != b"en_us":
        raise ValueError("Unexpected default language")
    host[LANGUAGE : LANGUAGE + 5] = b"zh_cn"
    display.apply(host, strings, settings_glyphs.characters(game, android))
    return {HOST: host, ANDROID: platform}


def lowbudget(data):
    """保留原有资源包，仅更新内嵌语言文件。"""
    dest = io.BytesIO()
    lang = "assets/minecraft/lang/en_us.json"
    with zipfile.ZipFile(io.BytesIO(data)) as src, zipfile.ZipFile(dest, "w") as out:
        if lang not in src.namelist():
            raise ValueError("Missing lowbudget language file")
        for item in src.infolist():
            content = src.read(item)
            if item.filename == lang:
                content = json.dumps(
                    dictionary("lowbudget"), ensure_ascii=False, indent=2
                ).encode()
            out.writestr(item, content)
    return dest.getvalue()


def android_strings(raw):
    """更新无样式 UTF-8 字符串池，保留原索引和后续资源表。"""
    data = bytearray(raw)
    pool = 12
    kind, header, size, count, styles, flags, start = struct.unpack_from(
        "<HH5I", data, pool
    )
    if (kind, header, count, styles, flags) != (1, 28, 31, 0, 256):
        raise ValueError("Unexpected resources.arsc layout")
    translations = dictionary("android")
    extra = bytearray()
    for i in range(count):
        pos = pool + header + 4 * i
        offset = struct.unpack_from("<I", data, pos)[0]
        entry = pool + start + offset
        length = data[entry + 1]
        if length >= 128 or data[entry] >= 128:
            raise ValueError("Unexpected long resource")
        en = data[entry + 2 : entry + 2 + length].decode()
        if en not in translations:
            continue
        zh = translations[en]
        encoded = zh.encode()
        units = len(zh.encode("utf-16-le")) // 2
        if max(units, len(encoded)) >= 128:
            raise ValueError(f"Resource too long: {en}")
        struct.pack_into("<I", data, pos, size - start + len(extra))
        extra.extend(bytes((units, len(encoded))) + encoded + b"\0")
    extra.extend(bytes(-len(extra) % 4))
    data[pool + size : pool + size] = extra
    struct.pack_into("<I", data, pool + 4, size + len(extra))
    struct.pack_into("<I", data, 4, len(data))
    return data
