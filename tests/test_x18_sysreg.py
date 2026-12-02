"""Run the NSO rewriter on synthetic TLS accesses involving guest x18."""

import os
from pathlib import Path
import struct
import subprocess
import sys
import tempfile
import unittest

from capstone import CS_ARCH_ARM64, CS_MODE_ARM, Cs

from test_provisional_patch_warning import fixture_nso, REPO


def rewrite_fixture(root, target):
    source = root / 'main.nso'
    fixture_nso(source)
    image = bytearray(source.read_bytes())
    struct.pack_into('<8I', image, 0x110,
                     0xD53BD052, 0xD65F03C0,  # mrs x18, tpidr_el0; ret
                     0xD53BD072, 0xD65F03C0,  # mrs x18, tpidrro_el0; ret
                     0xD51BD052, 0xD65F03C0,  # msr tpidr_el0, x18; ret
                     0xD53BD040, 0xD65F03C0)  # mrs x0, tpidr_el0; ret
    source.write_bytes(image)
    out = root / target
    env = dict(os.environ, DM_TARGET=target)
    env.pop('DM_PATCHES_EXTRA', None)
    subprocess.run([sys.executable, REPO / 'dm/tools/patch_nso.py', source, out, 'main'],
                   env=env, check=True, stdout=subprocess.DEVNULL)
    return out


class X18SystemRegisters(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        temp = tempfile.TemporaryDirectory()
        cls.addClassCleanup(temp.cleanup)
        cls.disassembler = Cs(CS_ARCH_ARM64, CS_MODE_ARM)
        cls.disassembler.detail = True
        cls.outputs = {target: (rewrite_fixture(Path(temp.name), target) / 'main.patched.bin').read_bytes()
                       for target in ('android', 'apple')}

    def stub(self, target, site):
        image = self.outputs[target]
        branch, = self.disassembler.disasm(image[site:site + 4], site)
        self.assertEqual(branch.mnemonic, 'b')
        start = branch.operands[0].imm
        code = []
        for ins in self.disassembler.disasm(image[start:], start):
            if ins.mnemonic == 'b':
                self.assertEqual(ins.operands[0].imm, site + 4)
                return code
            code.append(ins)
        self.fail(f'No return branch for {target} site {site:#x}')

    def test_guest_x18_moves_between_slots(self):
        for target in self.outputs:
            for site, offsets in ((0x10, [8, 0]), (0x18, [16, 0]), (0x20, [0, 8])):
                with self.subTest(target=target, site=hex(site)):
                    code = self.stub(target, site)
                    for ins in code:
                        self.assertNotRegex(ins.op_str, r'\b[wx]18\b')
                    key_loads = [ins.operands[1].mem.disp for ins in code
                                 if ins.mnemonic == 'ldr' and ins.reg_name(ins.operands[0].reg) == 'x17']
                    self.assertEqual(key_loads, offsets)
                    self.assertEqual([ins.op_str for ins in code if ins.mnemonic == 'str'], ['x15, [x16]'])
                    self.assertTrue(any(ins.mnemonic == 'ldr' and ins.op_str == 'x15, [x17]' for ins in code))
                    self.assertEqual(sum(ins.mnemonic == 'mrs' for ins in code), 1)
                    slot_base = 'tpidr_el0' if target == 'android' else 'tpidrro_el0'
                    self.assertIn(f'x16, {slot_base}', [ins.op_str.lower() for ins in code])
                    self.assertEqual(sum(ins.op_str == 'x16, [x16, #0x10]' for ins in code), int(target == 'android'))

    def test_regular_destination_keeps_the_register_result(self):
        for target in self.outputs:
            with self.subTest(target=target):
                code = self.stub(target, 0x28)
                self.assertTrue(any(ins.mnemonic == 'ldr' and ins.op_str == 'x0, [x0]' for ins in code))
                self.assertFalse(any(ins.mnemonic == 'str' for ins in code))


if __name__ == '__main__':
    unittest.main()
