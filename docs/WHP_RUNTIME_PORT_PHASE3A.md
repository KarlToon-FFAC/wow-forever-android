# Phase 3a — matched private guest image assembly

Build the full guest root using the exact pinned upstream ImageFS and its patch archive, then mount the already patched Proton 10 runtime at opt/proton-10.0-34-arm64ec. Keep the verified prefix template separate; no live ImageFS, shared Proton, account state or game files are touched. Normalize guest absolute symlinks to root-relative links, reject archive traversal and non-directory ancestors, preserve runtime modes, and hash both outputs. CI exercises the actual upstream archives and publishes only the manifest. A local developer can reproduce both archives with prepare_guest_root.py.

This is not a launchable APK. Next: private Android extraction, independent official/browser prefix creation, drive mapping and bounded smoke command, then host rendering and login integration. Never advance launchAllowed based on static archive checks. Do not redistribute upstream runtime binaries until licensing is confirmed.
