#!/usr/bin/env bash
set -euo pipefail
root="$(cd "$(dirname "$0")/.." && pwd)"
tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT
src="$root/app/src/main/cpp/wow_gpu"
glslangValidator -V --target-env vulkan1.0 --vn wfp_texture_shader -o "$tmp/texture_shader_spv.h" "$src/texture.comp"
cc -std=c11 -O2 -Wall -Wextra -Werror -DWFP_HOST_TEST -I"$tmp" "$src/raw_vulkan_probe.c" -lvulkan -o "$tmp/probe"
icd="$(find /usr/share/vulkan/icd.d -name 'lvp_icd*.json' -print -quit)"
test -n "$icd"
VK_ICD_FILENAMES="$icd" timeout 30s "$tmp/probe" | tee "$tmp/report"
for row in 'scope=host-software-test' 'transfer_readback=PASS' 'sample_rgba8=PASS' 'sample_bc1=PASS' 'sample_bc2=PASS' 'sample_bc3=PASS' 'status=PASS'; do
    grep -Fx "$row" "$tmp/report"
done
echo 'Host software Vulkan probe: PASS (not Android hardware evidence)'
