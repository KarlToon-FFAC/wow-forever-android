#!/usr/bin/env python3
"""Compare the XServer transport contract without claiming ABI equivalence."""
import json,pathlib,re,sys
def main(host, upstream, out):
    paths=["xconnector/UnixSocketConfig.java","sysvshm/SysVSHMRequestHandler.java",
           "xserver/extensions/DRI3Extension.java","xserver/extensions/MITSHMExtension.java","xserver/extensions/PresentExtension.java"]
    pattern=r"\b(?:static\s+)?final\s+(?:byte|int|short|String)\s+([A-Z][A-Z0-9_]+)\s*=\s*([^;]+);"
    result={}
    for path in paths:
        a=(host/"app/src/main/java/com/winlator"/path).read_text()
        b=(upstream/"app/src/main/java/com/wehavephones"/path).read_text()
        ah=dict(re.findall(pattern,a)); bh=dict(re.findall(pattern,b))
        common=ah.keys()&bh.keys()
        result[path]={"shared":{k:ah[k] for k in sorted(common) if ah[k]==bh[k]},
                      "different":{k:{"host":ah[k],"upstream":bh[k]} for k in sorted(common) if ah[k]!=bh[k]},
                      "hostOnly":sorted(ah.keys()-bh.keys()),"upstreamOnly":sorted(bh.keys()-ah.keys())}
    out.write_text(json.dumps({"protocols":result,"launchAllowed":False,"limitation":"Constants alone do not verify FD transport, AHardwareBuffer layout, stride, synchronization or pixel visibility."},indent=2)+"\n")
    print("Socket differences:",result[paths[0]]["different"])
if __name__=="__main__": main(*map(pathlib.Path,sys.argv[1:]))
