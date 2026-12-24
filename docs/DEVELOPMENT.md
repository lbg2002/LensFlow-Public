# One editable core, two independent editions

The repository contains the single Compose UI, media gallery, sharing, update validation, storage, transfer and public Android USB code. **Edit this common repository** when developing a new feature. Both builds compile it directly.

Public build (the default, no vendor Maven repository, no vendor binaries):

    ./gradlew --no-daemon --max-workers=2 :core:coreChecks :camera-android:testDebugUnitTest :ace-camera:testDebugUnitTest :app:testDebugUnitTest :app:assembleCompact

Compact is deliberately unsigned. Distribution uses a separate project-owned key, never a shared debug key. The community package is dev.lensflow.app.community.preview; its update endpoint uses LensFlow-Public. It cannot overwrite the private camera edition.

Private build (only for the authorized owner, using separately provisioned local directories):

    ./gradlew --no-daemon --max-workers=2 \
      -PlensflowCanonAdapterDir="$PRIVATE_ADAPTERS/canon" \
      -PlensflowAceVendorDir="$PRIVATE_ADAPTERS/ace-vendor-local" \
      -PlensflowPrivateResourcesDir="$PRIVATE_ADAPTERS/ace-secure" \
      -PlensflowAceLocalHttp=true :app:assembleCompact

The Canon implementation and its tests are injected via the camera library source set; empty/public builds compile a fail-closed fallback implementing the same contract. The other camera adapter is an explicit local Gradle module. The private manifest/resources and credentials are never committed. Both adapters are required in private mode; do not substitute another person's SDK, keys or credentials. The original private package and existing private signing identity are preserved locally. Updates for that edition check the original private repository, not the public repository.

A new change to common code is not yet a private APK update: build and test both modes, increment versionCode with versionName in app/build.gradle.kts, then sign and verify each target separately. Interface changes require updating corresponding provider(s); normal UI changes do not require a second UI copy. No source-set patching is necessary.

Do not commit provisioned modules, confidential SDK binaries, secrets, personal inputs, debug signing stores or installation packages. No camera vendor license is conveyed by this repository. Private vendor-use restrictions continue to apply.
