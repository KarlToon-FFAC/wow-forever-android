#!/usr/bin/env python3
"""Stage only CI-built ARM64 candidates and exact pinned wrapper; no external user archives."""
import hashlib, json, pathlib, shutil, struct, subprocess, sys, tarfile, tempfile
candidate, exe, output = map(pathlib.Path, sys.argv[1:4])
profile = sys.argv[4] if len(sys.argv) == 5 else "mali"
assert profile in ("mali", "maleoon")
output.mkdir(parents=True, exist_ok=True)
def sha(p):
    return hashlib.file_digest(p.open("rb"), "sha256").hexdigest()
def verify_pe(p, dll):
    data=p.read_bytes()
    assert data[:2]==b'MZ', p
    off=struct.unpack_from('<I',data,0x3c)[0]
    assert data[off:off+4]==b'PE\0\0'
    assert struct.unpack_from('<H',data,off+4)[0]==0xaa64
    assert bool(struct.unpack_from('<H',data,off+22)[0]&0x2000)==dll
for name in ('d3d11.dll','dxgi.dll'):
    src=candidate/'system32'/name
    verify_pe(src,True)
    shutil.copyfile(src,output/name)
verify_pe(exe,False)
shutil.copyfile(exe,output/'WFP-D3D11-Smoke-arm64.exe')
pin='1a546621cf285b50a6de47aeb0ada4a298d41ac24fc5ca2cdc46673859056d37'
with tempfile.TemporaryDirectory() as temp:
    subprocess.run(['bash','tools/inspect-system-wrapper.sh',temp],check=True)
    archive=pathlib.Path(temp)/'wrapper-gamenative-20260724.tzst'
    assert sha(archive)==pin
    # Validate all archive members before the Android trusted-asset extractor sees them.
    tar=pathlib.Path(temp)/'wrapper.tar'
    subprocess.run(['zstd','-d','-f',str(archive),'-o',str(tar)],check=True)
    with tarfile.open(tar) as tf:
        selected={}
        for m in tf.getmembers():
            p=pathlib.PurePosixPath(m.name)
            assert not p.is_absolute() and '..' not in p.parts,m.name
            assert m.isfile() or m.isdir(), 'unexpected non-regular member: '+m.name
            name=str(p)
            if name in ('usr/lib/libvulkan_wrapper.so','usr/share/vulkan/icd.d/wrapper_icd.aarch64.json'):
                assert m.isfile() and name not in selected
                selected[name]=tf.extractfile(m).read()
        lib=selected['usr/lib/libvulkan_wrapper.so']
        assert lib[:4]==b'\x7fELF' and lib[4]==2 and struct.unpack_from('<H',lib,18)[0]==183
        icd=selected['usr/share/vulkan/icd.d/wrapper_icd.aarch64.json']
        profile=json.loads(icd)
        assert pathlib.PurePosixPath(profile['ICD']['library_path']).name=='libvulkan_wrapper.so'
    shutil.copyfile(archive,output/'wrapper.tzst')
    m={'schema':2,'profile':profile,'wrapper_archive':pin,'wrapper_lib':hashlib.sha256(lib).hexdigest(),'wrapper_icd':hashlib.sha256(icd).hexdigest()}
    for name in ('d3d11.dll','dxgi.dll','WFP-D3D11-Smoke-arm64.exe'):
        m[name]=sha(output/name)
    (output/'manifest.json').write_text(json.dumps(m,indent=2)+'\n')
print('Verified Mali diagnostic asset manifest:',m)
