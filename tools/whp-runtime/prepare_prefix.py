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
    need(m["runtime"]=="p10-ge34-full-2" and m["launchAllowed"] is True,"wrong or incomplete runtime")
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
            # Match the upstream default WinComponents profile: Direct3D, VC++ 2010 and WMDecoder.
            # Install Microsoft components first; the version-matched wrappers below take precedence.
            direct3d=apply("companions/wincomponents/direct3d.tzst","wincomponent-direct3d","system32",{"system32","syswow64"})
            vcrun=apply("companions/wincomponents/vcrun2010.tzst","wincomponent-vcrun2010","system32",{"system32","syswow64"})
            wmdecoder=apply("companions/wincomponents/wmdecoder.tzst","wincomponent-wmdecoder","system32",{"system32","syswow64"})
            vkd3d=apply("companions/dxwrapper/vkd3d-2.14.1.tzst","vkd3d","system32",{"system32","syswow64"})
            d8vk=apply("companions/dxwrapper/d8vk-1.0.tzst","d8vk","system32",{"system32","syswow64"})
            dxvk=apply("companions/dxwrapper/dxvk-2.3.1-arm64ec-gplasync.tzst","dxvk","system32",{"system32","syswow64"})
            arm=apply("companions/dxwrapper/aarch64/dxvk-2.3.1.tzst","dxvk-arm64","system32",{"system32"})
            # Merge the shared C: template without replacing the pinned Proton core
            # or importing another user's profile. Missing Windows DLLs are filled only.
            common_files = []
            with archive(verified("companions/container_pattern_common.tzst"), "common") as common:
                for x in common:
                    n = key(x.name)
                    if not (n.startswith("home/xuser/.wine/drive_c/") and (x.isfile() or x.islnk())):
                        continue
                    dst = n.removeprefix("home/xuser/")
                    rel = dst.removeprefix(".wine/drive_c/")
                    low = rel.lower()
                    if low.startswith("users/") or low.startswith("programdata/battle.net/"):
                        continue
                    data = common.extractfile(x).read()
                    if low.startswith(("windows/system32/", "windows/syswow64/")) and low.endswith((".dll", ".exe")):
                        arch = machine(data)
                        expected_arch = {0x14c} if low.startswith("windows/syswow64/") else {0xaa64,0xa641,0xa64e,0x8664}
                        need(arch in expected_arch, "common template architecture mismatch: " + rel + " " + hex(arch))
                    put(dst, data, "common-template", False)
                    common_files.append(dst)
            # The host WinHandler queues this helper after the guest handshake.
            lite=verified("companions/winhandler/winhandler-lite.exe").read_bytes()
            need(machine(lite) in {0x14c,0x8664,0xaa64,0xa641,0xa64e}, "invalid WinHandler Lite PE")
            put(win+"winhandler-lite.exe",lite,"winhandler-lite")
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
            # Wine's desktop bootstrap resolves explorer.exe from the windows root.
            # Some prefix packs expose only the system32 copy; mirror that verified PE.
            if win+"explorer.exe" not in entries:
                source = win+"system32/explorer.exe"
                need(source in entries and entries[source][1] is not None, "missing WHP explorer.exe")
                put(win+"explorer.exe", entries[source][1], "wine-explorer-shim")
            need(win+"explorer.exe" in entries and entries[win+"explorer.exe"][1] is not None,
                 "missing WHP desktop helper explorer.exe")
            need(win+"winhandler-lite.exe" in entries and entries[win+"winhandler-lite.exe"][1] is not None,
                 "missing WHP desktop helper winhandler-lite.exe")
            need(any(win+n in entries and entries[win+n][1] is not None
                     for n in ("winhandler.exe", "system32/winhandler.exe")),
                 "missing WHP WinHandler executable")
            need(any(win+n in entries and entries[win+n][1] is not None
                     for n in ("wfm.exe", "system32/wfm.exe")),
                 "missing WHP WFM helper")
            for n in ("system32/d3d12.dll", "system32/libc++.dll", "system32/libunwind.dll"):
                need(win+n in entries and entries[win+n][1] is not None, "missing native D3D12 support " + n)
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
            report={"schema":1,"runtime":"p10-ge34-full-2","sha256":sha(pack),"bytes":pack.stat().st_size,
                    "entries":len(entries),"installed":installed,"fex":fex,
                    "winComponents":{"direct3d":direct3d,"vcrun2010":vcrun,"wmdecoder":wmdecoder},
                    "vkd3d":vkd3d,"d8vk":d8vk,"dxvk":dxvk,"dxvkArm64Overlay":arm,
                    "removedHostLinks":sorted(skipped),"commonFiles":sorted(common_files),
                    "winhandlerLite":"drive_c/windows/winhandler-lite.exe",
                    "nativeD3d12":["system32/d3d12.dll","system32/libc++.dll","system32/libunwind.dll"],
                    "ucrtbasePresent":any(win+n in entries for n in ("system32/ucrtbase.dll","syswow64/ucrtbase.dll")),
                    "launchAllowed":True,"deviceVerified":False,
                    "pending":["Android device renderer, WinHandler handshake, Battle.net authentication and game launch"]}
            (stage/"manifest.json").write_text(json.dumps(report,indent=2)+"\n")
            out.mkdir(parents=True)
            import shutil
            for p in stage.iterdir(): shutil.copyfile(p,out/p.name)
            print("WHP prefix:",len(entries),"entries;",len(fex),"FEX;",len(dxvk),"DXVK;",len(arm),"ARM64 overlay; removed host links:",len(skipped))

if __name__=="__main__": main(*map(pathlib.Path,sys.argv[1:]))
