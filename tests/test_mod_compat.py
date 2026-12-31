"""Run the actual ARM64 adapters with synthetic JNI, host and registry data."""
import os
import struct
import sys
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / "scripts"))
import display
import mod_compat

try:
    import unicorn as uc
    from unicorn import arm64_const as regs
except ImportError:
    uc = None

BASE = 0x100000
SP = 0x190000
PROJECT, VERSION, RESULT = 0x120000, 0x121000, 0x124000
VM, ENV, METHODS, FUNCS = 0x130000, 0x130100, 0x131000, 0x132000
MASK = (1 << 64) - 1


@unittest.skipUnless(uc and os.getenv("STARLING_RUST"), "needs Rust and unicorn")
class Adapter(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.obj, cls.sym = display.compile_ui({})

    def words(self, addr, *values):
        self.cpu.mem_write(addr, struct.pack("<" + "Q" * len(values), *values))

    def word(self, addr):
        return struct.unpack("<Q", self.cpu.mem_read(addr, 8))[0]

    def field(self, addr, data):
        self.words(addr, len(data), self.buffer, len(data))
        self.cpu.mem_write(self.buffer, data)
        self.buffer += len(data) + 8

    def setUp(self):
        self.cpu = cpu = uc.Uc(uc.UC_ARCH_ARM64, uc.UC_MODE_ARM)
        cpu.mem_map(BASE, 0x100000)
        cpu.mem_write(BASE, bytes(self.obj))
        self.buffer = 0x150000
        self.messages = []
        self.choice = 1
        self.words(VM, METHODS)
        self.words(ENV, METHODS)
        for i in range(230):
            self.words(METHODS + 8*i, FUNCS + 4*i)
        self.targets = {BASE+self.sym[k]: k for k in mod_compat.LINKS}
        cpu.hook_add(uc.UC_HOOK_CODE, self.stub)
        cpu.reg_write(regs.UC_ARM64_REG_SP, SP)
        self.field(PROJECT, b"proj")
        self.field(PROJECT+24, b"Test Mod")
        self.words(PROJECT+0x1e0, (1<<63)+1)
        self.words(PROJECT+0x110, VERSION, 4)
        for i in range(4):
            addr = VERSION + i*0x1a8
            self.field(addr, str(4-i).encode())
            self.field(addr+0x90, b"26.3" if i != 2 else b"26.2")
            self.field(addr+0x120, bytes([97+i])*64)
        self.words(SP+16, 1)
        self.words(SP+0x48, 1)
        self.words(SP+0x710, MASK, VERSION)
        for i, val in [(19,RESULT),(20,PROJECT),(21,0x147000),(22,PROJECT),
                       (25,0x147000-16),(26,VERSION)]:
            cpu.reg_write(regs.UC_ARM64_REG_X0+i,val)

    def stub(self, cpu, pc, size, _):
        name = self.targets.get(pc)
        if name is None and not FUNCS <= pc < FUNCS+920:
            return
        reg = lambda n: cpu.reg_read(regs.UC_ARM64_REG_X0+n)
        result = 0
        if name == "try_context33":
            self.words(reg(8), 1, VM, 0x133000)
        elif name == "revoked33":
            result = int(cpu.mem_read(reg(3),1) == b"b")
        elif name == "contains33":
            result = int(cpu.mem_read(self.word(reg(1)+8),1) == b"d")
        elif name == "alloc33":
            result = 0x164000
        elif name:
            self.fail(name)
        else:
            slot = (pc-FUNCS)//4
            if slot == 6:
                self.words(reg(1),ENV)
            elif slot in (31,33,36,113):
                result = 0x134000
            elif slot == 167:
                result = reg(1)
            elif slot == 131:
                text = self.word(reg(3))
                self.messages.append((self.word(reg(3)+8),
                                      bytes(cpu.mem_read(text,512)).split(b'\0')[0]))
                result = self.choice & MASK
            else:
                self.assertIn(slot,(228,19,20))
        cpu.reg_write(regs.UC_ARM64_REG_X0,result)
        cpu.reg_write(regs.UC_ARM64_REG_PC,cpu.reg_read(regs.UC_ARM64_REG_LR))

    def execute(self, route):
        end = BASE+self.sym[route+"_done33"]
        self.cpu.emu_start(BASE+self.sym[route+"33"],end,count=500000)
        self.assertEqual(self.cpu.reg_read(regs.UC_ARM64_REG_PC),end)
        self.assertEqual(self.cpu.reg_read(regs.UC_ARM64_REG_SP),SP)

    def test_catalogs(self):
        for route,out in [("game",RESULT),("launcher",SP+0x710)]:
            self.execute(route)
            self.assertEqual(self.word(out+8),VERSION+3*0x1a8)
            self.assertEqual(self.messages[-1],(0,b"Test Mod\n4 "+b"a"*64+b" 0\n1 "+b"d"*64+b" 1"))

    def test_cancel(self):
        self.choice = -1
        self.execute("game")
        self.assertNotEqual(self.word(RESULT),MASK)
        text = self.cpu.mem_read(self.word(RESULT+8),self.word(RESULT+16))
        self.assertIn("取消",text.decode())

    def test_preserve(self):
        self.choice = -2
        self.execute("game")
        self.assertEqual(self.word(RESULT+8),VERSION)
        self.messages.clear()
        self.words(PROJECT+0x1e0,0)
        self.execute("game")
        self.assertFalse(self.messages)
        self.words(SP+0x710,5)
        self.execute("launcher")
        self.assertFalse(self.messages)
        self.assertEqual(self.word(SP+0x710),5)

    def test_results(self):
        self.words(SP+0x60,0x140000,2)
        self.field(0x140000+24,b"first")
        self.field(0x140000+72+24,b"second")
        self.execute("success")
        self.words(RESULT,1)
        self.execute("failure")
        self.assertEqual(self.messages,[(1,b"first\nsecond\n"),(2,b"first\nsecond\n")])
        self.words(RESULT,0)
        self.execute("failure")
        self.assertEqual(len(self.messages),2)
