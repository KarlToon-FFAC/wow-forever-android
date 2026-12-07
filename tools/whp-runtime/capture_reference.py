#!/usr/bin/env python3
"""Verify public WHP APK and inventory its runtime dependencies without installing them."""
import hashlib, json, pathlib, sys, zipfile

def require(ok, message):
    if not ok:
        raise ValueError(message)

def main(apk, src, report, lock):
    require(apk.stat().st_size == lock["source"]["apk"]["size"], "APK size mismatch")
    with apk.open("rb") as f:
        require(hashlib.file_digest(f, "sha256").hexdigest() == lock["source"]["apk"]["sha256"], "APK hash mismatch")
    with zipfile.ZipFile(apk) as z:
        names = [i.filename for i in z.infolist() if not i.is_dir()]
        require(len(names) == len(set(names)), "duplicate ZIP names")
        require(all(not pathlib.PurePosixPath(n).is_absolute() and ".." not in pathlib.PurePosixPath(n).parts and "\\" not in n for n in names), "invalid ZIP path")
        require(set(lock["required"]) <= set(names), "missing required assets: " + repr(sorted(set(lock["required"])-set(names))))
        root = src / "app/src/wehavephones/assets/wehavephones"
        def read_pinned(name):
            data = json.loads(z.read("assets/wehavephones/" + name))
            require(data == json.loads((root/name).read_text()), "APK/source mismatch: " + name)
            return data
        profile = read_pinned("wehavephones-runtime-profiles.json")
        rules = read_pinned("device-rules.json")
        require(profile["singleStageProfile"] == lock["profile"], "profile mismatch")
        p = profile["profiles"][lock["profile"]]
        expected = {"assets/"+p["layer"]["asset"]: p["layer"]["sha256"]}
        for row in p["ntdll"] + p["files"]:
            key = "assets/wehavephones/" + row["asset"]
            require(key not in expected or expected[key] == row["sha256"], "conflicting hashes")
            expected[key] = row["sha256"]
        large = json.loads((src/"scripts/large-assets.json").read_text())
        for row in large["assets"]:
            if row["group"] == "apk":
                expected[row["path"].removeprefix("app/src/main/")] = row["sha256"]
        require(set(expected) <= set(names), "missing runtime dependency: " + repr(sorted(set(expected)-set(names))))
        optional_missing = []
        for d in rules["drivers"].values():
            if d.get("asset") and d.get("sha256"):
                key = "assets/" + d["asset"]
                if key in names:
                    expected[key] = d["sha256"]
                else:
                    optional_missing.append(key)
        rows = []
        for name in sorted(names):
            if name not in expected and name not in lock["required"] and not name.startswith(tuple(lock["prefixes"])):
                continue
            with z.open(name) as f:
                digest = hashlib.file_digest(f,"sha256").hexdigest()
            if name in expected:
                require(digest == expected[name], "component hash mismatch: " + name)
            rows.append({"path":name,"bytes":z.getinfo(name).file_size,"sha256":digest,"independent_upstream_hash":name in expected})
        result = {"source":lock["source"],"profile":lock["profile"],"wineVersion":p["wineVersion"],"deviceRulesVersion":rules["rulesVersion"],"files":rows,"optionalDriverAssetsMissing":optional_missing,"scope":"Reference only; no host ABI/device validation"}
        report.write_text(json.dumps(result,indent=2)+"\n")
        print("Verified",len(rows),"assets;",sum(r["independent_upstream_hash"] for r in rows),"independent component hashes")
        print("Optional driver assets absent:",optional_missing)

if __name__ == "__main__":
    apk,src,report,lock = map(pathlib.Path,sys.argv[1:])
    main(apk,src,report,json.loads(lock.read_text()))
