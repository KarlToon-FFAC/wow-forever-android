#!/usr/bin/env bash
set -euo pipefail
root="$(cd "$(dirname "$0")/../.." && pwd)"
toolchain="$(realpath "${1:?llvm-mingw bin directory}")"
dest="$(realpath -m "${2:?output directory}")"
work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT
export PATH="$toolchain:$PATH"
revision=37c2538eafa7a03b7c1b555a9a762b5017dbecd9
git init -q "$work/dxvk"
git -C "$work/dxvk" remote add origin https://github.com/pythonlover02/dxvk-sarek.git
git -C "$work/dxvk" fetch --depth=1 origin "$revision"
git -C "$work/dxvk" checkout --detach FETCH_HEAD
test "$(git -C "$work/dxvk" rev-parse HEAD)" = "$revision"
git -C "$work/dxvk" submodule update --init --recursive --depth=1
# Explicit standard header for current libc++; source modification is recorded.
sed -i '1i#include <algorithm>' "$work/dxvk/src/util/config/config.cpp"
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
  --prefix "$work/install" --strip -Denable_ddraw=false -Denable_d3d9=false -Denable_d3d8=false -Denable_d3d10=false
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
git -C "$work/dxvk" diff > "$dest/source/local-changes.patch"
cp "$root/tools/dxvk-maleoon/build.sh" "$root/tools/dxvk-maleoon/README.md" "$dest/source/"
git -C "$work/dxvk" submodule status --recursive >"$dest/source/SUBMODULES.txt"
{
  echo "upstream=$revision"
  echo "upstream_repo=https://github.com/pythonlover02/dxvk-sarek"
  echo "profile=maleoon; Vulkan 1.1/1.2 candidate; native ARM64"
  echo "compiler=$(aarch64-w64-mingw32-clang --version | head -n1)"
  echo "meson=$(meson --version)"
  echo "scope=build-only; not approved runtime"
} >"$dest/source/PROVENANCE.txt"
# Corresponding modified source tree (including fetched submodules and Meson fallback source),
# not just the binary; retain all upstream notices.
tar --exclude=.git -C "$work" -cJf "$dest/source/dxvk-modified-source.tar.xz" dxvk
(cd "$dest"; sha256sum system32/*.dll source/* licenses/* > SHA256SUMS.txt)
