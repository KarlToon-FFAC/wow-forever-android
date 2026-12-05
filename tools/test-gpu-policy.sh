#!/usr/bin/env bash
set -euo pipefail
root="$(cd "$(dirname "$0")/.." && pwd)"
tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT
kotlinc "$root/app/src/main/java/app/gamenative/ui/screen/wow/WowGraphicsBackends.kt" \
  "$root/tools/tests/GpuPolicySmoke.kt" -include-runtime -d "$tmp/smoke.jar"
java -jar "$tmp/smoke.jar"
