import io
import json
import pathlib
import struct
import tarfile
import tempfile
import unittest
from prepare_official_bnet_fex import prepare

DLLS = ("libwow64fex.dll", "libarm64ecfex.dll")
UNIX = ("libwow64fex.so", "libarm64ecfex.so")

def pe(machine, size):
    data = bytearray(size)
    data[:2] = b"MZ"
    struct.pack_into("<I", data, 60, 64)
    data[64:68] = b"PE\0\0"
    struct.pack_into("<H", data, 68, machine)
    return bytes(data)

def elf(size, marker):
    data = bytearray(size)
    data[:6] = b"\x7fELF\x02\x01"
    struct.pack_into("<H", data, 18, 183)
    data[-1] = marker
    return bytes(data)

def add(tar, name, data):
    member = tarfile.TarInfo(name)
    member.size = len(data)
    tar.addfile(member, io.BytesIO(data))

class TestFex(unittest.TestCase):
    def archive(self, root, missing=False, link=False, duplicate=False, bad_arch=False):
        with tarfile.open(root/"source.tar", "w") as tar:
            add(tar, "./system32/libarm64ecfex.dll", pe(0x8664, 5910528))
            add(tar, "./system32/libwow64fex.dll", pe(0xaa64, 5308416))
            for name in UNIX:
                add(tar, "./aarch64-unix/" + name, elf(113184, 1))
                if missing and name == UNIX[0]:
                    continue
                if link and name == UNIX[0]:
                    member = tarfile.TarInfo("./system32/" + name)
                    member.type = tarfile.SYMTYPE
                    member.linkname = "/outside.so"
                    tar.addfile(member)
                else:
                    payload = bytearray(elf(18344, 2))
                    if bad_arch:
                        struct.pack_into("<H", payload, 18, 62)
                    add(tar, "./system32/" + name, payload)
            if duplicate:
                add(tar, "./aarch64-unix/" + UNIX[0], elf(113184, 1))
            add(tar, "other/libwow64fex.dll", b"ignored")

    def test_real_layout_and_distinct_payloads(self):
        with tempfile.TemporaryDirectory() as directory:
            root = pathlib.Path(directory)
            self.archive(root)
            prepare(root/"source.tar", root/"out")
            manifest = json.loads((root/"out/manifest.json").read_text())
            self.assertEqual(manifest["layoutVersion"], 2)
            self.assertEqual(len(manifest["files"]), 6)
            for name in UNIX:
                a = "aarch64-unix/" + name
                b = "system32/" + name
                self.assertNotEqual(manifest["files"][a], manifest["files"][b])
                self.assertEqual((root/"out"/a).read_bytes(), elf(113184, 1))
                self.assertEqual((root/"out"/b).read_bytes(), elf(18344, 2))
            self.assertFalse((root/"out/other").exists())

    def test_reject_missing_link_duplicate_wrong_arch(self):
        for option in ("missing", "link", "duplicate", "bad_arch"):
            with self.subTest(option=option), tempfile.TemporaryDirectory() as directory:
                root = pathlib.Path(directory)
                self.archive(root, **{option:True})
                with self.assertRaises(AssertionError):
                    prepare(root/"source.tar", root/"out")

if __name__ == "__main__":
    unittest.main()
