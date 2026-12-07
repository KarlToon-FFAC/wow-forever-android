#!/usr/bin/env python3
"""Prepare a headless native loader probe and ABI inventory from verified WHP bytes.
No full ImageFS installation, guest code, or Android/X11 compatibility claim."""
import hashlib, json, pathlib, re, shutil, subprocess, sys, tarfile, tempfile, zipfile

def sha(p):
    with p.open("rb") as f: return hashlib.file_digest(f,"sha256").hexdigest()

def require(ok, why):
    if not ok: raise ValueError(why)

def key(s):
    return s.removeprefix("./").lstrip("/")

def inspect_elf(p):
    result=subprocess.run(["readelf","-h","-d","-l",str(p)],stdout=subprocess.PIPE,stderr=subprocess.STDOUT,text=True,check=True).stdout
    require("AArch64" in result and "ELF64" in result, "unexpected ELF architecture: "+p.name)
    return {"needed":re.findall(r"\(NEEDED\).*?\[([^\]]+)\]",result),
            "soname":next(iter(re.findall(r"\(SONAME\).*?\[([^\]]+)\]",result)),None),
            "interpreter":next(iter(re.findall(r"Requesting program interpreter: ([^\]]+)\]",result)),None)}

def unpack_archive(z, name, dst, expected):
    with z.open(name) as src, dst.open("wb") as f: shutil.copyfileobj(src,f)
    require(sha(dst)==expected[name],"archive hash mismatch "+name)

def main(apk, candidate, report, out):
    require(not out.exists(),"probe destination exists")
    ref=json.loads(report.read_text())
    require(sha(apk)==ref["source"]["apk"]["sha256"],"APK hash mismatch")
    expected={x["path"]:x["sha256"] for x in ref["files"]}
    manifest=json.loads((candidate/"manifest.json").read_text())
    require(sha(candidate/"runtime.wcp")==next(x["sha256"] for x in manifest["files"] if x["path"]=="runtime.wcp"),"runtime hash mismatch")
    with tempfile.TemporaryDirectory() as tmp, zipfile.ZipFile(apk) as z:
        tmp=pathlib.Path(tmp)
        raw=tmp/"runtime.tar"
        subprocess.run(["zstd","-dqf",str(candidate/"runtime.wcp"),"-o",str(raw)],check=True)
        fs=tmp/"imagefs.txz"; patch=tmp/"imagefs-patches.tzst"; patchtar=tmp/"patch.tar"
        unpack_archive(z,"assets/imagefs.txz",fs,expected)
        unpack_archive(z,"assets/imagefs_patches.tzst",patch,expected)
        subprocess.run(["zstd","-dqf",str(patch),"-o",str(patchtar)],check=True)
        with tarfile.open(raw) as wine, tarfile.open(fs,"r:xz") as img, tarfile.open(patchtar) as overlay:
            # Index archives without extracting arbitrary paths or links. Overlay takes priority.
            def index(t):
                return {key(m.name):m for m in t if m.isfile() or m.issym() or m.islnk()}
            wi=index(wine); im=index(img); ov=index(overlay)
            def resolve(table, name):
                for _ in range(20):
                    if name not in table: return None
                    m=table[name]
                    if m.isfile(): return m
                    import posixpath
                    name=key(posixpath.normpath(m.linkname if m.islnk() or m.linkname.startswith("/") else posixpath.join(posixpath.dirname(name),m.linkname)))
                    if name.startswith("../"): return None
                return None
            # Version probe preserves the executable name and its runtime-relative ntdll.
            roots=["bin/wine","bin/wineserver","lib/wine/aarch64-unix/ntdll.so",
                   "lib/wine/aarch64-unix/win32u.so"]
            out.mkdir(parents=True)
            entries={}; queue=[]
            def add(t,m,dest,origin):
                require(dest not in entries,"duplicate probe target "+dest)
                require(m is not None and m.isfile(),"missing regular ELF "+origin)
                p=out/dest; p.parent.mkdir(parents=True,exist_ok=True)
                with t.extractfile(m) as f,p.open("wb") as g: shutil.copyfileobj(f,g)
                abi=inspect_elf(p)
                entries[dest]={"path":dest,"bytes":p.stat().st_size,"sha256":sha(p),"source":origin,**abi}
                queue.extend(abi["needed"])
            for name in roots:
                add(wine,resolve(wi,name),"wine/"+name,"runtime:"+name)
            missing=set(); handled=set()
            android_system={"libc.so","libdl.so","libm.so","liblog.so","libandroid.so"}
            providers={pathlib.PurePosixPath(n).name for n in entries}
            providers.update(e["soname"] for e in entries.values() if e["soname"])
            supplied=set(); system_needed=set()
            while queue:
                lib=queue.pop()
                if lib in handled: continue
                handled.add(lib)
                require(re.fullmatch(r"[A-Za-z0-9_.+-]+",lib) is not None,"invalid DT_NEEDED name")
                if lib in providers:
                    supplied.add(lib)
                    continue
                if lib in android_system:
                    system_needed.add(lib)
                    continue
                # Use the exact upstream guest library when present, not a similarly named host lib.
                choices=[(overlay,ov,"usr/lib/"+lib,"imagefs-patch"),(img,im,"usr/lib/"+lib,"imagefs"),
                         (wine,wi,"lib/"+lib,"runtime")]
                for tar,table,name,origin in choices:
                    m=resolve(table,name)
                    if m is not None:
                        add(tar,m,"host-lib/"+lib,origin+":"+name)
                        providers.add(lib)
                        supplied.add(lib)
                        break
                else: missing.add(lib)
            output={"schema":1,"source":ref["source"],"kind":"wine-version-only","files":list(entries.values()),
                    "unresolvedNeeded":sorted(missing),"suppliedNeeded":sorted(supplied),"androidSystemNeeded":sorted(system_needed),"note":"Android system dependencies still require actual device linker verification. No XServer/graphics/game execution."}
            (out/"manifest.json").write_text(json.dumps(output,indent=2)+"\n")
            print("Loader probe",len(entries),"ELFs; unresolved:",sorted(missing),"; supplied:",sorted(supplied),"; Android system:",sorted(system_needed))

if __name__=="__main__":
    main(*map(pathlib.Path,sys.argv[1:]))
