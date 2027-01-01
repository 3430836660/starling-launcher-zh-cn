"""Create the data-only ZIP accepted by CatalogPack on Android."""
import argparse
import hashlib
import json
import re
import unicodedata
from pathlib import Path
from zipfile import ZIP_DEFLATED, ZipFile, ZipInfo

ROOT = Path(__file__).resolve().parents[1]


def attach_details(rows, path):
    details = json.loads(path.read_text(encoding="utf8"))
    missing = {row["id"] for row in rows} - details.keys()
    if missing:
        raise ValueError(("missing description", sorted(missing)))
    for row in rows:
        detail = details[row["id"]]
        if not isinstance(detail, str):
            raise ValueError(("description", row["id"]))
        body = detail.strip()
        if not body or len(body.encode("utf8")) > 24576 or any(
                c != "\n" and (unicodedata.category(c) in ("Cc", "Cf", "Cs") or c == "�")
                for c in body):
            raise ValueError(("description", row["id"]))
        row["description"] = body


def build(source, dest, version=1, date="2026-12-29", resources=None):
    if type(version) is not int or not 1 <= version <= 2147483647:
        raise ValueError("Expected a positive 32-bit catalog version")
    rows = json.loads(source.read_text(encoding="utf-8"))
    if version >= 3:
        attach_details(rows, source.parent / "mod-details.zh-cn.json")
    if version >= 4 and resources is None:
        resources = source.parent / "resources.zh-cn.json"
    if resources is not None:
        if version < 2:
            raise ValueError("Resource packs require catalog version 2 or later")
        packs = json.loads(resources.read_text(encoding="utf-8"))
        if version >= 4:
            attach_details(packs, resources.parent / "resource-details.zh-cn.json")
        for pack in packs:
            # Original v35 expects an ASCII lowercase mod field on every row.
            # Encode the case-sensitive project ID losslessly for old readers.
            # The resource-aware build keys these rows by the actual project ID.
            alias = "resourcepack_" + pack["id"].encode("ascii").hex()
            rows.append(dict(pack, kind="resourcepack", mod=alias))
    ids = set()
    if not 1 <= len(rows) <= 5000:
        raise ValueError("Invalid number of projects")
    for row in rows:
        key = row["id"]
        if not re.fullmatch("[A-Za-z0-9]{8}", key) or key in ids:
            raise ValueError(key)
        if not re.fullmatch("[a-z0-9_]{1,64}", row["mod"]):
            raise ValueError(row["mod"])
        ids.add(key)
        for field, limit in (("title", 100), ("summary", 160)):
            value = row[field]
            if (not value.strip() or len(value.encode("utf-16le")) > limit * 2
                    or any(unicodedata.category(c) in ("Cc", "Cf") or c == "�" for c in value)):
                raise ValueError((key, field))
    data = json.dumps(rows, ensure_ascii=False, separators=(",", ":")).encode()
    if len(data) > 2 * 1024 * 1024:
        raise ValueError("Translation data too large")
    manifest = dict(format="starling-catalog-zh-v1", version=version, count=len(ids),
                    sha256=hashlib.sha256(data).hexdigest(), catalogDate=date)
    dest.parent.mkdir(exist_ok=True, parents=True)
    with ZipFile(dest, "w") as archive:
        archive.writestr(ZipInfo("manifest.json"), json.dumps(manifest), ZIP_DEFLATED)
        archive.writestr(ZipInfo("mods.json"), data, ZIP_DEFLATED)
    return manifest


def publish_files(source, folder, version, date, note, resources=None):
    """Generate both files from a single version. Post the ZIP in QQ before uploading metadata."""
    if not isinstance(note, str) or len(note.encode("utf-16le")) > 1200:
        raise ValueError("Release notes exceed 600 characters")
    dest = folder / f"Starling-Mods-zh-v{version}.zip"
    manifest = build(source, dest, version=version, date=date, resources=resources)
    remote = dict(format=manifest["format"], versionCode=manifest["version"], note=note)
    info = folder / "catalog-version.json"
    info.write_text(json.dumps(remote, ensure_ascii=False, indent=2) + "\n", encoding="utf8")
    return dest, info


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description="生成翻译包 ZIP 和服务器版本文件")
    parser.add_argument("--version", type=int, default=1)
    parser.add_argument("--date", default="2026-12-29")
    parser.add_argument("--note", default="下载列表中文名称与简介。")
    parser.add_argument("--out", type=Path, default=ROOT / "dist")
    parser.add_argument("--resources", type=Path, help="Modrinth 资源包译表")
    args = parser.parse_args()
    resources = args.resources
    if resources is None and args.version >= 2:
        resources = ROOT / "i18n/resources.zh-cn.json"
    for path in publish_files(ROOT / "i18n/catalog.zh-cn.json", args.out, args.version,
                              args.date, args.note, resources):
        print(path)
