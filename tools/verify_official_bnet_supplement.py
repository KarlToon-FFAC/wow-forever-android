#!/usr/bin/env python3
"""Check the real pinned supplement before the APK is released."""
import io
import subprocess
import sys
import tarfile
from trim_proton_i386 import is_i386_pe

with tarfile.open(fileobj=io.BytesIO(subprocess.check_output(["zstd", "-dc", sys.argv[1]])), mode="r:") as tar:
    names = tar.getnames()
    runtime = "runtime/lib/wine/i386-windows/"
    for name in ("ntdll.dll", "kernel32.dll", "kernelbase.dll", "user32.dll"):
        member = tar.getmember(runtime + name)
        payload = tar.extractfile(member).read()
        assert is_i386_pe(payload), f"{name}: not an i386 PE"
        print(f"Verified {name}: {len(payload)} bytes")
    prefix_names = [name for name in names if name.startswith("prefix/")]
    print(f"Runtime entries: {sum(n.startswith(runtime) for n in names)}, prefix entries: {len(prefix_names)}")
    for name in prefix_names:
        print("Prefix entry:", name)
