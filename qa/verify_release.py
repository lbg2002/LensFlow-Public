#!/usr/bin/env python3
"""Inspect two signed distribution APKs plus previous signed reference pair; never install or sign."""
import argparse
import hashlib
import pathlib
import re
import subprocess
import zipfile

p=argparse.ArgumentParser()
p.add_argument("--build-tools",type=pathlib.Path,required=True)
p.add_argument("--previous",type=pathlib.Path,required=True)
p.add_argument("--candidate",type=pathlib.Path,required=True)
p.add_argument("--version",default="0.4.0")
p.add_argument("--code",type=int,default=8)
a=p.parse_args()
def cmd(name,*args):
    return subprocess.check_output([str(a.build_tools/name),*map(str,args)],text=True,stderr=subprocess.STDOUT)
def inspect(apk,path_id):
    bad=cmd("aapt","dump","badging",apk)
    first=bad.splitlines()[0]
    m=re.search(r"name='([^']+)' versionCode='(\d+)' versionName='([^']+)'",first)
    assert m and m[1]==path_id,first
    assert "application-debuggable" not in bad
    assert "sdkVersion:'31'" in bad and "targetSdkVersion:'37'" in bad
    sig=cmd("apksigner","verify","--verbose","--print-certs",apk)
    assert re.search(r"Verified using v[23] scheme.*: true",sig)
    certs=sorted(re.findall(r"Signer #[0-9]+ certificate SHA-256 digest: ([0-9a-f]{64})",sig))
    assert certs and len(certs)==len(set(certs))
    cmd("zipalign","-c","-P","16","4",apk)
    with zipfile.ZipFile(apk) as z:
        assert z.testzip() is None
        names=z.namelist()
        assert len(names)==len(set(names))
        assert not [n for n in names if n.lower().endswith((".jks",".p12",".keystore",".pem",".key",".aar"))]
        so=[n for n in names if n.startswith("lib/") and n.endswith(".so")]
        if path_id.endswith(".ace.sdk"):
            assert so and all(n.startswith("lib/arm64-v8a/") for n in so)
        else:
            assert all(n.endswith("libandroidx.graphics.path.so") for n in so)
    return {"version":m[3],"code":int(m[2]),"certs":certs,"bytes":apk.stat().st_size,
            "sha256":hashlib.file_digest(apk.open("rb"),"sha256").hexdigest(),"native_entries":len(so)}
for edition,app_id in (("Public","dev.lensflow.app.community.preview"),("Full","dev.lensflow.app.preview.compact.ace.sdk")):
    suffix="-ARM64" if edition=="Full" else ""
    old=inspect(a.previous/f"LensFlow-{edition}-0.3.2{suffix}.apk",app_id)
    new=inspect(a.candidate/f"LensFlow-{edition}-{a.version}{suffix}.apk",app_id)
    assert old["certs"]==new["certs"],f"{edition}: signing certificate changed"
    assert new["version"]==a.version and new["code"]==a.code and new["code"]>old["code"]
    print(edition,app_id,"PASS signer continuity, strict version, ZIP CRC, APK signatures, ABI and 16KiB zipalign")
    print(" previous:",old);print(" candidate:",new);print(" bytes delta:",new["bytes"]-old["bytes"])
