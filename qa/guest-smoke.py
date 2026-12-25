#!/usr/bin/env python3
"""Run *inside* an already isolated Android emulator network/mount namespace.
Caller must supply verified signed public APK separately. No install, external files or device discovery.
"""
import json
import os
import re
import subprocess as sp
import time
from pathlib import Path
from xml.etree import ElementTree as ET

P="dev.lensflow.app.community.preview"
S="emulator-5580"
Q=Path(os.environ["Q"]).resolve()
OUT=Q/"review";OUT.mkdir(exist_ok=True)

def a(*args):
    return sp.check_output(["adb","-s",S,*args],timeout=20,stderr=sp.STDOUT)
def sh(*args): return a("shell",*args).decode(errors="replace")
name=a("emu","avd","name").decode().splitlines()[0]
assert name in {"LensFlow_UX_QA","LensFlow_Update_QA"}
assert sh("getprop","ro.kernel.qemu").strip()=="1"
assert not sp.check_output(["ip","route"]).strip()
assert len(sp.check_output(["ip","-o","link"]).splitlines())==1
assert not list(Path("/dev/bus/usb").glob("*"))
def frame():
    sh("uiautomator","dump","/data/local/tmp/lf-smoke.xml")
    return list(ET.fromstring(a("exec-out","cat","/data/local/tmp/lf-smoke.xml")).iter("node"))
def find(label,timeout=25):
    end=time.monotonic()+timeout
    while time.monotonic()<end:
        try:
            for n in frame():
                if n.get("package")==P and label in (n.get("text"),n.get("content-desc")) and n.get("enabled")!="false":
                    return n
        except (sp.SubprocessError,ET.ParseError): pass
        time.sleep(.25)
    raise RuntimeError("missing expected app control: "+label)
def tap(label):
    n=find(label)
    x1,y1,x2,y2=map(int,re.findall(r"\d+",n.get("bounds","")))
    assert x2>x1>=0 and y2>y1>=0
    sh("input","tap",str((x1+x2)//2),str((y1+y2)//2))
def capture(label):
    time.sleep(1.0)
    nodes=frame()
    if not any(n.get("package")==P for n in nodes):raise RuntimeError("not on app screen")
    (OUT/(label+".xml")).write_bytes(a("exec-out","cat","/data/local/tmp/lf-smoke.xml"))
    (OUT/(label+".txt")).write_text("\n".join((n.get("text") or n.get("content-desc") or "") for n in nodes if n.get("package")==P))
    (OUT/(label+".png")).write_bytes(a("exec-out","screencap","-p"))
def launch():
    sh("am","start","-W","-n",P+"/dev.lensflow.app.MainActivity")
    find("设置")
launch()
versions=sh("dumpsys","package",P)
expected=os.environ.get("EXPECTED_CODE","8")
assert any(line.strip().startswith("versionCode="+expected+" ") for line in versions.splitlines())
result=[]
try:
    for width,font,night in [(390,"1.0","no"),(320,"1.5","no"),(430,"2.0","yes"),(360,"1.3","yes")]:
        # Fresh isolated guest only: density 160, width measured in dp. No host display settings.
        sh("wm","density","160"); sh("wm","size",f"{width}x{max(640,2*width)}")
        sh("settings","put","system","font_scale",font)
        sh("cmd","uimode","night",night)
        launch()
        for tab in ("相机","本地","设置"):
            tap(tab);capture(f"{width}-{font}-{night}-{tab}")
        result.append({"width_dp":width,"font":font,"night":night,"observed_tabs":3})
    sh("settings","put","system","accelerometer_rotation","0")
    sh("settings","put","system","user_rotation","1")
    launch();tap("相机");capture("landscape-camera")
    result.append({"landscape_camera":"observed"})
finally:
    (OUT/"smoke-results.json").write_text(json.dumps(result,ensure_ascii=False,indent=2))
    sh("wm","size","reset");sh("wm","density","reset")
    sh("settings","put","system","font_scale","1.0")
    sh("settings","put","system","user_rotation","0")
