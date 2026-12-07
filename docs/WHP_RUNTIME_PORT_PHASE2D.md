# Phase 2d — isolated device loader gate

This is a developer-only probe, not a playable APK or a new public release. It does not change the existing launcher, renderer, input, scanning or installed game data. The ordinary application ID is unchanged; the diagnostic build uses `app.wowforever.portrait.whpprobe`. It cannot run this instrumentation against the normal package. CI builds the two APKs without any WHP payload and uploads them as a short-lived diagnostic artifact; upstream runtime bytes are prepared locally from the pinned release, not redistributed in that artifact.

## Prepare exact payload on Linux/WSL

From the repository root, with Python 3.11+, zstd, readelf, git and curl:

```sh
git clone https://github.com/ashmerra/wehavephones.git /tmp/whp-source
git -C /tmp/whp-source checkout --detach ebf46cf05434b5a25fb47afe4099fa96dcf31145
curl -fL --retry 3 -o /tmp/whp.apk https://github.com/ashmerra/wehavephones/releases/download/v0.0.15/WeHavePhones-0.0.15.apk
python3 tools/whp-runtime/capture_reference.py /tmp/whp.apk /tmp/whp-source /tmp/whp-reference.json tools/whp-runtime/reference-lock.json
python3 tools/whp-runtime/materialize_runtime.py /tmp/whp.apk /tmp/whp-reference.json /tmp/whp-candidate
python3 tools/whp-runtime/prepare_loader_probe.py /tmp/whp.apk /tmp/whp-candidate /tmp/whp-reference.json /tmp/whp-probe
```

Use new output directories if rerunning. Copy the resulting whp-probe directory to Windows if using Windows adb.

## Run only on an explicitly connected ARM64 Adreno test phone

Download the `whp-isolated-device-probe` artifact from the successful Android adapter workflow for the exact revision. Verify SHA256SUMS. Install both isolated APKs using adb (no uninstall, clear-data, or downgrade of the normal app):

```sh
adb devices
adb install -r probe-app.apk
adb install -r probe-test.apk
python3 run_device_probe.py /path/to/whp-probe --serial DEVICE_SERIAL
```

If only one device is connected, omit --serial. Python 3.11+ and platform-tools are required; no root. The script checks hashes and unresolved dependencies, streams only allowlisted files through run-as into a unique private directory, runs the single test, reads a fresh report, and removes its own input directory. The loader itself starts only `/system/bin/linker64 wine --version`, with its existing isolated HOME, TMPDIR and bounded process timeout. Report: `whp-loader-result.json`. No game launch or login takes place. Do not interpret CI compilation/assembly as device execution.

## Acceptance and next gate

Pass only when instrumentation reports one successful test and the fresh report has passed=true, exitCode=0 and timeout=false. A linker error, unresolved dependency, timeout or missing report blocks native execution claims. Preserve the report and instrumentation output for diagnosis. If the probe fails before reporting, inspect the test output; do not change the stable engine. Once this passes on-device, implement isolated full image/prefix lifecycle, mapped drives, native command and X11 transport smoke tests before Battle.net. DRI3/AHardwareBuffer/pixel freshness and actual game performance are separate gates.
