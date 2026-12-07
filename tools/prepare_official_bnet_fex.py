#!/usr/bin/env python3
"""Extract only the known upstream GameNative FEX 2609 payload, never arbitrary archive paths."""
import hashlib
import io
import json
import pathlib
import struct
import subprocess
import sys
import tarfile

DLLS = {"libwow64fex.dll", "libarm64ecfex.dll"}
UNIX = {"libwow64fex.so", "libarm64ecfex.so"}

def digest(data):
    return hashlib.sha256(data).hexdigest()

def pe_machine(data):
    assert len(data) >= 64 and data[:2] == b"MZ"
    offset = struct.unpack_from("<I", data, 60)[0]
    assert offset + 6 <= len(data) and data[offset:offset+4] == b"PE\0\0"
    return struct.unpack_from("<H", data, offset+4)[0]

def prepare(source, output):
    source, output = pathlib.Path(source), pathlib.Path(output)
    raw = source.read_bytes()
    if raw.startswith(b"\x28\xb5\x2f\xfd"):
        data = subprocess.check_output(["zstd", "-dc", str(source)])
    else:
        data = raw
    # Exact six-file layout observed in the pinned upstream 2609 WCP.
    # The system32 ELF files are different payloads, NOT aliases.
    expected_sizes = {
        "system32/libarm64ecfex.dll": 5910528,
        "system32/libwow64fex.dll": 5308416,
        "system32/libarm64ecfex.so": 18344,
        "system32/libwow64fex.so": 18344,
        "aarch64-unix/libarm64ecfex.so": 113184,
        "aarch64-unix/libwow64fex.so": 113184,
    }
    pinned = digest(raw) == "64f5538b841f533a7c9f07446c9db0650a754059966080c91340e3fd281a29d7"
    result = {}
    with tarfile.open(fileobj=io.BytesIO(data), mode="r:*") as tar:
        for member in tar:
            entry = member.name.removeprefix("./")
            if entry not in expected_sizes:
                continue
            assert member.isfile() and entry not in result, f"invalid or duplicate FEX entry: {member.name}"
            assert 0 < member.size < 64*1024*1024
            if pinned:
                assert member.size == expected_sizes[entry], f"unexpected pinned file size: {entry}"
            payload = tar.extractfile(member).read()
            if entry.endswith(".dll"):
                machine = pe_machine(payload)
                assert machine in (0xaa64, 0xa641, 0xa64e, 0x8664), f"{entry}: PE machine=0x{machine:04x}"
                print(f"{entry} PE machine=0x{machine:04x}")
            else:
                assert len(payload) >= 64 and payload[:6] == b"\x7fELF\x02\x01", f"{entry}: not ELF64 LE"
                machine = struct.unpack_from("<H", payload, 18)[0]
                assert machine == 183, f"{entry}: ELF machine={machine}, expected AArch64"
                print(f"{entry} ELF machine={machine}")
            result[entry] = payload
            print(f"{entry}: {len(payload)} sha256={digest(payload)}")
    assert result.keys() == expected_sizes.keys(), f"missing FEX paths: {expected_sizes.keys() - result.keys()}"
    output.mkdir(parents=True, exist_ok=True)
    for entry, payload in result.items():
        dest = output / entry
        dest.parent.mkdir(parents=True, exist_ok=True)
        dest.write_bytes(payload)
    (output/"manifest.json").write_text(json.dumps({
        "version": "2609-0",
        "layoutVersion": 2,
        "source": "https://downloads.gamenative.app/FEXCore-2609.wcp",
        "sourceSha256": digest(raw),
        "files": {entry:digest(payload) for entry,payload in sorted(result.items())}
    }, indent=2)+"\n")

if __name__ == "__main__":
    prepare(sys.argv[1],sys.argv[2])
