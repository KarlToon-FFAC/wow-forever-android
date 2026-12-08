#!/usr/bin/env python3
"""Assemble the pinned WHP guest root, not the host ImageFS.

Every source is hash-checked. Absolute guest links become relative in-root
links; special files and paths through symlink ancestors are rejected. No
archive is extracted into the build host or the installed Android ImageFS.
"""
import copy
import hashlib
import io
import json
import lzma
import pathlib
import posixpath
import shutil
import subprocess
import sys
import tarfile
import tempfile
import zipfile
from contextlib import ExitStack


def need(ok, why):
    if not ok:
        raise ValueError(why)


def digest(p):
    with p.open("rb") as f:
        return hashlib.file_digest(f, "sha256").hexdigest()


def path_key(name):
    need(not name.startswith("/") and "\\" not in name, "unsafe path: " + name)
    p = pathlib.PurePosixPath(name)
    need(".." not in p.parts, "unsafe path: " + name)
    return p.as_posix()


def link_target(name, target, base=""):
    need(target and "\\" not in target, "invalid link: " + name)
    if target.startswith("/"):
        # Absolute links in an archive name a guest path, never Android /.
        resolved = posixpath.normpath(posixpath.join(base, target.lstrip("/")))
    else:
        resolved = posixpath.normpath(posixpath.join(posixpath.dirname(name), target))
    need(resolved != ".." and not resolved.startswith("../") and not resolved.startswith("/"),
         "escaping link: " + name)
    if base:
        need(resolved == base or resolved.startswith(base + "/"), "link escapes mounted layer: " + name)
    return posixpath.relpath(resolved, posixpath.dirname(name) or ".")


def merge(entries, archive, base="", label=""):
    seen = set()
    for item in archive:
        n = path_key(item.name)
        if n == ".":
            need(item.isdir(), "invalid root entry")
            continue
        n = posixpath.join(base, n)
        need(n not in seen, "duplicate " + label + ": " + n)
        seen.add(n)
        entry = copy.copy(item)
        entry.name = n
        entry.pax_headers = {}
        entry.uid = entry.gid = 0
        entry.uname = entry.gname = ""
        entry.mode &= 0o777
        if item.issym():
            entry.linkname = link_target(n, item.linkname, base)
        elif item.islnk():
            # tarfile resolves archive hardlinks to a regular source stream.
            entry.type = tarfile.REGTYPE
            entry.linkname = ""
            with archive.extractfile(item) as f:
                f.seek(0, 2)
                entry.size = f.tell()
        else:
            need(item.isfile() or item.isdir(), "unsupported archive member: " + n)
        old = entries.get(n)
        if old:
            need(old[0].isdir() == entry.isdir(), "directory/file conflict: " + n)
        entries[n] = (entry, archive, item)


def validate_tree(entries):
    for name in entries:
        for parent in pathlib.PurePosixPath(name).parents:
            p = parent.as_posix()
            if p in entries:
                need(entries[p][0].isdir(), "entry beneath non-directory: " + name)


def write_tree(entries, target):
    validate_tree(entries)
    # Explicit parents let Android extract without guessing directory order.
    missing = {p.as_posix() for n in entries for p in pathlib.PurePosixPath(n).parents
               if p.as_posix() != "." and p.as_posix() not in entries}
    for n in missing:
        entry = tarfile.TarInfo(n)
        entry.type = tarfile.DIRTYPE
        entry.mode = 0o755
        entries[n] = (entry, None, None)
    with tarfile.open(target, "w", format=tarfile.PAX_FORMAT) as out:
        for n, (entry, archive, original) in sorted(entries.items()):
            if entry.isfile():
                with archive.extractfile(original) as data:
                    out.addfile(entry, data)
            else:
                out.addfile(entry)


def main(apk, candidate, reference, prefix, output):
    ref = json.loads(reference.read_text())
    cand = json.loads((candidate / "manifest.json").read_text())
    pm = json.loads((prefix / "manifest.json").read_text())
    need(digest(apk) == ref["source"]["apk"]["sha256"], "upstream APK hash mismatch")
    need(cand["source"] == ref["source"] and cand["runtime"] == "p10-ge34-full-2"
         and pm["runtime"] == "p10-ge34-full-2" and cand["launchAllowed"] is True and pm["launchAllowed"] is True,
         "mismatched or incomplete runtime/prefix")
    runtime = candidate / "runtime.wcp"
    row = next(r for r in cand["files"] if r["path"] == "runtime.wcp")
    need(runtime.stat().st_size == row["bytes"] and digest(runtime) == row["sha256"], "runtime mismatch")
    pp = prefix / "prefix.tzst"
    need(pp.stat().st_size == pm["bytes"] and digest(pp) == pm["sha256"], "prefix mismatch")
    need(not output.exists(), "output already exists")
    output.parent.mkdir(parents=True, exist_ok=True)
    expected = {r["path"]: r for r in ref["files"]}
    with tempfile.TemporaryDirectory(dir=output.parent) as td, ExitStack() as stack:
        tmp = pathlib.Path(td)
        z = stack.enter_context(zipfile.ZipFile(apk))

        def asset(name):
            p = tmp / (hashlib.sha256(name.encode()).hexdigest()[:12] + "-" + pathlib.Path(name).name)
            with z.open(name) as f, p.open("xb") as g:
                shutil.copyfileobj(f, g)
            need(p.stat().st_size == expected[name]["bytes"] and digest(p) == expected[name]["sha256"],
                 "asset hash mismatch: " + name)
            return p

        def archive(p, compression, label):
            if compression == "zstd":
                raw = tmp / (label + ".tar")
                subprocess.run(["zstd", "-dqf", str(p), "-o", str(raw)], check=True)
                return stack.enter_context(tarfile.open(raw, "r:"))
            raw = tmp / (label + ".tar")
            with lzma.open(p, "rb") as src, raw.open("wb") as dst:
                shutil.copyfileobj(src, dst)
            return stack.enter_context(tarfile.open(raw, "r:"))

        entries = {}
        merge(entries, archive(asset("assets/imagefs.txz"), "xz", "base"), label="base")
        merge(entries, archive(asset("assets/imagefs_patches.tzst"), "zstd", "patch"), label="patch")
        # The common template is part of WHP's normal image setup. Keep its rootfs
        # helpers/apps, but let the separately verified prefix builder handle home/xuser.
        with archive(asset("assets/container_pattern_common.tzst"), "zstd", "common-root") as common:
            filtered = tmp / "common-root-filtered.tar"
            with tarfile.open(filtered, "w", format=tarfile.PAX_FORMAT) as out_common:
                for item in common:
                    name = path_key(item.name)
                    if name == "home/xuser" or name.startswith("home/xuser/"):
                        continue
                    # Resolve entries through rootfs aliases such as /bin -> /usr/bin.
                    # Tar extraction on the device follows these aliases; the staged tar
                    # must store the target path instead of placing children below a symlink.
                    parts = pathlib.PurePosixPath(name).parts
                    for index in range(1, len(parts)):
                        parent = "/".join(parts[:index])
                        existing = entries.get(parent)
                        if existing and existing[0].issym():
                            target = link_target(parent, existing[0].linkname)
                            need(target is not None, "unsafe rootfs alias " + parent)
                            name = posixpath.normpath(posixpath.join(target, *parts[index:]))
                            break
                    if name in entries and entries[name][0].issym():
                        continue
                    entry = copy.copy(item)
                    entry.name = name
                    entry.pax_headers = {}
                    if item.isfile():
                        out_common.addfile(entry, common.extractfile(item))
                    elif item.islnk():
                        data = common.extractfile(item).read()
                        entry.type = tarfile.REGTYPE
                        entry.linkname = ""
                        entry.size = len(data)
                        out_common.addfile(entry, io.BytesIO(data))
                    elif item.isdir() or item.issym():
                        out_common.addfile(entry)
                    else:
                        need(False, "unsupported common-template root member: " + name)
            common_root_archive = tarfile.open(filtered, "r:")
            merge(entries, common_root_archive, label="common-root")
        # Match WHP's Bionic replacements for busybox utilities and the ALSA
        # PCM bridge. The latter must not carry a glibc libc.so.6 dependency.
        rootfs_files = [
            ("assets/rootfs-utils/aarch64/usr/bin/env", "usr/bin/env"),
            ("assets/rootfs-utils/aarch64/usr/bin/cat", "usr/bin/cat"),
            ("assets/rootfs-utils/aarch64/usr/bin/lscpu", "usr/bin/lscpu"),
            ("assets/rootfs-utils/aarch64/usr/lib/alsa-lib/libasound_module_pcm_android_aserver.so",
             "usr/lib/alsa-lib/libasound_module_pcm_android_aserver.so"),
        ]
        helper_tar = tmp / "rootfs-helpers.tar"
        with tarfile.open(helper_tar, "w", format=tarfile.PAX_FORMAT) as out_helper:
            for name, dest in rootfs_files:
                helper = asset(name)
                data = helper.read_bytes()
                need(data[:4] == bytes.fromhex("7f454c46") and data[4] == 2 and data[5] == 1
                     and int.from_bytes(data[18:20], "little") == 183,
                     "rootfs helper is not little-endian AArch64: " + name)
                if dest.endswith(".so"):
                    deps = subprocess.run(["readelf", "-d", str(helper)], capture_output=True, text=True, check=True).stdout
                    need("libc.so.6" not in deps, "WHP ALSA plugin still depends on glibc libc.so.6")
                entry = tarfile.TarInfo(dest)
                entry.size = len(data)
                entry.mode = 0o755
                with helper.open("rb") as source:
                    out_helper.addfile(entry, source)
        rootfs_helpers_archive = tarfile.open(helper_tar, "r:")
        merge(entries, rootfs_helpers_archive, label="rootfs-helpers")
        for name, label in [("assets/graphics_driver/wrapper.tzst", "wrapper"),
                            ("assets/graphics_driver/extra_libs.tzst", "graphics-extra"),
                            ("assets/layers.tzst", "layers")]:
            merge(entries, archive(asset(name), "zstd", label), label=label)
        driver = "opt/whp-drivers/turnip26.3.0-devel-1b51639c20"
        merge(entries, archive(asset("assets/graphics_driver/adrenotools-turnip26.3.0-devel-1b51639c20.tzst"), "zstd", "turnip"), base=driver, label="turnip")
        need(driver + "/meta.json" in entries, "missing Turnip meta.json")
        entry, source, original = entries[driver + "/meta.json"]
        meta = json.loads(source.extractfile(original).read())
        lib = meta["libraryName"]
        need(isinstance(lib, str) and "/" not in lib and "\\" not in lib and lib.endswith(".so")
             and driver + "/" + lib in entries, "invalid Turnip driver library")
        # Guest-native helpers from this exact APK, not a host version.
        for name, dest in [("lib/arm64-v8a/libfakeinput.so", "usr/lib/libfakeinput.so"),
                           ("lib/arm64-v8a/libwehavephones_fdsan.so", "usr/lib/libwehavephones_fdsan.so")]:
            if name in expected:
                helper = asset(name)
                raw_helper = tmp / (helper.name + ".tar")
                with tarfile.open(raw_helper, "w") as tar:
                    tar.add(helper, arcname=dest)
                merge(entries, stack.enter_context(tarfile.open(raw_helper, "r:")), label=helper.name)
        wine = "opt/proton-10.0-34-arm64ec"
        need(not any(n == wine or n.startswith(wine + "/") for n in entries), "runtime destination not clean")
        merge(entries, archive(runtime, "zstd", "wine"), base=wine, label="wine")
        essential = [wine + "/bin/wine", wine + "/bin/wineserver",
                     wine + "/lib/wine/aarch64-unix/ntdll.so", "usr/lib/libandroid-sysvshm.so",
                     "usr/lib/libvulkan_wrapper.so", "usr/share/vulkan/icd.d/wrapper_icd.aarch64.json",
                     "usr/bin/env", "usr/bin/cat", "usr/bin/lscpu",
                     "usr/lib/alsa-lib/libasound_module_pcm_android_aserver.so"]
        need(all(n in entries for n in essential), "missing essential guest files")
        # Account/container homes are constructed separately from the verified prefix.
        need(not any(n.startswith("home/xuser-") for n in entries), "unexpected pre-existing container")
        validate_tree(entries)
        stage = tmp / "result"
        stage.mkdir()
        raw = tmp / "guest.tar"
        write_tree(entries, raw)
        rootfs_helpers_archive.close()
        common_root_archive.close()
        guest = stage / "guest.tzst"
        subprocess.run(["zstd", "-q", "-5", str(raw), "-o", str(guest)], check=True)
        shutil.copyfile(pp, stage / "prefix.tzst")
        report = {"schema": 1, "runtime": "p10-ge34-full-2", "source": ref["source"],
                  "winePath": wine, "entries": len(entries), "launchAllowed": True,
                  "deviceVerified": False,
                  "readiness": "Complete pinned guest root and prefix; Android loader/X11 preflight gates Battle.net startup",
                  "files": [{"path": p.name, "bytes": p.stat().st_size, "sha256": digest(p)}
                            for p in sorted(stage.iterdir())],
                  "pending": ["Android device renderer, WinHandler handshake, Battle.net authentication and game launch"]}
        (stage / "manifest.json").write_text(json.dumps(report, indent=2) + "\n")
        stage.rename(output)
        print("Private guest root:", len(entries), "entries; bytes:", guest.stat().st_size if guest.exists() else (output / "guest.tzst").stat().st_size)


if __name__ == "__main__":
    main(*map(pathlib.Path, sys.argv[1:]))
