#!/usr/bin/env bash
set -euo pipefail
root="$(cd "$(dirname "$0")/../.." && pwd)"
toolchain="$(realpath "${1:?llvm-mingw bin directory}")"
dest="$(realpath -m "${2:?output directory}")"
work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT
export PATH="$toolchain:$PATH"
revision=0cf05780abd7250c2cd713b7749cf32180157cf5
git init -q "$work/dxvk"
git -C "$work/dxvk" remote add origin https://github.com/doitsujin/dxvk.git
git -C "$work/dxvk" fetch --depth=1 origin "$revision"
git -C "$work/dxvk" checkout --detach FETCH_HEAD
test "$(git -C "$work/dxvk" rev-parse HEAD)" = "$revision"
git -C "$work/dxvk" submodule update --init --recursive --depth=1
git -C "$work/dxvk" apply --check "$root/tools/dxvk-mali/dxvk-2.4.1-mali-wrapper-bcn.patch"
git -C "$work/dxvk" apply "$root/tools/dxvk-mali/dxvk-2.4.1-mali-wrapper-bcn.patch"
git -C "$work/dxvk" apply --check "$root/tools/dxvk-mali/llvm-libcpp-compat.patch"
git -C "$work/dxvk" apply "$root/tools/dxvk-mali/llvm-libcpp-compat.patch"
cat >"$work/cross.txt" <<'EOF'
[binaries]
c = 'aarch64-w64-mingw32-clang'
cpp = 'aarch64-w64-mingw32-clang++'
ar = 'aarch64-w64-mingw32-ar'
strip = 'aarch64-w64-mingw32-strip'
windres = 'aarch64-w64-mingw32-windres'
glslang = 'glslangValidator'

[properties]
needs_exe_wrapper = true

[host_machine]
system = 'windows'
cpu_family = 'aarch64'
cpu = 'aarch64'
endian = 'little'
EOF
meson setup "$work/build" "$work/dxvk" --cross-file "$work/cross.txt" --buildtype release \
  --prefix "$work/install" --strip -Denable_d3d9=false -Denable_d3d8=false -Denable_d3d10=false
ninja -C "$work/build" -j "${DXVK_JOBS:-2}" install
mkdir -p "$dest/system32" "$dest/licenses" "$dest/source"
for dll in d3d11 dxgi; do
  mapfile -t matches < <(find "$work/install" -type f -name "$dll.dll")
  test "${#matches[@]}" = 1
  cp "${matches[0]}" "$dest/system32/$dll.dll"
done
python3 - "$dest" <<'PY'
import pathlib, struct, sys
root = pathlib.Path(sys.argv[1])
for f in sorted((root/'system32').glob('*.dll')):
    data=f.read_bytes()
    assert data[:2]==b'MZ', f
    off=struct.unpack_from('<I',data,0x3c)[0]
    assert data[off:off+4]==b'PE\0\0', f
    machine, = struct.unpack_from('<H',data,off+4)
    characteristics, = struct.unpack_from('<H',data,off+22)
    assert machine==0xaa64 and characteristics & 0x2000, (f,hex(machine))
    print(f'{f.name}: PE ARM64 DLL verified')
PY
cp "$work/dxvk/LICENSE" "$dest/licenses/DXVK-LICENSE"
cp "$root/tools/dxvk-mali/"*.patch "$dest/source/"
cp "$root/tools/dxvk-mali/build.sh" "$root/tools/dxvk-mali/README.md" "$dest/source/"
git -C "$work/dxvk" submodule status --recursive >"$dest/source/SUBMODULES.txt"
{
  echo "upstream=$revision"
  echo "patch_origin=https://github.com/serpentaa/wow-forever-android-mali/blob/6155d404b656301fac9a8995e804674cfc3d5b19/tools/dxvk-mali/dxvk-2.4.1-mali-wrapper-bcn.patch"
  echo "patch_blob=632e5b1db9e2b249e4fcdcf399440588ebad1496"
  echo "compiler=$(aarch64-w64-mingw32-clang --version | head -n1)"
  echo "meson=$(meson --version)"
  echo "scope=build-only; not approved runtime"
} >"$dest/source/PROVENANCE.txt"
# Corresponding modified source tree (including fetched submodules and Meson fallback source),
# not just the binary; retain all upstream notices.
tar --exclude=.git -C "$work" -cJf "$dest/source/dxvk-modified-source.tar.xz" dxvk
(cd "$dest"; sha256sum system32/*.dll source/* licenses/* > SHA256SUMS.txt)
