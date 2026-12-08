#!/usr/bin/env python3
"""Build an isolated WHP candidate from the verified upstream APK, never the host runtime."""
import hashlib
import io
import json
import pathlib
import re
import shutil
import subprocess
import sys
import tarfile
import tempfile
import zipfile

def need(ok, reason):
    if not ok:
        raise ValueError(reason)

def digest(path):
    with path.open("rb") as f:
        return hashlib.file_digest(f, "sha256").hexdigest()

def safe(name):
    p = pathlib.PurePosixPath(name)
    need(not p.is_absolute() and ".." not in p.parts and "\\" not in name and bool(p.parts), "unsafe path: " + name)
    return p.as_posix()

def repack(original, output, patches):
    """Replace only explicit runtime regular files. Keep all other members and metadata."""
    with tempfile.TemporaryDirectory() as tmp:
        raw = pathlib.Path(tmp)/"base.tar"
        rewritten = pathlib.Path(tmp)/"patched.tar"
        subprocess.run(["zstd", "-d", "-q", "-f", str(original), "-o", str(raw)], check=True)
        seen = set()
        applied = set()
        info = {"i386Files":0,"arm64Files":0,"prefixPacks":[]}
        with tarfile.open(raw, "r:") as src, tarfile.open(rewritten, "w:", format=tarfile.PAX_FORMAT) as dest:
            for member in src:
                name = member.name.removeprefix("./")
                if name in ("", ".") and member.isdir():
                    dest.addfile(member)
                    continue
                name = safe(name)
                need(name not in seen, "duplicate tar member: " + name)
                seen.add(name)
                if name in patches:
                    need(member.isfile() or member.issym() or member.islnk(), "patch target not a file: " + name)
                    data = patches[name].read_bytes()
                    member.type = tarfile.REGTYPE
                    member.linkname = ""
                    member.size = len(data)
                    # Strip old PAX link/size records from a replaced target.
                    member.pax_headers = {k:v for k,v in member.pax_headers.items() if k not in ("size","linkpath")}
                    dest.addfile(member, io.BytesIO(data))
                    applied.add(name)
                else:
                    dest.addfile(member, src.extractfile(member) if member.isfile() else None)
                if member.isfile() and name.startswith("lib/wine/i386-windows/"): info["i386Files"] += 1
                if member.isfile() and name.startswith("lib/wine/aarch64-windows/"): info["arm64Files"] += 1
                if name in ("prefixPack.txz","prefixPack.tzst"): info["prefixPacks"].append(name)
            # A missing patch is an upstream layout mismatch, not permission to guess.
            need(applied == set(patches), "missing Wine patch targets: " + repr(sorted(set(patches)-applied)))
            need({"profile.json","bin/wine"} <= seen or {"profile.json","bin/wine64"} <= seen, "Wine package layout invalid")
            need(info["i386Files"] > 0 and info["arm64Files"] > 0, "missing 32-bit or ARM64 runtime")
        with tarfile.open(rewritten, "r:") as check:
            for member in check:
                name = member.name.removeprefix("./")
                if name in patches:
                    need(hashlib.sha256(check.extractfile(member).read()).hexdigest()==digest(patches[name]), "patch readback failed: "+name)
        subprocess.run(["zstd", "-q", "-f", "-5", str(rewritten), "-o", str(output)], check=True)
        return info

def main(apk, reference, output):
    ref = json.loads(reference.read_text())
    need(digest(apk)==ref["source"]["apk"]["sha256"], "APK no longer matches verified inventory")
    expected = {row["path"]: row for row in ref["files"]}
    need(not output.exists(), "refuse to replace candidate output")
    output.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(dir=output.parent) as td, zipfile.ZipFile(apk) as z:
        root=pathlib.Path(td)
        stage=root/"candidate"
        stage.mkdir()
        def copy_asset(name, target):
            safe(name); safe(target)
            row=expected[name]
            dest=stage/target
            dest.parent.mkdir(parents=True,exist_ok=True)
            need(not dest.exists(), "duplicate target: "+target)
            with z.open(name) as f, dest.open("xb") as out:
                shutil.copyfileobj(f,out)
            need(dest.stat().st_size==row["bytes"] and digest(dest)==row["sha256"], "asset changed: "+name)
            return dest
        profile_path=copy_asset("assets/wehavephones/wehavephones-runtime-profiles.json","upstream-profile.json")
        profile=json.loads(profile_path.read_text())["profiles"]["p10-ge34"]
        version=profile["wineVersion"]
        need(version=="proton-10.0-34-arm64ec", "unexpected Wine version")
        original=copy_asset("assets/"+profile["layer"]["asset"],"original.wcp")
        patches={}
        overlays=[]
        for i,row in enumerate(profile["ntdll"]+profile["files"]):
            target=row["target"].replace("{wineVersion}",version)
            name="assets/wehavephones/"+row["asset"]
            if target.startswith("opt/"+version+"/"):
                dest=safe(target.removeprefix("opt/"+version+"/"))
                need(dest.startswith("lib/wine/") or dest=="bin/wineserver","unknown Wine patch destination")
                patch=copy_asset(name,"patch-source/"+str(i)+"/"+pathlib.Path(dest).name)
                need(digest(patch)==row["sha256"],"patch hash mismatch")
                patches[dest]=patch
            elif target.startswith("container:.wine/"):
                dest=safe(target.removeprefix("container:.wine/"))
                need(dest.startswith("drive_c/"),"unknown prefix patch")
                patch=copy_asset(name,"prefix-overlay/"+dest)
                need(digest(patch)==row["sha256"],"prefix patch hash mismatch")
                overlays.append({"path":"prefix-overlay/"+dest,"target":dest,"sha256":row["sha256"]})
            else:
                raise ValueError("unknown patch destination: "+target)
        info=repack(original,stage/"runtime.wcp",patches)
        original.unlink()
        shutil.rmtree(stage/"patch-source")
        # Paired host assets remain separate. Do not install them into the live ImageFS.
        required=[
            "assets/fexcore/fexcore-2508.tzst",
            "assets/dxwrapper/dxvk-2.3.1-arm64ec-gplasync.tzst",
            "assets/dxwrapper/aarch64/dxvk-2.3.1.tzst",
            "assets/dxwrapper/vkd3d-2.14.1.tzst",
            "assets/graphics_driver/wrapper.tzst",
            "assets/graphics_driver/extra_libs.tzst",
            "assets/graphics_driver/adrenotools-turnip26.3.0-devel-1b51639c20.tzst",
            "assets/container_pattern_common.tzst",
            "assets/dxwrapper/d8vk-1.0.tzst",
            "assets/wincomponents/wincomponents.json",
            "assets/wincomponents/direct3d.tzst",
            "assets/wincomponents/vcrun2010.tzst",
            "assets/wincomponents/wmdecoder.tzst",
            "assets/winhandler/winhandler-lite.exe",
            "assets/wehavephones/device-rules.json",
        ]
        for name in required:
            copy_asset(name,"companions/"+name.removeprefix("assets/"))
        rows=[{"path":p.relative_to(stage).as_posix(),"bytes":p.stat().st_size,"sha256":digest(p)} for p in sorted(stage.rglob("*")) if p.is_file()]
        manifest={"schema":1,"runtime":"p10-ge34-full-2","wineVersion":version,"source":ref["source"],"files":rows,"prefixOverlay":overlays,
                  "wineLayout":info,"runtimePatches":sorted(patches),
                  "hostImageFsRequired":[row for row in ref["files"] if row["path"] in ("assets/imagefs.txz","assets/imagefs_patches.tzst") or row["path"].startswith("lib/arm64-v8a/")],
                  "launchAllowed":True,"deviceVerified":False,
                  "readiness":"Complete pinned guest assets and prefix; device preflight is mandatory before Battle.net launch",
                  "pending":["Android device renderer, WinHandler handshake, Battle.net authentication and game launch"]}
        (stage/"manifest.json").write_text(json.dumps(manifest,indent=2)+"\n")
        stage.rename(output)
    print("Prepared candidate:",len(rows),"files;",len(patches),"Wine patches;",len(overlays),"prefix overlays;",info)

if __name__=="__main__":
    main(*map(pathlib.Path,sys.argv[1:]))
