# LensFlow 0.3.1 interaction and appearance candidate

Purpose: simplify the common gallery, viewer, selection, transfer and share flow in both public and locally authorized private editions. This is a test candidate, not hardware-tested release.

## Review criteria
- Media is the main content. Do not repeat the first image as a decorative hero; preserve real media aspect/format and use space for thumbnails.
- Main navigation and actions are legible and consistently placed, with >=48 dp touch targets and discernible selected states. Glass is an accent on contextual floating controls, not a background on every group. Preserve contrast in dark/light and reduce rendering work under battery/thermal constraints.
- A source is visibly connected only following actual authorization; switching/refreshing sources must not accidentally authorize wireless or expose stale files.
- Selecting and browsing are distinct modes. Selected photo/member IDs are exact, immutable snapshots for action scope. Filter/page changes must never silently expand the selected file set. Download/delete/AI handoff operate on explicit file selections.
- Viewer retains safe close, swipe and next/previous semantics. RAW and missing thumbnails do not fabricate a preview. Videos use explicit user playback, not background playback.
- One-tap handoff shows explicit chosen file count, receiver and optional editable prompt. A wireless source which cannot be handed directly to another app should clearly route through saving the original to the local library. Keep system Android share chooser, exact URI grant, Activity focus cancellation and size/readback boundaries.
- Settings prioritize frequently used controls, display actual version and source state, and use existing update/security checks. No default-on network probing, connection or background sharing.

## Required validation before delivery
1. Baseline and candidate screenshots from the same isolated Android configuration and synthetic gallery, dark/light, 3 primary pages, viewer, selection, share and settings. Inspect layout and actual controls; record any untested path.
2. Re-run public shared-source unit tests, including action-scope/authorization/selection and share MIME behavior. Real Android synthetic receiver should read exact bytes from system share for single/multiple/mixed media; avoid attaching real camera or personal phone. Do not claim target AI service receives/uploads user photos.
3. Build public and private variants from the exact same source snapshot; compare app IDs, versionCode increment and signer continuity. Leave private vendor SDK APK/credentials on the authorized local host. Repository push and release remain separate owner-approved steps.
4. Measure practical layout and viewport, APK size and regressions. Device-level power, camera compatibility and actual third-party app reception remain hardware acceptance items if not tested.

Observed baseline issues and narrow final fixes:
- Android 36 isolation showed low-contrast light status icons, duplicated opening media, excess filtering/controls, gray unavailable thumbnails, an untranslated unknown date, and ordinary system shares carrying the default prompt. System share now starts with no text, unless explicitly added; saved app-specific prompts apply only to the explicitly selected app.
- For authorized system local JPEG documents, fallback to bounded thumbnail decoding only if the normal provider thumbnail is absent or unavailable. Known size 3 bytes–12 MiB; max decoded source geometry 80 MP; downsample to 320 px, software allocation, source metadata/actual byte length and JPEG header guards, no partial frames, single thumbnail worker and existing cache. Downloads currently in progress suppress the fallback. No fallback reads for nonlocal provider, unknown size, RAW, video, or camera network. All placeholders show filename for selection, without inventing image content.
- The synthetic DocumentsProvider used by Android share verification is intentionally not whitelisted for JPEG fallback; it demonstrates placeholder behavior rather than a system storage provider. Actual MagicOS file/provider results and power remain pending physical acceptance.
