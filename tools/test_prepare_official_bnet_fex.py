import io
import json
import pathlib
import struct
import tarfile
import tempfile
import unittest
from prepare_official_bnet_fex import prepare

class TestFex(unittest.TestCase):
    def test_allowlist(self):
        with tempfile.TemporaryDirectory() as directory:
            root=pathlib.Path(directory)
            data=bytearray(128)
            data[:2]=b"MZ"
            struct.pack_into("<I",data,60,64)
            data[64:68]=b"PE\0\0"
            struct.pack_into("<H",data,68,0xaa64)
            with tarfile.open(root/"source.tar","w") as tar:
                for name in ("system32/libwow64fex.dll","system32/libarm64ecfex.dll","unrelated.dll"):
                    member=tarfile.TarInfo(name)
                    member.size=len(data)
                    tar.addfile(member,io.BytesIO(data))
            prepare(root/"source.tar",root/"out")
            files=json.loads((root/"out/manifest.json").read_text())["files"]
            self.assertEqual(set(files),{"libwow64fex.dll","libarm64ecfex.dll"})
            self.assertFalse((root/"out/unrelated.dll").exists())

if __name__=="__main__":
    unittest.main()
