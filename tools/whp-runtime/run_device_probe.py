#!/usr/bin/env python3
"""Run a version-only WHP loader test in the isolated diagnostic Android app.

Input is a locally generated prepare_loader_probe.py directory; no Wine bytes
are downloaded or redistributed by this runner. Requires adb and installed
probe APK pair. Does not install, stop or modify the normal portrait app.
"""
import argparse
import hashlib
import json
import pathlib
import re
import shlex
import subprocess
import tarfile
import tempfile
import uuid

PACKAGE = "app.wowforever.portrait.whpprobe"
TEST = PACKAGE + ".test"
CLASS = "app.gamenative.WhpLoaderInstrumentedTest#exactRuntimeVersion"
PATH = re.compile(r"(wine|host-lib)/[A-Za-z0-9_.+/-]+")
DIGEST = re.compile(r"[0-9a-f]{64}")


def validate(root):
    root = root.resolve(strict=True)
    def regular(name):
        p = root
        for part in name.split("/"):
            p = p / part
            if p.is_symlink():
                raise ValueError("symlink: " + name)
        if not p.is_file():
            raise ValueError("missing file: " + name)
        return p
    manifest = regular("manifest.json")
    raw = json.loads(manifest.read_text(encoding="utf-8"))
    if raw.get("schema") != 1 or raw.get("kind") != "wine-version-only":
        raise ValueError("not a version-only loader payload")
    if raw.get("unresolvedNeeded") != []:
        raise ValueError("unresolved native dependencies: " + str(raw.get("unresolvedNeeded")))
    files = {}
    for row in raw["files"]:
        name = row["path"]
        if (not PATH.fullmatch(name) or any(x in ("", ".", "..") for x in name.split("/"))
                or name in files or not DIGEST.fullmatch(row["sha256"])):
            raise ValueError("invalid or duplicate path: " + name)
        p = regular(name)
        with p.open("rb") as f:
            digest = hashlib.file_digest(f, "sha256").hexdigest()
        if row["bytes"] <= 0 or p.stat().st_size != row["bytes"] or digest != row["sha256"]:
            raise ValueError("payload mismatch: " + name)
        files[name] = p
    if not {"wine/bin/wine", "wine/lib/wine/aarch64-unix/ntdll.so"} <= files.keys():
        raise ValueError("missing Wine loader or ntdll")
    return {"manifest.json": manifest, **files}


def validate_guest(root):
    root = root.resolve(strict=True)
    manifest = root / "manifest.json"
    if manifest.is_symlink() or not manifest.is_file():
        raise ValueError("missing guest manifest")
    data = json.loads(manifest.read_text(encoding="utf-8"))
    if (data.get("schema") != 1 or data.get("runtime") != "p10-ge34"
            or data.get("winePath") != "opt/proton-10.0-34-arm64ec"
            or data.get("launchAllowed") is not False):
        raise ValueError("not a matched private guest bundle")
    files = {}
    for row in data["files"]:
        name = row["path"]
        if name not in ("guest.tzst", "prefix.tzst") or name in files:
            raise ValueError("unexpected guest path: " + name)
        p = root / name
        if not p.is_file() or p.is_symlink() or p.stat().st_size != row["bytes"] or row["bytes"] <= 0:
            raise ValueError("guest file mismatch: " + name)
        with p.open("rb") as f:
            if hashlib.file_digest(f, "sha256").hexdigest() != row["sha256"]:
                raise ValueError("guest hash mismatch: " + name)
        files[name] = p
    if set(files) != {"guest.tzst", "prefix.tzst"}:
        raise ValueError("missing guest archive")
    return {"manifest.json": manifest, **files}


def run(args):
    guest = getattr(args, "guest", False)
    files = validate_guest(args.payload) if guest else validate(args.payload)
    test_class = "app.gamenative.WhpGuestInstrumentedTest#privatePrefixCommand" if guest else CLASS
    probe_flag = "whpGuestProbe" if guest else "whpLoaderProbe"
    adb = [args.adb] + (["-s", args.serial] if args.serial else [])

    def call(*cmd, timeout=30, stdin=None, check=True):
        return subprocess.run(adb + list(cmd), stdin=stdin, stdout=subprocess.PIPE,
                              stderr=subprocess.PIPE, timeout=timeout, check=check)

    def shell(command, **kwargs):
        return call("shell", "-T", command, **kwargs)

    def private(command, **kwargs):
        return shell("run-as " + PACKAGE + " sh -c " + shlex.quote(command), **kwargs)

    # Refuse to run if the isolated target or its instrumentation is missing.
    for package in (PACKAGE, TEST):
        if b"package:" not in shell("pm path " + package).stdout:
            raise RuntimeError("Install the isolated probe APK pair first: " + package)
    private("id")
    token = uuid.uuid4().hex
    stage = "files/whp-probe-input-" + token
    report_path = ("files/whp-runtime-port/last-guest-result.json" if guest
                   else "files/whp-loader-probe/last-result.json")
    # Staging paths are generated, not supplied as shell input by the user.
    private("mkdir -p files && mkdir " + stage)
    try:
        with tempfile.TemporaryFile() as stream:
            with tarfile.open(fileobj=stream, mode="w") as archive:
                for name, path in files.items():
                    archive.add(path, arcname=name, recursive=False)
            stream.seek(0)
            private("tar -xf - -C " + stage, stdin=stream, timeout=600 if guest else 120)
        private("rm -f " + report_path)
        result = shell("am instrument -w -r -e class " + test_class
                       + " -e " + probe_flag + " 1 -e whpProbeToken " + token
                       + " " + TEST + "/androidx.test.runner.AndroidJUnitRunner",
                       timeout=600 if guest else 120, check=False)
        output = result.stdout.decode("utf-8", errors="replace")
        print(output)
        if result.stderr:
            print(result.stderr.decode("utf-8", errors="replace"))
        report = private("cat " + report_path, check=False)
        if report.returncode:
            raise RuntimeError("No fresh loader result; inspect instrumentation output")
        data = json.loads(report.stdout)
        args.output.write_text(json.dumps(data, indent=2) + "\n", encoding="utf-8")
        print("Fresh loader report:", args.output)
        return (result.returncode == 0 and "OK (1 test)" in output
                and data.get("passed") is True and data.get("exitCode") == 0
                and data.get("timeout") is False
                and (not guest or (data.get("separatePrefixes") is True
                                   and data.get("cleanupExitCode") == 0 and data.get("cleanupTimeout") is False)))
    finally:
        private("rm -rf " + stage, check=False)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("payload", type=pathlib.Path)
    parser.add_argument("--adb", default="adb")
    parser.add_argument("--serial")
    parser.add_argument("--guest", action="store_true", help="run matched private full-prefix smoke test")
    parser.add_argument("--output", type=pathlib.Path, default=pathlib.Path("whp-loader-result.json"))
    args = parser.parse_args()
    raise SystemExit(0 if run(args) else 1)


if __name__ == "__main__":
    main()
