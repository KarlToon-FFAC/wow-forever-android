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

def pe():
    data = bytearray(128)
    data[:2] = b"MZ"
    struct.pack_into("<I", data, 60, 64)
    data[64:68] = b"PE\0\0"
    struct.pack_into("<H", data, 68, 0xaa64)
    return bytes(data)

def elf():
    data = bytearray(128)
    data[:6] = b"\x7fELF\x02\x01"
    struct.pack_into("<H", data, 18, 183)
    return bytes(data)

def add(tar, name, data):
    member = tarfile.TarInfo(name)
    member.size = len(data)
    tar.addfile(member, io.BytesIO(data))

class TestFex(unittest.TestCase):
    def archive(self, root, alias_type=None, bad=False, duplicate=False):
        with tarfile.open(root/"source.tar", "w") as tar:
            for name in UNIX:
                if alias_type == "file":
                    add(tar, "./system32/" + name, elf())
                elif alias_type in ("sym", "hard"):
                    alias = tarfile.TarInfo("./system32/" + name)
                    alias.type = tarfile.SYMTYPE if alias_type == "sym" else tarfile.LNKTYPE
                    alias.linkname = "/unrelated.so" if bad else "../aarch64-unix/" + name
                    tar.addfile(alias)
            for name in DLLS:
                add(tar, "./system32/" + name, pe())
            for name in UNIX:
                add(tar, "./aarch64-unix/" + name, elf())
            if duplicate:
                add(tar, "./aarch64-unix/" + UNIX[0], elf())
            add(tar, "other/libwow64fex.dll", b"ignored")

    def test_canonical_and_aliases(self):
        for kind in (None, "file", "sym", "hard"):
            with self.subTest(kind=kind), tempfile.TemporaryDirectory() as directory:
                root = pathlib.Path(directory)
                self.archive(root, kind)
                prepare(root/"source.tar", root/"out")
                manifest = json.loads((root/"out/manifest.json").read_text())
                self.assertEqual(set(manifest["files"]), set(DLLS + UNIX))
                self.assertEqual(manifest["system32UnixAliases"], sorted(UNIX) if kind else [])
                for name in UNIX:
                    self.assertEqual((root/"out"/name).read_bytes(), elf())

    def test_reject_wrong_link_and_duplicate_canonical(self):
        for options in ({"alias_type": "sym", "bad": True}, {"duplicate": True}):
            with self.subTest(options=options), tempfile.TemporaryDirectory() as directory:
                root = pathlib.Path(directory)
                self.archive(root, **options)
                with self.assertRaises(AssertionError):
                    prepare(root/"source.tar", root/"out")

if __name__ == "__main__":
    unittest.main()
