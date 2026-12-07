#!/usr/bin/env python3
"""Static comparison of the pinned guest's socket/SHM/display host contract."""
import json, pathlib, re, sys

def main(host, upstream, output):
    def read(root,pkg,rel): return (root/"app/src/main/java"/pkg/rel).read_text()
    def norm(s): return re.sub(r"\s+","",s.replace("com.wehavephones","com.winlator"))
    def sockets(root,pkg):
        return dict(re.findall(r'public static final String (\w+_PATH) = "([^"]+)";',
            read(root,pkg,"xconnector/UnixSocketConfig.java")))
    a,b=sockets(host,"com/winlator"),sockets(upstream,"com/wehavephones")
    keys=["XSERVER_PATH","SYSVSHM_SERVER_PATH","ALSA_SERVER_PATH","PULSE_SERVER_PATH"]
    aliases=[]
    for k in keys:
        if not a[k].startswith("/tmp/") or b[k]!="/usr"+a[k]:
            raise ValueError("unhandled socket path "+k)
        aliases.append({"endpoint":k,"guest":b[k],"host":a[k]})
    rows=[]
    for p in ["sysvshm/RequestCodes.java","sysvshm/SysVSHMRequestHandler.java",
              "xserver/extensions/DRI3Extension.java","xserver/extensions/MITSHMExtension.java"]:
        rows.append({"path":p,"normalizedEqual":norm(read(host,"com/winlator",p))==norm(read(upstream,"com/wehavephones",p))})
    if not all(x["normalizedEqual"] for x in rows[:2]):
        raise ValueError("SysVSHM wire contract differs")
    result={"socketAliases":aliases,"sourceChecks":rows,"deviceVerified":False,
            "note":"Static source comparison only; DRI3 and SHM buffer import requires actual game-frame validation."}
    output.write_text(json.dumps(result,indent=2)+"\n")
    print(json.dumps(result,indent=2))

if __name__=="__main__": main(*map(pathlib.Path,sys.argv[1:]))
