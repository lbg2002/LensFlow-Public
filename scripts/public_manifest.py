#!/usr/bin/env python3
"""Print release allowlisted source entries, never inspect or package external adapters."""
from pathlib import Path
from hashlib import sha1,sha256
import json
root=Path(__file__).resolve().parents[1]
roots={"app","core","camera-android","ace-camera","gradle","docs","scripts","third-party"}
top={"README.md","LEGAL.md",".gitignore","build.gradle.kts","settings.gradle.kts","gradle.properties","gradlew","gradlew.bat"}
skip={"build",".gradle",".kotlin","__pycache__",".git",".cache","ace-secure","vendor-audit","vendor-local","sdk-local"}
files=[]
for p in sorted(root.rglob('*')):
 rel=p.relative_to(root);name=str(rel)
 if any(i in skip for i in rel.parts) or not p.is_file():continue
 if p.is_symlink():raise ValueError(name)
 if len(rel.parts)==1:
  if name not in top:continue
 elif rel.parts[0] not in roots:continue
 if p.suffix.lower() in {'.apk','.aar','.so','.zip','.jks','.p12','.key','.pem','.keystore','.log','.class'}:raise ValueError("unexpected artifact: "+name)
 if p.suffix=='.jar' and name!='gradle/wrapper/gradle-wrapper.jar':raise ValueError(name)
 data=p.read_bytes()
 if p.suffix!='.jar':
  for marker in (b'drive.google.com/file/',b'chatgpt.com/c/',b'BEGIN PRIVATE KEY',b'BEGIN RSA PRIVATE KEY',b'github_pat_',b'ghp_',b'/home/lbg2002/',b'ver120',b'ver100',b'CanonR50ReadProvider'):
   if marker in data and name!='scripts/public_manifest.py':raise ValueError("restricted marker in "+name)
 files.append({"path":name,"mode":"100755" if name=="gradlew" else "100644","sha":sha1(b'blob '+str(len(data)).encode()+b'\0'+data).hexdigest(),"sha256":sha256(data).hexdigest()})
print(json.dumps(files,ensure_ascii=False))
