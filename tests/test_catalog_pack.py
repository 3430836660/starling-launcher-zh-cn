import hashlib
import json
import tempfile
import unittest
from pathlib import Path
from zipfile import ZipFile

from scripts.catalog_pack import build, publish_files, ROOT


class CatalogTests(unittest.TestCase):
    def test_v1(self):
        with tempfile.TemporaryDirectory() as folder:
            dest = Path(folder) / "v1.zip"
            build(ROOT / "i18n/catalog.zh-cn.json", dest)
            with ZipFile(dest) as z:
                self.assertEqual(z.namelist(), ["manifest.json", "mods.json"])
                meta = json.loads(z.read("manifest.json"))
                data = z.read("mods.json")
                self.assertEqual(meta["sha256"], hashlib.sha256(data).hexdigest())
                rows = json.loads(data)
                self.assertEqual(meta["count"], len(rows))
                self.assertEqual(len(rows), 161)
                slots = {}
                for entry in rows:
                    slots.setdefault(entry["mod"], entry)
                    self.assertRegex(entry["title"], "[一-鿿]")
                    self.assertRegex(entry["summary"], "[一-鿿]")
                self.assertEqual(len(slots), 156)
                self.assertIn("Villagefolk", slots["villagefolk"]["title"])
                self.assertEqual(slots["ironchest"]["id"], "1s3Kg5b7")

    def test_invalid_source(self):
        with tempfile.TemporaryDirectory() as folder:
            path = Path(folder) / "source.json"
            good = dict(id="0NGqlII7", mod="villagefolk", title="村民百姓", summary="简介")
            for rows in ([], [good, good], [dict(good, mod="../foo")],
                         [dict(good, title="a" * 101)], [dict(good, summary="ab\nc")]):
                path.write_text(json.dumps(rows), encoding="utf8")
                with self.assertRaises(ValueError):
                    build(path, path.with_suffix(".zip"))

    def test_server_files(self):
        with tempfile.TemporaryDirectory() as folder:
            source = ROOT / "i18n/catalog.zh-cn.json"
            for v in (1, 2, 10):
                dest, info = publish_files(source, Path(folder), v, "2026-12-29", "翻译更新")
                remote = json.loads(info.read_text(encoding="utf8"))
                self.assertEqual(info.name, "catalog-version.json")
                self.assertEqual(dest.name, f"Starling-Mods-zh-v{v}.zip")
                with ZipFile(dest) as z:
                    meta = json.loads(z.read("manifest.json"))
                    self.assertEqual(remote["versionCode"], meta["version"])
                    self.assertEqual(remote["versionCode"], v)
                    self.assertEqual(remote["format"], meta["format"])
            for v in (0, -1, 2.1, True, 2147483648):
                with self.assertRaises(ValueError):
                    publish_files(source, Path(folder), v, "", "")
