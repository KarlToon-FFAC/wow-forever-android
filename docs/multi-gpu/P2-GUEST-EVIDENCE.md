# P2-D2: run-scoped guest evidence
Baseline 383c5ac (existing P2-D side-by-side APK). CI 47498725372/source job 145607655734 succeeded in rebuilding Mali DXVK; guest APK in progress at review.
- New random run UUID is stored in private diagnostic directory and container metadata, passed in final Bionic environment and echoed by the Windows test. Previous reports cleared before launch.
- Actual ProcessHelper termination callback records run UUID + exit status in an atomically renamed per-run file. Stale report/exit, nonzero exit, missing report/exit, missing candidate DLL/FL/texture samples cannot become PASS. Preflight and component hashes included in copied report. No gameplay gate changes.
- Diagnostic-only launch package guard at Bionic exec. Other containers unchanged.
- CI component workflow now also triggers when Guest UI/launcher/test sources change; avoids validating only the raw APK after a diagnostic code change.
- Tests cover missing/nonzero/mismatched exit, stale run identity, missing report and prior format/feature cases. Build and real device callback lifecycle remain required. Host exit code is Wine process status, not a substitute for verifying driver logs, presentation, or game compatibility.
- Remaining: first-time prefix initialization and watchdog/cleanup on real device, actual G: DLL resolution, DXVK/Wrapper errors, present; Maleoon 1.2 remains separate.
