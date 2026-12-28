"""词表测试不依赖 Android 环境。如已构建，同时校验 APK 内容。"""

import io
import json
import struct
import sys
import unittest
from pathlib import Path
from zipfile import ZipFile

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / "scripts"))
import display
import resources


class TranslationTests(unittest.TestCase):
    def test_labels(self):
        labels = resources.dictionary("launcher")
        for key, text in {
            "Mods": "模组",
            "Skins": "皮肤",
            "Go fishing": "去钓鱼",
        }.items():
            self.assertEqual(labels[key], text)
        for name in ("android", "platform", "lowbudget", "sunrise", "launcher"):
            for value in resources.dictionary(name).values():
                self.assertNotIn("\ufffd", value)

    def test_lookup_table(self):
        pairs = resources.dictionary("launcher")
        data = display.table(pairs)
        self.assertEqual(struct.unpack_from("<I", data)[0], len(pairs))
        for i, (en, zh) in enumerate(sorted(pairs.items())):
            x, n, y, m = struct.unpack_from("<4I", data, 4 + i * 16)
            self.assertEqual(data[x : x + n].decode(), en)
            self.assertEqual(data[y : y + m].decode(), zh)

    def test_built_apk(self):
        files = list((ROOT / "dist").glob("Starling-*.apk"))
        if not files:
            self.skipTest("Run scripts/build.py to check the APK")
        for file in files:
            with ZipFile(file) as apk:
                self.assertIsNone(apk.testzip())
                dex = apk.read("classes.dex")
                self.assertIn(b"https://tailamods.cn/starling/version.json", dex)
                for name in (b"UpdateChecker", b"LocalJava", b"LangFixer"):
                    self.assertIn(name, dex)
                host = apk.read(resources.HOST)
                self.assertEqual(
                    host[resources.LANGUAGE : resources.LANGUAGE + 5], b"zh_cn"
                )
                start, end = resources.ANDROID_LOCALE
                table = json.loads(apk.read(resources.ANDROID)[start:end])
                self.assertEqual(table, resources.dictionary("platform"))
                with ZipFile(io.BytesIO(apk.read("assets/jre25-arm64.zip"))) as jre:
                    self.assertEqual(len(jre.namelist()), 291)
                    self.assertIsNone(jre.testzip())


if __name__ == "__main__":
    unittest.main()
