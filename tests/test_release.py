"""词表测试不依赖 Android 环境。如已构建，同时校验 APK 内容。"""

import io
import json
import os
import re
import struct
import sys
import unittest
from pathlib import Path
from zipfile import ZipFile

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / "scripts"))
import display
import mod_compat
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
        checker = (ROOT / "android/UpdateChecker.java").read_text(encoding="utf8")
        version = re.search(r"LOCAL_VERSION\s*=\s*(\d+);", checker).group(1)
        out = Path(os.environ.get("STARLING_OUTPUT", ROOT / "dist"))
        files = list(out.glob(f"Starling-0.9.3-zh-v{version}*.apk"))
        if not files:
            self.skipTest("Run scripts/build.py to check the APK")
        for file in files:
            with ZipFile(file) as apk:
                self.assertIsNone(apk.testzip())
                dex = apk.read("classes.dex")
                self.assertIn(b"https://tailamods.cn/starling/version.json", dex)
                self.assertIn(b"https://tailamods.cn/starling/catalog-version.json", dex)
                self.assertIn(b"https://pd.qq.com/s/ggff4k4xun?b=9", dex)
                self.assertIn(b"CatalogUpdate;", dex)
                for name in (b"UpdateChecker", b"LocalJava", b"LangFixer",
                             b"ModCompat;", b"ModPolicy;", b"dispatch",
                             b"CatalogPack;", b"starling-catalog-zh-v1", b"catalog-zh.zip"):
                    self.assertIn(name, dex)
                self.assertEqual(apk.read("assets/mod-builds.txt"),
                                 (ROOT / "android/store-093.txt").read_bytes())
                host = apk.read(resources.HOST)
                # Resolve each ARM64 branch from the packaged host, including
                # the return addresses and calls to the original validation code.
                header = struct.unpack_from("<IIQQQQQQ", host, 64 + 9*56)
                delta = header[3] - header[2]
                targets = []
                for pc, (_, name) in mod_compat.SITES.items():
                    op = struct.unpack_from("<I", host, pc - 0x4000)[0]
                    self.assertEqual(op >> 26, 5)
                    entry = pc + (op & 0x3ffffff)*4
                    self.assertTrue(header[3] <= entry < header[3]+header[5])
                    targets.append(entry)
                self.assertEqual({row[3] for row in mod_compat.CARDS}, {0, 1, 2, 3, 6, 8})
                self.assertEqual(mod_compat.SITES[0x5E8A484][1], "modal_description")
                self.assertEqual(len(set(targets)), 5 + len(mod_compat.CARDS))
                for dest in mod_compat.LINKS.values():
                    # Find the correct reverse branch in the linked code.
                    self.assertTrue(any(
                        struct.unpack_from("<I", host, src-delta)[0] == display.branch(src, dest)
                        for src in range(targets[0], targets[0]+512, 4)
                    ))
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
