import hashlib
import sys
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / 'nxnative/dm/tools'))
from nso_compression import segment


class NsoCompression(unittest.TestCase):
    def test_lz4_segment_and_uncompressed_segment_keep_existing_behavior(self):
        from lz4 import block

        payload = b'ARM64 NSO sample\0' * 256
        packed = block.compress(payload, store_size=False)
        self.assertEqual(segment(b'', 1, 0, packed, len(payload)), payload)
        self.assertEqual(segment(b'', 0, 0, payload, len(payload)), payload)

    def test_zbic_checks_expanded_size_and_digest(self):
        try:
            import zbic
        except ImportError:
            self.skipTest('the optional zbic module is absent')
        payload = b'ARM64 NSO sample\0' * 256
        packed = zbic.compress(payload)
        header = bytearray(0x100)
        header[0xa0:0xc0] = hashlib.sha256(payload).digest()
        self.assertEqual(segment(header, 0x89, 0, packed, len(payload)), payload)
        with self.assertRaisesRegex(ValueError, 'expected'):
            segment(header, 0x89, 0, packed, len(payload) + 1)
        header[0xa0] ^= 1
        with self.assertRaisesRegex(ValueError, 'SHA-256'):
            segment(header, 0x89, 0, packed, len(payload))
