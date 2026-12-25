# Distribution and regression checks

Do not use a real phone, mounted camera, user's daily AVD, or personal photo library for automatic regression. The Android user must approve real camera access, new permissions, and installation separately.

## Build and evidence

Current policy: Full ARM64 is the sole maintained distribution. The SDK-free build remains dependency-independent development/CI verification only, not an additional release product. Existing paired-release records below are historical.
- Public-repository pull requests run the built-in core, module JVM tests, lint, unsigned compact assembly and dependency isolation gate (see .github/workflows/public-pr.yml). This is a public toolchain/logic test, not live hardware acceptance.
- Full uses that same checked-out source, API 37.0, Gradle 9.4.1/JDK 17, and explicitly authorized local vendor configuration. Do not copy credentials, keys or original SDK distributions into the repository.
- Both variants' compact outputs are unsigned; debug contains synthetic demo and uses a different application ID. For new releases, externally align and sign only Full with its established original key; never distribute an unsigned test artifact.
- For the historical v0.4.0 paired-release comparison, run `python3 qa/verify_release.py --build-tools /path/to/build-tools/36.0.0 --previous /path/to/0.3.2 --candidate /path/to/0.4.0` for the two final signed APKs. Checks actual manifests, target SDK, strict version increment, exact signer set continuity, public vendor isolation, ARM64 full native libraries, archive integrity, and page alignment. A signed APK does not establish camera compatibility. For future Full-only releases, independently apply the Full checks in this script to the previous and new signed Full APKs; the historical script expects the old pair and is not a reason to build or publish a community release asset. See the current [Full-only release checklist](../docs/DEVELOPMENT.md#future-release-checklist-full-only).
- Device-independent results must distinguish JVM/CI, isolated Android guest and real-hardware test evidence. The documented 0.3.2 review proposals are not themselves acceptance results.

## Review baseline (reproduced before changes)
Source: dfb50661834fd1acf80bd7cfad684830e9a69610 (0.3.2 baseline plus review documents).
On lbg, with same official API37.0/BT36/JDK17/Gradle9.4.1 toolchain and locally authorized full dependency cache:
- Public: 197 Gradle tasks executed; 32 core checks, 52 app JVM tests, 15 Ace tests, 3 public Android camera tests passed; lint zero errors and 37 warnings.
- Full: 250 tasks (137 executed, 113 reused); 32 core checks, 52 app JVM tests, 15 Ace tests, 11 Android camera tests passed; lint zero errors and 41 warnings.
- Original released APKs' SHA-256 verified against the existing delivery manifest. Public: 2,386,487 bytes; Full: 8,257,164 bytes. These reference signatures/bytes are for comparison only.

## Independent Android baseline, before refactor
The released public 0.3.2 APK (verified SHA-256) was installed in a new Android 36 x86_64 KVM guest on R7000. The guest had only loopback network, no physical USB, no personal AVD, camera or photos; it used two virtual cores and 1.5 GiB memory. Native camera/local/settings, dark mode, synthetic SAF directory, viewer and full-original preview were observed. A separate synthetic receiving APK received single JPEG, multiple JPEG, and JPEG+MP4 system chooser shares; original bytes' hashes matched for all three. Narrow large-font and dark captures were recorded. The final baseline provider navigation step could not be located by the old script, and was not counted as passed. The guest was cleaned up. This establishes only the listed baseline guest observations.

The first 0.4.0 public integration snapshot 905933a built 193/193 Gradle tasks, 38 core executable checks and 86 Android module JVM tests passed. Full preflight fa0a15f included authorized existing vendor SDK: 117/117 Gradle tasks, 38 executable checks and 103 JVM tests passed. These are intermediate, not final release validation. Full hardware and energy acceptance are not established.
