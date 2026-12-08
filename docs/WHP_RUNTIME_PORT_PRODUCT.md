# WHP portrait experimental product candidate

The integrated developer APK (application ID app.wowforever.portrait.whpprobe) embeds its verified guest bundle. Its launch branch reuses the original XServer and portrait controls, maps only an existing game directory as G:, and uses separate official/browser prefixes. No runtime code is loaded from Downloads. First launch stages and verifies the bundle, then installs it into the private runtime. Existing versions are never silently overwritten. No normal application ID or existing game installation is removed. Diagnostic APKs without this payload are not product APKs.

The reference workflow generates the runtime from pinned ashmerra/wehavephones release v0.0.15, source revision ebf46cf05434b5a25fb47afe4099fa96dcf31145. See reference-lock.json and runtime-manifest.json for provenance. Local integrated build: bash tools/whp-runtime/build_product_apk.sh /path/to/verified/whp-guest after compiling the existing browser login bridge. No public release is made by this experimental workflow. Third-party notices/source obligations must be reviewed before a public release.

Official mode uses the CN installer and WHP CEF flags, but registration of an existing game and actual Play/login remain device gates. Do not click install/update of the game. Browser mode uses the existing ARM64 bridge. The pinned Turnip driver is staged separately and selected with the upstream environment contract; system Vulkan remains a configuration fallback. Common WinHandler/WFM/explorer helper candidates and native D3D12 overlay are assembled without replacing core Wine DLLs. Native graphics transport, actual WinHandler interoperability, driver stability, D3D12 and performance parity are still unverified. CI build is not device certification.


### Direct native launch compatibility (experimental only)
The pinned WHP launcher directly executes its verified private Wine ELF with targetSdk 28. The isolated debug APK matches this contract; normal portrait builds remain targetSdk 36, and experimental release variants are disabled. This intentionally opts into legacy Android compatibility behavior for a device test, not a production security baseline. Both synchronous probes and session processes use the same direct argv and guest working directory. On loader failure, version-only diagnostic profiles without preloads and with additional runtime library paths are logged; neither is used for authentication or gameplay. Existing guest archives, prefixes and game data are preserved. Device execution is still a required gate.


### Integrated APK delivery
Normal pushes build the complete isolated APK only. The integrated build runs the focused guest/socket/log unit tests with the same isolated target SDK before uploading the APK. The separate adapter/probe APK workflow remains available via manual workflow dispatch; it is not part of routine delivery. GitHub Actions wraps artifacts in ZIP archives. No automatic public release is created.
