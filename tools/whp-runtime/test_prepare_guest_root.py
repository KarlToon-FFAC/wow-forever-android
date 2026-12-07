import io
import pathlib
import tarfile
import tempfile
import unittest
from prepare_guest_root import path_key, link_target, merge, validate_tree, write_tree

class GuestRootTest(unittest.TestCase):
    def test_paths(self):
        self.assertEqual("usr/lib/a", path_key("./usr/lib/a"))
        for bad in ("/etc/passwd", "a/../b", "a\\b"):
            with self.assertRaises(ValueError):
                path_key(bad)
        self.assertEqual("../lib/x", link_target("usr/bin/x", "/usr/lib/x"))
        self.assertEqual("../lib/x", link_target("opt/wine/bin/x", "/lib/x", "opt/wine"))
        with self.assertRaises(ValueError):
            link_target("a", "../outside")

    def test_merge_and_overlay(self):
        with tempfile.TemporaryDirectory() as td:
            p = pathlib.Path(td)
            def make(name, data):
                with tarfile.open(p / name, "w") as out:
                    e = tarfile.TarInfo("usr/lib/lib.so")
                    e.size = len(data)
                    out.addfile(e, io.BytesIO(data))
            make("base.tar", b"base")
            make("patch.tar", b"patch")
            with tarfile.open(p / "base.tar") as base, tarfile.open(p / "patch.tar") as patch:
                entries = {}
                merge(entries, base)
                merge(entries, patch)
                write_tree(entries, p / "out.tar")
            with tarfile.open(p / "out.tar") as out:
                self.assertEqual(b"patch", out.extractfile("usr/lib/lib.so").read())
                self.assertTrue(out.getmember("usr/lib").isdir())

    def test_symlink_ancestor(self):
        e = tarfile.TarInfo("usr")
        e.type = tarfile.SYMTYPE
        with self.assertRaisesRegex(ValueError, "non-directory"):
            validate_tree({"usr": (e, None, None), "usr/lib/a": (tarfile.TarInfo("usr/lib/a"), None, None)})

if __name__ == "__main__":
    unittest.main()
