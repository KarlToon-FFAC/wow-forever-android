#!/usr/bin/env python3
"""Synthetic supplement regression: preserves ARM64 and saves removed i386 PE payload."""
import io
import struct
import tarfile
import unittest
from trim_proton_i386 import trim_prefix_pack

def pe(machine):
    data = bytearray(128)
    data[:2] = b'MZ'
    struct.pack_into('<I', data, 0x3c, 0x40)
    data[0x40:0x44] = b'PE\0\0'
    struct.pack_into('<H', data, 0x44, machine)
    return bytes(data)

class SupplementTest(unittest.TestCase):
    def test_prefix_round_trip(self):
        original = io.BytesIO()
        x86, arm = pe(0x14c), pe(0xaa64)
        with tarfile.open(fileobj=original, mode='w:xz') as tar:
            for name, payload in [('.wine/drive_c/windows/syswow64/kernel32.dll', x86),
                                  ('.wine/drive_c/windows/system32/kernel32.dll', arm)]:
                entry = tarfile.TarInfo(name)
                entry.size = len(payload)
                tar.addfile(entry, io.BytesIO(payload))
        extra = io.BytesIO()
        with tarfile.open(fileobj=extra, mode='w:') as supplement:
            trimmed, count = trim_prefix_pack(original.getvalue(), supplement)
        self.assertEqual(count, 1)
        with tarfile.open(fileobj=io.BytesIO(trimmed), mode='r:xz') as tar:
            self.assertEqual(tar.getnames(), ['.wine/drive_c/windows/system32/kernel32.dll'])
            self.assertEqual(tar.extractfile(tar.getmembers()[0]).read(), arm)
        with tarfile.open(fileobj=io.BytesIO(extra.getvalue()), mode='r:') as tar:
            self.assertEqual(tar.getnames(), ['prefix/.wine/drive_c/windows/syswow64/kernel32.dll'])
            self.assertEqual(tar.extractfile(tar.getmembers()[0]).read(), x86)
        plain, removed = trim_prefix_pack(original.getvalue())
        self.assertEqual(removed, 1)
        self.assertEqual(plain, trimmed)

if __name__ == '__main__':
    unittest.main()
