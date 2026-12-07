#!/usr/bin/env python3
import io, pathlib, subprocess, tarfile, tempfile, unittest
from materialize_runtime import repack, safe

class CandidateTest(unittest.TestCase):
    def test_repack_keeps_unrelated_i386_and_applies_patch(self):
        with tempfile.TemporaryDirectory() as d:
            root=pathlib.Path(d)
            raw=root/"base.tar"
            with tarfile.open(raw,"w") as tar:
                for name,data in {
                    "profile.json":b"{}","bin/wine":b"wine",
                    "lib/wine/i386-windows/ntdll.dll":b"x86",
                    "lib/wine/aarch64-windows/ntdll.dll":b"old",
                    "prefixPack.txz":b"prefix"
                }.items():
                    item=tarfile.TarInfo(name); item.size=len(data); tar.addfile(item,io.BytesIO(data))
                link=tarfile.TarInfo("bin/wine64"); link.type=tarfile.SYMTYPE; link.linkname="wine"; tar.addfile(link)
            base=root/"base.wcp"; out=root/"out.wcp"; patch=root/"patch"; patch.write_bytes(b"new")
            subprocess.run(["zstd","-q",str(raw),"-o",str(base)],check=True)
            info=repack(base,out,{"lib/wine/aarch64-windows/ntdll.dll":patch})
            self.assertEqual(1,info["i386Files"])
            data=subprocess.check_output(["zstd","-dc",str(out)])
            with tarfile.open(fileobj=io.BytesIO(data)) as tar:
                self.assertEqual(b"new",tar.extractfile("lib/wine/aarch64-windows/ntdll.dll").read())
                self.assertEqual(b"x86",tar.extractfile("lib/wine/i386-windows/ntdll.dll").read())
                self.assertEqual("wine",tar.getmember("bin/wine64").linkname)
                self.assertEqual(b"prefix",tar.extractfile("prefixPack.txz").read())
            with self.assertRaises(ValueError):
                repack(base,out,{"missing":patch})
    def test_path(self):
        for x in ("../x","/tmp/x","a/../../x","a\\b"):
            with self.assertRaises(ValueError): safe(x)
if __name__=="__main__": unittest.main()
