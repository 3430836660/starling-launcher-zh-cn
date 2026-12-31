"""Run ARM64 build-dialog translations without booting Android (requires unicorn)."""

import os
import sys
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / "scripts"))
import display
import resources

try:
    import unicorn as uc
    from unicorn import arm64_const as regs
except ImportError:
    uc = None


@unittest.skipUnless(uc and os.getenv("STARLING_RUST"), "needs Rust and unicorn")
class BuildDialogTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        obj, cls.symbols = display.compile_ui(resources.dictionary("launcher"))
        cls.cpu = uc.Uc(uc.UC_ARCH_ARM64, uc.UC_MODE_ARM)
        cls.cpu.mem_map(0x100000, 0x60000)
        cls.cpu.mem_write(0x100000, bytes(obj))

    def apply(self, text, name="translate_build"):
        cpu = self.cpu
        data = text.encode()
        cpu.mem_write(0x130000, data)
        cpu.mem_write(0x140200, b"guard")
        for reg, val in [
            (regs.UC_ARM64_REG_X0, 0x130000),
            (regs.UC_ARM64_REG_X1, len(data)),
            (regs.UC_ARM64_REG_X2, 0x140000),
            (regs.UC_ARM64_REG_SP, 0x15F000),
            (regs.UC_ARM64_REG_LR, 0x15FF00),
        ]:
            cpu.reg_write(reg, val)
        cpu.emu_start(0x100000 + self.symbols[name], 0x15FF00, count=2000000)
        self.assertEqual(cpu.reg_read(regs.UC_ARM64_REG_PC), 0x15FF00)
        self.assertEqual(cpu.mem_read(0x140200, 5), b"guard")
        return cpu.mem_read(
            cpu.reg_read(regs.UC_ARM64_REG_X0), cpu.reg_read(regs.UC_ARM64_REG_X1)
        ).decode()

    def test_status(self):
        base = "It plays from the next start. If it closes before it shows, Starling starts without it the time after."
        partial = self.apply(
            base
            + " Left out, as they didn't compile (the others play without them): sophisticatedcore: error[E0599]: no method named velocity"
        )
        self.assertIn("仅部分模组可用", partial)
        self.assertIn("sophisticatedcore", partial)
        self.assertIn("不代表所有模组都已编译", self.apply(base))
        self.assertNotIn("完成", self.apply("Your native mods are ready", "translate"))
        self.assertIn(
            "接口",
            self.apply("sophisticatedcore: error[E0599]: no method named velocity"),
        )
        self.assertIn(
            "回调",
            self.apply(
                "example: error[E0593]: closure is expected to take 2 arguments"
            ),
        )
        self.assertEqual("未识别的消息", self.apply("未识别的消息"))
        self.assertIn("编译", self.apply("Compile abc?", "translate"))
        self.assertIn("abc", self.apply("Compile abc?", "translate"))
        self.assertIn("模组", self.apply("Native mods", "translate"))
        self.assertIn("01:25", self.apply("Compiling: 01:25", "translate"))
        self.assertIn("完整", self.apply("完整的模组名", "translate"))
        self.assertIn(
            "第三方",
            self.apply(
                "This build came from build.example, not from Starling's server."
            ),
        )
        self.assertIn(
            "服务器",
            self.apply("A native mod runs with the game's full access: custom GitHub"),
        )
        self.assertIn("abc", self.apply("abc: error[E0593]:" + "很长" * 900))

    def test_sophisticatedcore_report(self):
        report = "sophisticatedcore: " + " ".join(
            ["error[E0599]: no method named velocity found for struct EntityRef"]
            + ["error[E0599]: no method named set_velocity found for struct EntityRef"] * 2
            + ["error[E0593]: closure is expected to take 2 arguments, but it takes 1 argument"] * 2
            + ["error: could not compile smod-sophisticatedcore due to 5 previous errors"]
        )
        result = self.apply(report)
        for fragment in ["sophisticatedcore", "E0599", "E0593", "失败", "适配版"]:
            self.assertIn(fragment, result)
        self.assertNotIn("完成", result)
        self.assertIn("较慢", self.apply("Use GitHub (slower)", "translate"))

    def test_partial_is_not_success(self):
        result = self.apply(
            "It plays from the next start. Left out, as they didn't compile "
            "(the others play without them): first: error[E0593]; second: error[E0599]"
        )
        for fragment in ["仅部分模组可用", "first", "second"]:
            self.assertIn(fragment, result)
        self.assertNotIn("完成", result)
        self.assertIn("本次已停用", self.apply(
            "Your native mods didn't open, so this start went without them (bad library)"
        ))
