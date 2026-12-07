#!/usr/bin/env python3
"""Produce an isolated, version-matched Wine prefix candidate; never extract into a live container."""
import copy, hashlib, io, json, pathlib, posixpath, re, subprocess, sys, tarfile, tempfile

def need(ok, msg):
    if not ok: raise ValueError(msg)

def sha(p):
    with p.open("rb") as f: return hashlib.file_digest(f,"sha256").hexdigest()

def key(n):
    p=pathlib.PurePosixPath(n)
    need(not p.is_absolute() and ".." not in p.parts and "\\" not in n, "unsafe archive path "+n)
    return p.as_posix()

def machine(data):
    need(len(data)>=64 and data[:2]==b"MZ","not PE")
    off=int.from_bytes(data[60:64],"little")
    need(off+6<=len(data) and data[off:off+4]==b"PE\0\0","bad PE header")
    return int.from_bytes(data[off+4:off+6],"little")

def main(candidate,out):
    m=json.loads((candidate/"manifest.json").read_text())
    need(m["runtime"]=="p10-ge34" and not m["launchAllowed"],"wrong runtime")
    rows={x["path"]:x for x in m["files"]}
    def verified(n):
        p=candidate/n; row=rows[n]
        need(p.is_file() and p.stat().st_size==row["bytes"] and sha(p)==row["sha256"],"hash mismatch "+n)
        return p
    need(not out.exists(),"output exists")
    with tempfile.TemporaryDirectory() as td:
        tmp=pathlib.Path(td)
        def archive(p,label):
            raw=tmp/(label+".tar")
            subprocess.run(["zstd","-dqf",str(p),"-o",str(raw)],check=True)
            return tarfile.open(raw,"r:")
        entries={}; skipped=[]; installed={}
        with archive(verified("runtime.wcp"),"runtime") as wine:
            runtime={key(x.name):x for x in wine if x.isfile()}
            packed=wine.extractfile(runtime["prefixPack.txz"]).read()
            with tarfile.open(fileobj=io.BytesIO(packed),mode="r:xz") as prefix:
                for x in prefix:
                    n=key(x.name)
                    if n==".": continue
                    need(n==".wine" or n.startswith(".wine/"),"unexpected prefix path "+n)
                    if n.startswith(".wine/dosdevices/"):
                        skipped.append(n); continue
                    need(n not in entries,"duplicate "+n)
                    if x.isfile(): entries[n]=(x,prefix.extractfile(x).read())
                    elif x.isdir(): entries[n]=(x,None)
                    elif x.issym():
                        target=posixpath.normpath(posixpath.join(posixpath.dirname(n),x.linkname))
                        if x.linkname.startswith("/") or not target.startswith(".wine/"):
                            skipped.append(n)
                        else: entries[n]=(x,None)
                    elif x.islnk():
                        b=prefix.extractfile(x).read()
                        y=copy.copy(x);y.type=tarfile.REGTYPE;y.linkname="";y.size=len(b)
                        entries[n]=(y,b)
                    else: raise ValueError("unsupported member "+n)
            def put(n,b,origin,replace=True):
                need(n.startswith(".wine/drive_c/"),"unexpected file "+n)
                if not replace and n in entries: return
                x=tarfile.TarInfo(n);x.size=len(b);x.mode=0o644
                entries[n]=(x,b)
                installed[n]={"source":origin,"bytes":len(b),"sha256":hashlib.sha256(b).hexdigest()}
            win=".wine/drive_c/windows/"
            for src,dst in (("aarch64-windows","system32"),("i386-windows","syswow64")):
                start="lib/wine/"+src+"/"
                for n,x in runtime.items():
                    if not n.startswith(start): continue
                    file=n.removeprefix(start)
                    if "/" in file or file in ("tabtip.exe","icu.dll"): continue
                    use=runtime.get("lib/wine/i386-windows/iexplore.exe",x) if dst=="system32" and file=="iexplore.exe" else x
                    put(win+dst+"/"+file,wine.extractfile(use).read(),"wine:"+src,False)
            def apply(rel,label,default,allowed):
                result=[]
                with archive(verified(rel),label) as tar:
                    for x in tar:
                        if x.isdir(): continue
                        n=key(x.name)
                        need(x.isfile(),"non-file "+label+" "+n)
                        if "/" not in n:n=default+"/"+n
                        need(re.fullmatch(r"(system32|syswow64)/[A-Za-z0-9_.+-]+\.dll",n,re.I) and n.split("/")[0] in allowed,"unexpected DLL path "+label+" "+n)
                        b=tar.extractfile(x).read()
                        arch=machine(b)
                        need(arch in ({0x14c} if n.startswith("syswow64/") else {0xaa64,0xa641,0xa64e,0x8664}),"architecture mismatch "+n+" "+hex(arch))
                        put(win+n,b,label);result.append(n)
                need(result,"empty "+label)
                return sorted(result)
            fex=apply("companions/fexcore/fexcore-2508.tzst","fex","system32",{"system32"})
            dxvk=apply("companions/dxwrapper/dxvk-2.3.1-arm64ec-gplasync.tzst","dxvk","system32",{"system32","syswow64"})
            arm=apply("companions/dxwrapper/aarch64/dxvk-2.3.1.tzst","dxvk-arm64","system32",{"system32"})
            # Common-template helpers only: no unrelated registry, core DLL or account overlay.
            common_helpers = []
            with archive(verified("companions/container_pattern_common.tzst"), "common") as common:
                for x in common:
                    n = key(x.name)
                    if n.startswith("home/xuser/.wine/drive_c/") and x.isfile():
                        dst = n.removeprefix("home/xuser/")
                        if pathlib.PurePosixPath(dst).name.lower() in {"winhandler.exe", "wfm.exe", "explorer.exe"}:
                            data = common.extractfile(x).read()
                            machine(data)
                            put(dst, data, "common-helper")
                            common_helpers.append(dst)
            for row in m["prefixOverlay"]:
                p=verified(row["path"])
                need(sha(p)==row["sha256"],"overlay mismatch")
                put(".wine/"+row["target"],p.read_bytes(),"whp-overlay")
            # Upstream bnet.bat/wow.bat copy native D3D12 support into system32.
            for src, dst in (("arm64-vkd3d.dll", "d3d12.dll"), ("arm64-libc++.dll", "libc++.dll"), ("arm64-libunwind.dll", "libunwind.dll")):
                b = entries[".wine/drive_c/" + src][1]
                need(b is not None and machine(b) in {0xaa64, 0xa641, 0xa64e}, "invalid native D3D12 component")
                put(win + "system32/" + dst, b, "whp-native-d3d12")
            essential=["system32/ntdll.dll","system32/user32.dll","system32/libwow64fex.dll","system32/libarm64ecfex.dll","system32/d3d11.dll","system32/dxgi.dll","syswow64/ntdll.dll","syswow64/cmd.exe"]
            for n in essential: need(win+n in entries and entries[win+n][1] is not None,"missing "+n)
            links={n for n,(x,_) in entries.items() if x.issym()}
            for n in entries: need(not any(str(p) in links for p in pathlib.PurePosixPath(n).parents),"entry under symlink "+n)
            raw=tmp/"prefix.tar"
            with tarfile.open(raw,"w",format=tarfile.PAX_FORMAT) as tar:
                for n,(x,b) in sorted(entries.items()):
                    x=copy.copy(x);x.name=n;x.pax_headers={}
                    tar.addfile(x,io.BytesIO(b) if b is not None else None)
            stage=tmp/"result";stage.mkdir()
            pack=stage/"prefix.tzst"
            subprocess.run(["zstd","-q","-5",str(raw),"-o",str(pack)],check=True)
            report={"schema":1,"runtime":"p10-ge34","sha256":sha(pack),"bytes":pack.stat().st_size,
                    "entries":len(entries),"installed":installed,"fex":fex,"dxvk":dxvk,"dxvkArm64Overlay":arm,
                    "removedHostLinks":sorted(skipped),"commonHelpers":sorted(common_helpers),"launchAllowed":False,
                    "pending":["common template and d8vk review","drive mapping","native D3D12 launch step","Android device ABI"]}
            (stage/"manifest.json").write_text(json.dumps(report,indent=2)+"\n")
            out.mkdir(parents=True)
            import shutil
            for p in stage.iterdir(): shutil.copyfile(p,out/p.name)
            print("WHP prefix:",len(entries),"entries;",len(fex),"FEX;",len(dxvk),"DXVK;",len(arm),"ARM64 overlay; removed host links:",len(skipped))

if __name__=="__main__": main(*map(pathlib.Path,sys.argv[1:]))
