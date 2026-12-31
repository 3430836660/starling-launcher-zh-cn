"""Build a separate, source-only Starling 0.9.3 mod. Never edit installed mods."""
import argparse
import hashlib
from pathlib import Path
from zipfile import ZipFile, ZIP_DEFLATED

ORIGINAL = "6b88d08bfa75cd1f20014eea370b66800cf75f605b36aea16ac2c37df916ed78"
BUILD = "e8f7d1528fd3384287110e52b62f770e0bae0df6"
HEADER = "// Modified 2026-12-28 for the Starling 0.9.3 mod API (community compatibility patch).\n"
NOTICE = """
Community fork for Starling 0.9.3, modified 2026-12-28 (GPL-3.0-only).
Based on arismoko/sunrise-ports sophisticatedcore v0.5.4.
Updated movement and attachment codecs in src/everlasting.rs and src/states.rs.
Targeted the manifest to the tested SDK only. Removed the original SDK's stale
uses.json. This source package makes no compatibility claim for other builds.
"""
PATCH = {
    "src/everlasting.rs": [
        ("entity.velocity(&*host)", "entity.delta_movement(&*host)"),
        ("""        entity.set_velocity(host, [vx, (vy + RISE).min(RISE_MAX), vz]);
        entity.add_tag(host, FLOATED_TAG);
    } else if floated {
        entity.set_no_gravity(host, true);
        entity.set_velocity(host, [0.0; 3]);""",
         """        if entity
            .set_delta_movement(host, [vx, (vy + RISE).min(RISE_MAX), vz])
            .is_ok()
        {
            entity.add_tag(host, FLOATED_TAG);
        }
    } else if floated && entity.set_delta_movement(host, [0.0; 3]).is_ok() {
        entity.set_no_gravity(host, true);"""),
    ],
    "src/states.rs": [
        ("encode: |c| Ok(c.clone()),", "encode: |c, _| Ok(Some(c.clone())),"),
        ("decode: |c| Ok(c.clone()),", "decode: |c, _| Ok(c.clone()),"),
    ],
    "sunrise-mod.toml": [
        ('version = "0.5.4"', 'version = "0.5.4+starling.093"'),
        ("ba1f24e4ad41246b558230aa665539dc768b1287", BUILD),
    ],
}


def build(source: Path, dest: Path):
    if hashlib.sha256(source.read_bytes()).hexdigest() != ORIGINAL:
        raise ValueError("Expected the original sophisticatedcore 0.5.4 package")
    with ZipFile(source) as z, ZipFile(dest, "x", compression=ZIP_DEFLATED) as out:
        for entry in z.infolist():
            name = entry.filename
            if name == "uses.json":
                continue  # The new code only targets the exact native.sunrise pin.
            data = z.read(entry)
            if name in PATCH:
                text = data.decode().replace("\r\n", "\n")
                for old, new in PATCH[name]:
                    if text.count(old) != 1:
                        raise ValueError(f"Unexpected {name}: {old}")
                    text = text.replace(old, new)
                data = ((HEADER if name.endswith(".rs") else "") + text).encode()
            elif name == "NOTICE":
                data += NOTICE.encode()
            out.writestr(entry, data)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("original", type=Path)
    parser.add_argument("output", type=Path)
    args = parser.parse_args()
    build(args.original, args.output)
