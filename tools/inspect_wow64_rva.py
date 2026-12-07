#!/usr/bin/env python3
"""Identify the exact PE and disassemble around the reproducible WoW64 exception RVA."""
import hashlib, pathlib, struct, subprocess, sys, tarfile, tempfile, io
wcp, objdump, output = sys.argv[1:]
rva = 0x1c34c
raw = subprocess.check_output(["zstd", "-dc", wcp])
with tarfile.open(fileobj=io.BytesIO(raw), mode="r:") as tar:
    matches = [m for m in tar.getmembers() if m.isfile() and m.name.lstrip("./")=="lib/wine/aarch64-windows/wow64.dll"]
    assert len(matches)==1, [m.name for m in matches]
    data = tar.extractfile(matches[0]).read()
sha = hashlib.sha256(data).hexdigest()
assert sha.startswith("f81b1cb83fb4"), "DLL differs from device log"
pe = struct.unpack_from("<I",data,0x3c)[0]
assert data[pe:pe+4]==b"PE\0\0"
machine,sections=struct.unpack_from("<HH",data,pe+4)
opt=pe+24
assert struct.unpack_from("<H",data,opt)[0]==0x20b
base=struct.unpack_from("<Q",data,opt+24)[0]
size=struct.unpack_from("<H",data,pe+20)[0]
header=opt+size
lines=[f"SHA256={sha}",f"machine={machine:#x}, imagebase={base:#x}, RVA={rva:#x}, VA={base+rva:#x}"]
for i in range(sections):
    off=header+40*i
    name=data[off:off+8].split(b"\0")[0].decode(errors="replace")
    vs,va,rs,fp=struct.unpack_from("<IIII",data,off+8)
    if va<=rva<va+max(vs,rs):
        lines.append(f"section={name} RVA={va:#x} file offset={fp+rva-va:#x}")
    if name==".pdata" and machine==0xaa64:
        entries=[struct.unpack_from("<II",data,j) for j in range(fp,fp+rs-7,8)]
        entries=sorted((a,b) for a,b in entries if a and a<=rva)
        if entries:
            a,b=entries[-1]
            lines.append(f"nearest preceding ARM64 runtime function RVA={a:#x}, unwind={b:#x}; not a named symbol")
with tempfile.TemporaryDirectory() as tmp:
    dll=pathlib.Path(tmp)/"wow64.dll"
    dll.write_bytes(data)
    for args in (["--disassemble",f"--start-address={base+rva-96:#x}",f"--stop-address={base+rva+96:#x}"],
                 ["--syms"]):
        try:
            p=subprocess.run([objdump,*args,str(dll)],text=True,stdout=subprocess.PIPE,stderr=subprocess.STDOUT,timeout=30)
            lines.append(f"objdump {args}: exit={p.returncode}")
            if args[0]=="--syms":
                lines.extend(p.stdout.splitlines()[:15])
            else:
                lines.append(p.stdout)
        except (OSError,subprocess.TimeoutExpired) as exc:
            lines.append(f"objdump unavailable: {exc}")
lines.append("The address is an exception dispatch PC, not proof of the original fault; stripped binaries may lack symbols.")
pathlib.Path(output).write_text("\n".join(lines)+"\n")
