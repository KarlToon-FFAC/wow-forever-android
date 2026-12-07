#!/usr/bin/env python3
"""Normalize a hash-pinned GameNative WCP to one verified shared DXVK profile."""
import hashlib, io, json, pathlib, re, struct, subprocess, sys, tarfile

source, destination = map(pathlib.Path, sys.argv[1:])
expected = "cb5ee729c9451c6cf7efea8a877605cdb486d0b88c58c8e0c53fea609d9dbd21"
assert hashlib.sha256(source.read_bytes()).hexdigest() == expected
raw = subprocess.check_output(["zstd", "-dc", str(source)])
with tarfile.open(fileobj=io.BytesIO(raw), mode="r:") as archive:
    members = {}
    for member in archive.getmembers():
        name = member.name.removeprefix("./")
        assert not name.startswith("/") and ".." not in pathlib.PurePosixPath(name).parts
        if member.isfile():
            assert name not in members
            members[name] = archive.extractfile(member).read()
    profile = json.loads(members["profile.json"])
    assert profile["type"].lower() == "dxvk"
    files = {}
    for row in profile["files"]:
        match = re.fullmatch(r"\$\{(system32|syswow64)\}/([a-z0-9_]+\.dll)", row["target"], re.I)
        assert match, row["target"]
        folder, name = (x.lower() for x in match.groups())
        path = folder + "/" + name
        assert path not in files
        blob = members[row["source"].removeprefix("./")]
        assert blob[:2] == b"MZ"
        pe = struct.unpack_from("<I", blob, 0x3c)[0]
        assert blob[pe:pe+4] == b"PE\0\0"
        machine = struct.unpack_from("<H", blob, pe+4)[0]
        # Upstream declares ARM64X; PE machine alone does not prove hybrid support.
        assert machine in ({0xaa64,0xa641,0xa64e,0x8664} if folder=="system32" else {0x14c}), (path,hex(machine))
        print(path, hex(machine), len(blob))
        files[path] = blob
    assert all(folder+"/"+dll in files for folder in ("system32","syswow64") for dll in ("dxgi.dll","d3d11.dll"))
    profile = {"type":"DXVK","versionName":"2.7.1-wfp-arm64x","versionCode":1,
               "description":"Pinned Dmage22 upstream DXVK 2.7.1 ARM64X, x86 syswow64",
               "files":[{"source":p,"target":"$"+"{"+p.split("/")[0]+"}/"+p.split("/")[1]} for p in sorted(files)]}
    manifest={"sourceSha256":expected,"files":[{"path":p,"sha256":hashlib.sha256(b).hexdigest()} for p,b in sorted(files.items())]}
    files.update({"profile.json":json.dumps(profile).encode(),"verified-files.json":json.dumps(manifest).encode()})
    output=io.BytesIO()
    with tarfile.open(fileobj=output, mode="w") as tar:
        for name, blob in sorted(files.items()):
            info=tarfile.TarInfo(name); info.size=len(blob); info.mode=0o644
            tar.addfile(info,io.BytesIO(blob))
    destination.parent.mkdir(parents=True,exist_ok=True)
    subprocess.run(["zstd","-q","-f","-o",str(destination)],input=output.getvalue(),check=True)
