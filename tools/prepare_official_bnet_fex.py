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
    result = {}
    aliases = {}
    canonical = {f"system32/{name}": name for name in DLLS}
    canonical.update({f"aarch64-unix/{name}": name for name in UNIX})
    alias_paths = {f"system32/{name}": name for name in UNIX}
    with tarfile.open(fileobj=io.BytesIO(data), mode="r:*") as tar:
        # The actual WCP contains both aarch64-unix/*.so and system32/*.so.
        # Do not flatten by basename; only consume canonical payloads.
        for member in tar:
            entry = member.name.removeprefix("./")
            if entry in alias_paths:
                name = alias_paths[entry]
                assert name not in aliases, f"duplicate alias path: {member.name}"
                aliases[name] = member
                print(f"Alias {member.name}: type={member.type!r} target={member.linkname!r}")
                continue
            if entry not in canonical:
                continue
            name = canonical[entry]
            assert member.isfile() and name not in result, f"invalid or duplicate canonical FEX entry: {member.name}"
            assert 0 < member.size < 64*1024*1024
            payload = tar.extractfile(member).read()
            if name in DLLS:
                machine = pe_machine(payload)
                print(f"{name} PE machine=0x{machine:04x}")
                assert machine in (0xaa64, 0xa641, 0xa64e, 0x8664), f"{name}: 0x{machine:04x}"
            else:
                assert len(payload) >= 64 and payload[:6] == b"\x7fELF\x02\x01" and struct.unpack_from("<H",payload,18)[0] == 183, name
            result[name] = payload
            print(f"{member.name}: {len(payload)} sha256={digest(payload)}")
        assert DLLS | UNIX <= result.keys(), "upstream package missing required canonical FEX files"
        for name, member in aliases.items():
            if member.isfile():
                assert member.size == len(result[name]) and tar.extractfile(member).read() == result[name], f"alias payload differs: {member.name}"
            elif member.issym() or member.islnk():
                # Never dereference archive links on the host. The already verified
                # canonical same-name ELF is the payload for this system32 alias.
                target = pathlib.PurePosixPath(member.linkname).name
                assert target in UNIX and result[target] == result[name], f"unexpected alias target: {member.linkname}"
            else:
                raise AssertionError(f"unsupported alias type: {member.name}")
    output.mkdir(parents=True, exist_ok=True)
    for name, payload in result.items():
        (output/name).write_bytes(payload)
    (output/"manifest.json").write_text(json.dumps({
        "version": "2609-0",
        "source": "https://downloads.gamenative.app/FEXCore-2609.wcp",
        "sourceSha256": digest(raw),
        "system32UnixAliases": sorted(aliases),
        "files": {name:digest(payload) for name,payload in sorted(result.items())}
    }, indent=2)+"\n")

if __name__ == "__main__":
    prepare(sys.argv[1],sys.argv[2])
