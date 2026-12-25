# One editable core, one maintained distribution

**LensFlow Full ARM64 is the sole maintained end-user product and the only target for future releases and app updates.** The public repository contains the single Compose UI, media gallery, sharing, update validation, storage, transfer and Android USB code. Edit this common repository when developing features. The previous SDK-free community distribution is historical; keep its code/build route for development and automation, not a parallel product.

## Build the maintained Full ARM64 app

From the same checked-out public source, with licensed official Maven access configured privately:

    ./gradlew --no-daemon --max-workers=2 \
      -PlensflowFullEdition=true -PlensflowAceLocalHttp=true \
      :core:coreChecks :core:test :camera-android:testDebugUnitTest :ace-camera:testDebugUnitTest :app:testDebugUnitTest :app:lintCompact :app:assembleCompact

This direct command is for developer checks and generates an unsigned Compact artifact. For an installable update, use the private repository's verified local build wrapper with the original key. Its package, complete signer and increasing version checks must pass. The source includes independently authored calls in adapters/canon, adapters/ace-vendor-local, and adapters/ace-secure; no manufacturer SDK archives, original source/examples/reference documents, API credentials or signing keys are included.

Legacy external adapter parameters continue to work for old authorized local environments. Do not mix them with the embedded full mode. The full mode resolves the licensed Camera SDK from the official Maven repository; credentials must be configured by an authorized developer in a private Gradle user configuration, never the public project. The user's existing original application signature stays local.

## SDK-free development and CI

The default build does not resolve or link manufacturer SDKs. Keep this build and CI as a dependency-independent regression route; its APK is a local test artifact, not a new end-user edition or release asset.

    ./gradlew --no-daemon --max-workers=2 :core:coreChecks :core:test :camera-android:testDebugUnitTest :ace-camera:testDebugUnitTest :app:testDebugUnitTest :app:lintCompact :app:assembleCompact

Compact is deliberately unsigned for both build routes; only debug builds contain the synthetic demo. Developer debug builds use separate .dev application IDs. The historical community package `dev.lensflow.app.community.preview` remains distinct from Full `dev.lensflow.app.preview.compact.ace.sdk`; retain that separation and existing edition validation to prevent accidental cross-edition installs.

## Future release checklist (Full only)

A common-code change is not yet an installable update. Build/test both the SDK-free check route and Full, increment versionCode and versionName together in app/build.gradle.kts only for an intended release, then externally align, sign and verify Full using its established original key. Interface changes require updating affected provider(s); normal UI changes do not require a second UI copy. No source-set patching is necessary.

- Produce only `LensFlow-Full-<version>-ARM64.apk` for end users. Include its SHA256 checksum file, applicable third-party license/notice archive and honest verification notes. Historical release tags and assets, including v0.4.0's SDK-free APK, remain intact; do not overwrite them.
- Verify exact package `dev.lensflow.app.preview.compact.ace.sdk`, complete signer-set continuity with the previous signed Full APK, versionCode increment, non-debuggable build, ARM64 native libraries, archive integrity, 16 KiB alignment, actual manifest and dependency/permission changes. Verify the release metadata, exact asset name and downloaded bytes. See [regression checks](../qa/README.md); the historical pair verifier remains for the old paired-release baseline, not a requirement to publish an SDK-free APK.
- Application updates always select the fixed `LensFlow-Full-<version>-ARM64.apk` from the official public Releases feed. Validate the installed package/version and full signer set, digest, fixed asset route and require user confirmation in Android's installer. If the Full asset is missing or invalid, report failure; never substitute the historical community APK.
- Existing historical community app installations retain their old edition-specific checks. With no new community asset, they must not download/install Full as an upgrade. To use Full, the user installs it separately, preserving any historical app data as needed. Do not claim automatic cross-package data migration.
- Record real camera/MagicOS hardware results and any still-unverified behavior separately from successful builds, JVM tests and isolated Android checks.

The project owner confirmed authorization to publish independent integration source and the full application. Manufacturer binary distribution must still meet all applicable license and third-party notice obligations. SDK binaries, confidential references, personal data, credentials and signing keys remain outside the repository. The full app prompts for valid third-party SDK privacy consent before SDK initialization, and declining does not prevent other features. Camera and MagicOS hardware acceptance remains pending.

Do not commit provisioned modules, confidential SDK binaries, secrets, personal inputs, debug signing stores or installation packages. No camera vendor license is conveyed by this repository. Private vendor-use restrictions continue to apply.
