# 1088 recovery APK build

- Source baseline: `portrait-vc1088`
- Source commit: `562a5812702f1128ea3761fb82c74818adc99473`
- Purpose: rebuild the stable portrait/browser-login implementation after reverting the official Battle.net and WHP experiments.
- Android package ID remains `app.wowforever.portrait`.
- Keep the existing CI-generated monotonic version code (`1000 + GitHub Actions run number`) so this recovery APK can update installations made from later experimental builds without uninstalling the app.
- This build is a prerelease candidate pending device validation; do not replace the historical 1088 release.
