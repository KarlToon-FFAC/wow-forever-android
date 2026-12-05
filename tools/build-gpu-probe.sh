#!/usr/bin/env bash
set -euo pipefail
root="$(cd "$(dirname "$0")/.." && pwd)"
ndk="${ANDROID_NDK_HOME:-${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}/ndk/27.3.13750724}"
case "$(uname -s)" in
  Linux*) host=linux-x86_64 ;;
  Darwin*) host=darwin-x86_64 ;;
  MINGW*|MSYS*|CYGWIN*) host=windows-x86_64 ;;
  *) echo "Unsupported build host" >&2; exit 1 ;;
esac
cc="$ndk/toolchains/llvm/prebuilt/$host/bin/clang"
if [[ "$host" == windows-* ]]; then cc="$cc.exe"; fi
out="$root/app/src/main/jniLibs/arm64-v8a/libwfp_vulkan_probe.so"
mkdir -p "$(dirname "$out")"
tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT
glslang="${GLSLANG_VALIDATOR:-glslangValidator}"
"$glslang" -V --target-env vulkan1.0 --vn wfp_texture_shader -o "$tmp/texture_shader_spv.h" "$root/app/src/main/cpp/wow_gpu/texture.comp"
"$cc" --target=aarch64-linux-android29 -std=c11 -O2 -Wall -Wextra -Werror -fPIE -pie \
  -I"$tmp" -Wl,-z,max-page-size=16384 "$root/app/src/main/cpp/wow_gpu/raw_vulkan_probe.c" -lvulkan -landroid -o "$out"
sha256sum "$out"
