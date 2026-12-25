# One editable core, two independent editions

The repository contains the single Compose UI, media gallery, sharing, update validation, storage, transfer and public Android USB code. **Edit this common repository** when developing a new feature. Both builds compile it directly.

Public build (the default, no vendor Maven repository, no vendor binaries):

    ./gradlew --no-daemon --max-workers=2 :core:coreChecks :core:test :camera-android:testDebugUnitTest :ace-camera:testDebugUnitTest :app:testDebugUnitTest :app:lintCompact :app:assembleCompact

Compact is deliberately unsigned for both editions; only debug builds contain the synthetic demo. Public distribution uses its established project-owned key. The full distribution must retain its own original signing identity for installed-version compatibility; no new debug signing configuration is used by the distribution build. Developer debug builds use the separate .dev application ID and never overwrite either signed distribution. The community package is dev.lensflow.app.community.preview; its update endpoint uses LensFlow-Public. It cannot overwrite the private camera edition.

Full build (dual-camera edition, from the same public source; official authorized Maven access still required):

    ./gradlew --no-daemon --max-workers=2 \
      -PlensflowFullEdition=true -PlensflowAceLocalHttp=true \
      :core:coreChecks :core:test :camera-android:testDebugUnitTest :ace-camera:testDebugUnitTest :app:testDebugUnitTest :app:lintCompact :app:assembleCompact

This direct command is for developer checks; for an installable update, use the private repository's verified local build wrapper with the original key. It checks the existing package, complete signer and version before delivering an APK. The source now includes the independently authored calls in adapters/canon, adapters/ace-vendor-local, and adapters/ace-secure; no manufacturer SDK archives, original source/examples/reference documents, API credentials or signing keys are included. The default public build does not resolve or link any manufacturer SDK.

Legacy external adapter parameters continue to work for old authorized local environments. Do not mix them with the embedded full mode. The full mode resolves the licensed Camera SDK from the official Maven repository; credentials must be configured by an authorized developer in a private Gradle user configuration, never the public project. The user's existing original application signature stays local.

Both editions check the same public Releases feed but select different fixed filenames: LensFlow-Public-<version>.apk and LensFlow-Full-<version>-ARM64.apk. The exact installed package, full signer set, version and release digest must match the chosen edition. A missing full asset cannot fall back to public. Neither edition is silently installed.

The project owner confirmed authorization to publish independent integration source and the full application. Manufacturer binary distribution must still meet all applicable license and third-party notice obligations. SDK binaries, confidential references, personal data, credentials and signing keys remain outside the repository. The full app prompts for valid third-party SDK privacy consent before SDK initialization, and declining does not prevent other features. Camera and MagicOS hardware acceptance remains pending.

A new change to common code is not yet a private APK update: build and test both modes, increment versionCode with versionName in app/build.gradle.kts, then sign and verify each target separately. Interface changes require updating corresponding provider(s); normal UI changes do not require a second UI copy. No source-set patching is necessary.

Do not commit provisioned modules, confidential SDK binaries, secrets, personal inputs, debug signing stores or installation packages. No camera vendor license is conveyed by this repository. Private vendor-use restrictions continue to apply.
