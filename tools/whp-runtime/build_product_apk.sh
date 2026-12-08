#!/usr/bin/env bash
# Use a verified, locally generated guest bundle. No installed app files are read.
set -euo pipefail
if [[ $# -lt 1 || $# -gt 2 ]]; then echo "usage: $0 /path/to/generated/whp-guest [full|update]" >&2; exit 2; fi
bundle="$(realpath "$1")"
mode="${2:-full}"
[[ "$mode" == full || "$mode" == update ]] || exit 2
cd "$(git rev-parse --show-toplevel)"
dest=app/src/main/assets/whp-guest
[[ ! -e "$dest" ]] || { echo "Refusing to overwrite $dest" >&2; exit 1; }
python3 - "$bundle" <<'PY'
import hashlib, json, pathlib, sys
p = pathlib.Path(sys.argv[1])
m = json.loads((p / "manifest.json").read_text())
assert m["runtime"] == "p10-ge34-full-2" and m["launchAllowed"] is True and m["deviceVerified"] is False and m["source"] == json.loads(pathlib.Path("tools/whp-runtime/reference-lock.json").read_text())["source"]
assert len(m["files"]) == 2 and {x["path"] for x in m["files"]} == {"guest.tzst", "prefix.tzst"}
for x in m["files"]:
    file = p / x["path"]
    assert file.is_file() and not file.is_symlink() and file.stat().st_size == x["bytes"]
    with file.open("rb") as f:
        assert hashlib.file_digest(f, "sha256").hexdigest() == x["sha256"]
PY
mkdir "$dest"
trap 'rm -rf "$dest"' EXIT
cp "$bundle/manifest.json" "$dest/"
if [[ "$mode" == full ]]; then
    cp "$bundle"/{guest.tzst,prefix.tzst} "$dest/"
else
    # The signed update carries the same manifest, not executable runtime archives.
    printf 'reuse installed WHP runtime only\n' > "$dest/reuse-only"
fi
# Retry only transient repository throttling/outages; deterministic compiler/test errors fail immediately.
run_gradle_with_retry() {
    local attempt=1 status log
    while (( attempt <= 3 )); do
        log="$(mktemp)"
        set +e
        ./gradlew --no-daemon -PwhpProbeIsolated=true "$@" 2>&1 | tee "$log"
        status=${PIPESTATUS[0]}
        set -e
        if (( status == 0 )); then
            rm -f "$log"
            return 0
        fi
        if (( attempt < 3 )) && grep -Eqi \
            'status code 429|Too Many Requests|status code 5[0-9][0-9]|temporarily unavailable|connection reset|read timed out' "$log"; then
            echo "Transient Maven/repository failure (attempt $attempt/3); retrying Gradle after $((attempt * 20))s." >&2
            rm -f "$log"
            sleep $((attempt * 20))
            attempt=$((attempt + 1))
            continue
        fi
        rm -f "$log"
        return "$status"
    done
    return 1
}

# Build the one-shot ARM64 X11 client against Android's native loader.
"${ANDROID_HOME:?ANDROID_HOME required}/ndk/27.3.13750724/toolchains/llvm/prebuilt/linux-x86_64/bin/aarch64-linux-android29-clang" \
    -O2 -Wall -Wextra -Werror tools/whp-runtime/x11_probe.c -ldl -o "$dest/x11-probe"
if [[ "$mode" == full ]]; then
    run_gradle_with_retry :app:testModernDebugUnitTest \
        --tests 'app.gamenative.ui.screen.wow.auth.WhpRuntimeStoreTest' \
        --tests 'app.gamenative.ui.screen.wow.auth.WhpGuestRootTest' \
        --tests 'app.gamenative.ui.screen.wow.auth.WhpSessionLogTest' \
        :app:assembleModernDebug
else
    # Full and update APKs are assembled in the same job. Clear app intermediates
    # so Gradle cannot retain full-runtime assets from the previous merge/package.
    run_gradle_with_retry :app:clean
    run_gradle_with_retry :app:assembleModernDebug
fi
echo "Experimental APK: app/build/outputs/apk/modern/debug/app-modern-debug.apk"
