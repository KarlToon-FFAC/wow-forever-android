# Phase 3c — private Wine command smoke

The isolated diagnostic APK supports a second opt-in instrumentation test. Generate the phase 3a guest bundle using the pinned reference, materialized candidate and prepared prefix:

```sh
python3 tools/whp-runtime/prepare_prefix.py /tmp/whp-candidate /tmp/whp-prefix
python3 tools/whp-runtime/prepare_guest_root.py /tmp/whp.apk /tmp/whp-candidate /tmp/whp-reference.json /tmp/whp-prefix /tmp/whp-guest
python3 run_device_probe.py /path/to/whp-guest --guest --output whp-guest-result.json
```

Run the version-only gate first (phase 2d). Both APKs must come from the same successful diagnostic build. The second test installs the shared private guest and two independent prefixes, then executes `wine cmd.exe /d /c echo WHP_PREFIX_READY` in the official diagnostic prefix. No login, no game file mapping, no global process kill. The environment is derived from the upstream ARM64EC launch contract, with private absolute HOME/WINEPREFIX, matching libraries and explicit FEX bridge. Wineserver shutdown is scoped to the private prefix. A fresh report and sentinel are required for success. This is not an X11, DRI3, Vulkan, Battle.net, pixel scan or frame-rate validation. The complete product launch path remains gated by actual device ABI and rendering evidence.
