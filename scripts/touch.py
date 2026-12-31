"""Prepare the second touch atlas from the same verified inputs as the overlay."""

import hashlib
import json
import re
import subprocess
import tempfile
from pathlib import Path

REVISION = "15701fa9c13923f12662984c32c124327e40e3d3"
MANIFEST_HASH = "2ffecb2297745cad9277151b37642c4a8aebc5941759a3c24eab04eca069b9c2"
SOURCE_HASH = "e6f1ab041c4138d550438214b6f9c84f2235ed5d6f514d059a16ba1196305d63"
FOLDER = "assets/starling/textures/gui/sprites/touch/"
LICENSE = "assets/starling/bedrock-touch-LICENSE.md"
MARKER = FOLDER + ".bedrock"


def manifest(host):
    start = host.rindex(b"{", 0, host.index(REVISION.encode()))
    raw = host[start : host.index(b"\n}\n", start) + 3]
    if hashlib.sha256(raw).hexdigest() != MANIFEST_HASH:
        raise ValueError("Unexpected touch manifest")
    return json.loads(raw)


def glyphs(source, host):
    text = source.read_text(encoding="utf8")
    if hashlib.sha256(text.encode()).hexdigest() != SOURCE_HASH:
        raise ValueError("Expected upstream 0.9.3 bedrock_touch.rs")
    table = text.split("const GLYPHS:")[1].split("];")[0]
    table = re.sub(r"\\\n\s*", "", table)
    pairs = re.findall(r'\(\s*"([a-z_]+)",\s*"([.#\\n]*)",?\s*\)', table)
    result = {k: v.replace("\\n", "\n") for k, v in pairs}
    if len(result) != 26 or any(
        pattern.encode() not in host for pattern in result.values()
    ):
        raise ValueError("Touch glyphs do not match the official APK")
    return result


def sprites(host, overlay, source):
    doc = manifest(host)
    masks = glyphs(source, host)

    def verified(entry):
        # Both upstream revisions use these exact files. Never substitute by name alone.
        path = entry["source"].removeprefix("resource_pack/textures/")
        data = overlay[path.replace("gui/controls/", "controls/")]
        blob = b"blob %d\0" % len(data) + data
        if (
            len(data) != entry["size"]
            or hashlib.sha1(blob).hexdigest() != entry["sha1"]
        ):
            raise ValueError(f"Bad touch input: {path}")
        return data

    result = {LICENSE: verified(doc["license"])}
    with tempfile.TemporaryDirectory() as tmp:
        root = Path(tmp)
        for entry in doc["files"]:
            name = entry["name"] + ".png"
            data = verified(entry)
            if entry["name"] in ("plate", "plate_pressed"):
                (root / name).write_bytes(data)
            else:
                result[FOLDER + name] = data
        rows = [name + "\t" + mask.replace("\n", "/") for name, mask in masks.items()]
        (root / "glyphs.tsv").write_text("\n".join(rows), encoding="ascii")
        subprocess.run(
            [
                "java",
                "-Djava.awt.headless=true",
                Path(__file__).with_name("BuildTouch.java"),
                root,
            ],
            check=True,
        )
        for name in masks:
            for suffix in (".png", "_pressed.png"):
                result[FOLDER + name + suffix] = (root / (name + suffix)).read_bytes()
    if len(result) != 71:
        raise ValueError("Expected 70 touch sprites and their license")
    # Exactly the key checked by bedrock_touch::present, published last.
    result[MARKER] = (doc["revision"] + " " + ",".join(masks)).encode("ascii")
    return result
