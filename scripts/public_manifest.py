#!/usr/bin/env python3
"""Print release allowlisted source entries, never inspect or package external adapters."""
from pathlib import Path
from hashlib import sha1,sha256
import json
root=Path(__file__).resolve().parents[1]
roots={"app","core","camera-android","ace-camera","gradle","docs","scripts","third-party","adapters","qa",".github"}
top={"README.md","LICENSE","LEGAL.md",".gitignore","build.gradle.kts","settings.gradle.kts","gradle.properties","gradlew","gradlew.bat"}
skip={"build",".gradle",".kotlin","__pycache__",".git",".cache","ace-secure","vendor-audit","vendor-local","sdk-local"}
adapter_paths=['adapters/README.md', 'adapters/ace-secure/AndroidManifest.xml', 'adapters/ace-secure/res/xml/ace_camera_network.xml', 'adapters/ace-vendor-local/build.gradle.kts', 'adapters/ace-vendor-local/src/main/AndroidManifest.xml', 'adapters/ace-vendor-local/src/main/kotlin/dev/lensflow/ace/binding/AceEndpointPolicy.kt', 'adapters/ace-vendor-local/src/main/kotlin/dev/lensflow/ace/binding/AceSdkBinding.kt', 'adapters/ace-vendor-local/src/test/kotlin/dev/lensflow/ace/binding/AceEndpointPolicyCheck.kt', 'adapters/canon/src/main/kotlin/dev/lensflow/camera/ApprovedWifiProfiles.kt', 'adapters/canon/src/main/kotlin/dev/lensflow/camera/BoundWifiReader.kt', 'adapters/canon/src/main/kotlin/dev/lensflow/camera/CameraDigest.kt', 'adapters/canon/src/main/kotlin/dev/lensflow/camera/CameraWifi.kt', 'adapters/canon/src/main/kotlin/dev/lensflow/camera/CanonR50ReadProvider.kt', 'adapters/canon/src/main/kotlin/dev/lensflow/camera/TransportPolicy.kt', 'adapters/canon/src/main/kotlin/dev/lensflow/camera/WifiPhotoSession.kt', 'adapters/canon/src/main/kotlin/dev/lensflow/camera/WifiReadTransport.kt', 'adapters/canon/src/test/kotlin/dev/lensflow/camera/CanonR50ReadProviderTest.kt', 'adapters/canon/src/test/kotlin/dev/lensflow/camera/TransportPolicyTest.kt']
files=[]
for p in sorted(root.rglob('*')):
 rel=p.relative_to(root);name=str(rel)
 if any(i in skip for i in rel.parts) and not name in adapter_paths:continue
 if not p.is_file():continue
 if rel.parts[0]=="adapters" and name not in adapter_paths:raise ValueError("unreviewed adapter file: "+name)
 if p.is_symlink():raise ValueError(name)
 if len(rel.parts)==1:
  if name not in top:continue
 elif rel.parts[0] not in roots:continue
 if rel.parts[0] in {"qa",".github"} and name not in {"qa/README.md","qa/verify_release.py","qa/guest-smoke.py",".github/workflows/public-pr.yml","qa/performance/CacheBench.kt","qa/performance/CatalogBench.kt","qa/performance/README.md","qa/performance/baseline-commit.txt","qa/performance/baseline-r7000.csv","qa/performance/cache-r7000.csv","qa/performance/cache-raw-r7000.csv","qa/performance/catalog-raw-r7000.csv","qa/performance/paired-r7000.csv","qa/performance/run-cache.sh","qa/performance/run.sh","qa/performance/sqlite-r7000.csv","qa/performance/sqlite-raw-r7000.csv","qa/performance/sqlite_page_bench.py"}:raise ValueError("unreviewed QA/CI file: "+name)
 if p.suffix.lower() in {'.apk','.aar','.so','.zip','.jks','.p12','.key','.pem','.keystore','.log','.class'}:raise ValueError("unexpected artifact: "+name)
 if p.suffix=='.jar' and name!='gradle/wrapper/gradle-wrapper.jar':raise ValueError(name)
 data=p.read_bytes()
 if p.suffix!='.jar':
  for marker in (b'drive.google.com/file/',b'chatgpt.com/c/',b'BEGIN PRIVATE KEY',b'BEGIN RSA PRIVATE KEY',b'github_pat_',b'ghp_',b'/home/lbg2002/',b'ver120',b'ver100',b'CanonR50ReadProvider'):
   if marker in data and name!='scripts/public_manifest.py' and not ((name in adapter_paths or name in {"docs/review-0.3.2/README.md","docs/PROTOCOL-0.4.0.md"}) and marker in (b'ver120',b'ver100',b'CanonR50ReadProvider')):raise ValueError("restricted marker in "+name)
 files.append({"path":name,"mode":"100755" if name=="gradlew" else "100644","sha":sha1(b'blob '+str(len(data)).encode()+b'\0'+data).hexdigest(),"sha256":sha256(data).hexdigest()})
print(json.dumps(files,ensure_ascii=False))
