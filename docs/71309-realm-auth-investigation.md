# 71309 / CN ARM64 Realm authentication investigation

## Evidence and scope
- 2026-12-07: PC 71309 succeeds; Android ARM64 71309 reaches Battle.net logon, account credentials, realm list/join and connected socket, then Realm authentication returns 2147483891 (0x800000F3 / 243) twice. 71139 fails earlier (309). No user logs or credentials are committed.
- [ForeverCore 71309 commit](https://github.com/Karrz1/ForeverCore/commit/0b3aaea353a95452f016c02b67f7b67d7b21f56d): server-side build acceptance and protocol adaptation, not a client fix for official servers. Do not alter authentication, integrity checks or platform identity.
- [Proton report](https://github.com/ValveSoftware/Proton/issues/10157#issuecomment-7447576173): ARM64 dispatcher fix resolves startup crash/hang, not demonstrated to fix 243. Region not specified.
- [WeHavePhones #47](https://github.com/ashmerra/wehavephones/issues/47): prior CN ARM64 243 incident, community reports recovery without launcher fix.
- [jaredgei releases](https://github.com/jaredgei/wow-forever-android/releases): 2.4.8 Taiwan portal correction, 2.4.9-rc1 cursor fix; neither is a confirmed CN 71309 fix.

## Plan
A. Fix a concrete local weakness: CN patch metadata must match CN, do not select US/first row on missing CN. Compare CDN key as well as build key/version. Require complete CN metadata. Same-version repair re-queries official patch table and verifies binaries against the official install manifest; only mismatches are downloaded. Require the ARM64 executable to be in the manifest. No changes to client authentication, Wine, GPU, addons or user configuration. This is a candidate repair for version/file mismatch, not a proven fix for 243.
B. If all files match and 243 repeats, compare official ARM64 using WeHavePhones/Battle.net installer or native Windows ARM64 on the same region, version and account (one at a time). PC x64 success is not equivalent to ARM64 success. If another launcher works, compare runtime and install manifests before any further change. If official ARM64 fails, report to official support; no attempt to bypass authentication.
C. Runtime investigation only if an A/B establishes launcher/runtime-specific behavior. No speculative dispatcher changes or bundled runtime swap for the current symptoms.

## Device test (test pre-release only)
1. Keep the existing APK and game data. Install the signed portrait test APK over existing version if Android accepts it; do not uninstall on signature mismatch.
2. Keep region CN and game build 71309 (or current official version if it has changed). From launcher click 校验修复客户端. If official version differs, update via launcher first. Do not roll back.
3. Collect Download/WoWForever/logs/repair-client.log (contains public manifest keys, counts, status). If the directory is not writable the app may use its private fallback. No full game download intended.
4. Launch once with unchanged login/driver settings. Record result. If 243 repeats, exit normally; send only the new Connection.log and repair-client.log, redact account names, tokens, private IPs. Do not post raw URL bridge logs publicly.
5. Success gate: official manifest verification and successful character selection/world entry; relaunch twice, no regression to portrait controls. Matching hashes alone are not authentication success.

## CI / release
Separate branch, existing debug signing and version-code sequence; experimental tag, always pre-release, never latest. Unit tests and assembleModernDebug are required before publication. Do not merge automatically.
