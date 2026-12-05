#!/usr/bin/env bash
set -euo pipefail
root="$(cd "$(dirname "$0")/.." && pwd)"
tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT
src="$root/app/src/main/java/app/gamenative/ui/screen/wow"
kotlinc "$src/WowGraphicsBackends.kt" "$src/RawVulkanProtocol.kt" "$root/tools/tests/RawVulkanSmoke.kt" \
  -include-runtime -d "$tmp/smoke.jar"
java -jar "$tmp/smoke.jar"
