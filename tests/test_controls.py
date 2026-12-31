"""Regression checks against the official 0.9.3 preparation inputs."""

import io
import json
import sys
import unittest
from pathlib import Path
from zipfile import ZipFile

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / "scripts"))
import controls
import resources
import touch


class ControlTests(unittest.TestCase):
    def test_preparation_overlay(self):
        outputs = list((ROOT / "dist").glob("Starling-0.9.3-zh-v33*.apk"))
        if not outputs:
            self.skipTest("Build v33 first")
        with ZipFile(ROOT / "inputs/starling-0.9.3-arm64-v8a.apk") as official:
            host = official.read(resources.HOST)
            entries = controls.manifest(host)
            original = official.read(controls.KIT)
        self.assertEqual(len(entries), 60)
        self.assertEqual(len({x["path"] for x in entries}), 60)
        for file in outputs:
            with self.subTest(file=file), ZipFile(file) as apk:
                self.assertIn(b"ControlTextures", apk.read("classes.dex"))
                self.assertIn(b"ControlPreparation", apk.read("classes.dex"))
                self.assertEqual(controls.manifest(apk.read(resources.HOST)), entries)
                with (
                    ZipFile(io.BytesIO(original)) as src,
                    ZipFile(io.BytesIO(apk.read(controls.KIT))) as kit,
                ):
                    version = json.loads(src.read("research-lock.json"))["minecraft"][
                        "version"
                    ]
                    prefix = f".local/sunrise-client/{version}/assets/minecraft/textures/gui/bedrock/"
                    expected = [prefix + item["path"] for item in entries]
                    stage = f".local/sunrise-client/{version}/"
                    overlays = {
                        item["path"]: kit.read(prefix + item["path"])
                        for item in entries
                    }
                    sprites = touch.sprites(
                        host, overlays, ROOT / "inputs/bedrock_touch.rs"
                    )
                    names = [stage + name for name in sprites]
                    self.assertEqual(kit.namelist(), expected + names + src.namelist())
                    self.assertEqual(names[-1], stage + touch.MARKER)
                    self.assertEqual(sum(n.endswith(".png") for n in names), 70)
                    self.assertIn(stage + touch.FOLDER + "pause_pressed.png", names)
                    for name, data in sprites.items():
                        self.assertEqual(kit.read(stage + name), data, name)
                    # The preparation publishes the entire version folder by rename.
                    # Both native downloaders should see complete local inputs immediately.
                    active = {
                        n[len(stage) :]: kit.read(n)
                        for n in kit.namelist()
                        if n.startswith(stage)
                    }
                    glyphs = touch.glyphs(ROOT / "inputs/bedrock_touch.rs", host)
                    marker = touch.REVISION + " " + ",".join(glyphs)
                    self.assertEqual(active[touch.MARKER], marker.encode("ascii"))
                    self.assertEqual(len(active), 132)
                    self.assertIn(prefix + "ui/more-dots.png", expected)
                    self.assertIn(prefix + "LICENSE.md", expected)
                    for item, name in zip(entries, expected):
                        self.assertTrue(controls.matches(item, kit.read(name)), name)
                    for name in src.namelist():
                        self.assertEqual(kit.read(name), src.read(name), name)
                    slider = next(
                        e
                        for e in entries
                        if e["path"] == "ui/slider_button_default.png"
                    )
                    self.assertFalse(controls.matches(slider, bytes(slider["size"])))
                    self.assertFalse(controls.matches(slider, b""))


if __name__ == "__main__":
    unittest.main()
