"""Use the official 0.9.3 manifest for a local, offline-capable preparation kit."""

import hashlib
import io
import json
import subprocess
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path
from zipfile import ZIP_DEFLATED, ZipFile
import touch

REVISION = "46ba6ea985fb5a92d79a9419198f10dda14c199d"
MANIFEST_SHA256 = "ef7641f7ebd4927ac948cc14f699c65120b3e535ff84ebe7de5fa61770a58d3c"
ROOT = ".local/sunrise-client/26.3/"
PREFIX = ROOT + "assets/minecraft/textures/gui/bedrock/"
KIT = "assets/prepare-kit.zip"


def manifest(host: bytes):
    offset = host.index(REVISION.encode())
    start = host.rindex(b"{", 0, offset)
    doc, length = json.JSONDecoder().raw_decode(
        host[start : start + 32000].decode("utf8", "replace")
    )
    if hashlib.sha256(host[start : start + length]).hexdigest() != MANIFEST_SHA256:
        raise ValueError("Unexpected upstream control manifest")
    return doc["files"]


def matches(entry, data):
    return (
        len(data) == entry["size"]
        and hashlib.sha256(data).hexdigest() == entry["sha256"]
    )


def fetch(entry, cache: Path):
    target = cache / entry["path"]
    if target.is_file() and matches(entry, data := target.read_bytes()):
        return data
    relative = (
        "LICENSE.md"
        if entry["path"] == "LICENSE.md"
        else "resource_pack/textures/" + entry["source"]
    )
    url = f"https://raw.githubusercontent.com/Mojang/bedrock-samples/{REVISION}/{relative}"
    data = subprocess.check_output(
        [
            "curl.exe",
            "--fail",
            "--silent",
            "--show-error",
            "--max-time",
            "25",
            "--retry",
            "2",
            "--max-filesize",
            str(entry["size"]),
            url,
        ]
    )
    if not matches(entry, data):
        raise ValueError(f"Control texture checksum mismatch: {target.name}")
    target.parent.mkdir(parents=True, exist_ok=True)
    target.write_bytes(data)
    return data


def prepare_kit(original, host, cache):
    entries = manifest(host)
    result = io.BytesIO()
    with ZipFile(io.BytesIO(original)) as src, ZipFile(result, "w") as out:
        if json.loads(src.read("research-lock.json"))["minecraft"]["version"] != "26.3":
            raise ValueError("Unexpected game version for the preparation kit")
        if any(name.startswith(ROOT) for name in src.namelist()):
            raise ValueError("Kit already has control textures")
        overlay = {}
        with ThreadPoolExecutor(max_workers=6) as pool:
            for item, data in zip(
                entries, pool.map(lambda e: fetch(e, cache), entries)
            ):
                overlay[item["path"]] = data
        sprites = touch.sprites(host, overlay, cache.parent / "bedrock_touch.rs")
        # Keep the verified files together at the start of the kit, marker last.
        for name, data in overlay.items():
            out.writestr(PREFIX + name, data, compress_type=ZIP_DEFLATED)
        for name, data in sprites.items():
            out.writestr(ROOT + name, data, compress_type=ZIP_DEFLATED)
        for item in src.infolist():
            out.writestr(item, src.read(item))
    return result.getvalue()
