#!/usr/bin/env python3
import argparse
import contextlib
import hashlib
import io
import json
import pathlib
import subprocess
import tarfile
import tempfile
import unittest
from unittest.mock import patch

import run_device_probe as probe


class DeviceProbeTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.root = pathlib.Path(self.tmp.name) / "probe"
        self.root.mkdir()
        self.manifest = {"schema": 1, "kind": "wine-version-only",
                         "unresolvedNeeded": [], "files": []}
        for name in ("wine/bin/wine", "wine/lib/wine/aarch64-unix/ntdll.so"):
            p = self.root / name
            p.parent.mkdir(parents=True, exist_ok=True)
            data = name.encode()
            p.write_bytes(data)
            self.manifest["files"].append({"path": name, "bytes": len(data),
                                           "sha256": hashlib.sha256(data).hexdigest()})
        self.save()
        self.args = argparse.Namespace(payload=self.root, adb="adb", serial="serial",
                                       output=self.root.parent / "report.json")

    def save(self):
        (self.root / "manifest.json").write_text(json.dumps(self.manifest))

    def test_payload_and_fail_closed(self):
        self.assertEqual(3, len(probe.validate(self.root)))
        self.manifest["unresolvedNeeded"] = ["libmissing.so"]
        self.save()
        with self.assertRaisesRegex(ValueError, "unresolved"):
            probe.validate(self.root)
        self.manifest["unresolvedNeeded"] = []
        self.manifest["files"][0]["path"] = "wine/../outside"
        self.save()
        with self.assertRaisesRegex(ValueError, "invalid"):
            probe.validate(self.root)

    def test_rejects_tampering(self):
        (self.root / "wine/bin/wine").write_bytes(b"changed")
        with self.assertRaisesRegex(ValueError, "mismatch"):
            probe.validate(self.root)

    def fake_run(self, instrument_output, report, package_present=True):
        calls = []
        def fake(cmd, **kwargs):
            self.assertEqual(["adb", "-s", "serial", "shell", "-T"], cmd[:5])
            remote = cmd[-1]
            calls.append(remote)
            if remote.startswith("pm path "):
                self.assertIn(remote.removeprefix("pm path "), (probe.PACKAGE, probe.TEST))
                stdout = b"package:/data/app/probe.apk" if package_present else b""
            elif remote.startswith("am instrument "):
                self.assertIn(probe.TEST + "/androidx.test.runner.AndroidJUnitRunner", remote)
                self.assertIn("-e whpProbeToken ", remote)
                stdout = instrument_output
            else:
                self.assertTrue(remote.startswith("run-as " + probe.PACKAGE + " "))
                stdout = b""
                if "tar -xf" in remote:
                    with tarfile.open(fileobj=kwargs["stdin"], mode="r:") as tar:
                        self.assertEqual(set(probe.validate(self.root)), set(tar.getnames()))
                if "cat files/whp-loader-probe/" in remote:
                    if report is None:
                        return subprocess.CompletedProcess(cmd, 1, b"", b"missing")
                    stdout = json.dumps(report).encode()
            return subprocess.CompletedProcess(cmd, 0, stdout, b"")
        with patch.object(probe.subprocess, "run", side_effect=fake), contextlib.redirect_stdout(io.StringIO()):
            result = probe.run(self.args)
        return result, calls

    def test_success_needs_real_result_and_one_test(self):
        report = {"passed": True, "exitCode": 0, "timeout": False}
        result, calls = self.fake_run(b"OK (1 test)", report)
        self.assertTrue(result)
        self.assertEqual(report, json.loads(self.args.output.read_text()))
        self.assertIn("rm -f files/whp-loader-probe/last-result.json", calls[-4])
        self.assertIn("rm -rf files/whp-probe-input-", calls[-1])
        self.assertFalse(self.fake_run(b"OK (0 tests)", report)[0])
        self.assertFalse(self.fake_run(b"OK (1 test)", {**report, "timeout": True})[0])

    def test_missing_package_or_report_fails(self):
        with self.assertRaisesRegex(RuntimeError, "Install"):
            self.fake_run(b"", None, False)
        with self.assertRaisesRegex(RuntimeError, "No fresh"):
            self.fake_run(b"OK (1 test)", None)


if __name__ == "__main__":
    unittest.main()
