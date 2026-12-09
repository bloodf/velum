# F-Droid Dependency Audit & Submission Guide (#27)

## Build Flavor & Reproducibility
- F-Droid builds Velum with `-PvelumFlavor=oss -Pvelum.unsignedRelease=true` (see `metadata/dev.velum.app.yml`).
- `oss` builds exclude `:cloud-store` completely (verified in CI by `scripts/check-oss-no-cloud.sh`).
- Zero proprietary Google Play Services, Firebase, Crashlytics, or analytics SDKs.

## Dependency Audit

| Dependency | License | F-Droid Status | Notes |
|---|---|---|---|
| Kotlin / Compose Multiplatform / AndroidX | Apache-2.0 | Standard | Reproducible Maven Central / Google Maven |
| SQLDelight + Requery SQLite | Apache-2.0 | Standard | Pure JVM/NDK SQLite |
| Ktor Client + Kotlinx Serialization | Apache-2.0 | Standard | Used for user-initiated model downloads & BYO OpenAI-compatible API |
| Kable (BLE) | Apache-2.0 | Standard | Local Bluetooth LE transport |
| `kopus` (Opus decoder) | BSD-3 / MIT | Standard | Open-source native Opus codec |
| `sherpa-onnx` (`com.github.k2-fsa.sherpa-onnx`) | Apache-2.0 | Prebuilt AAR (JitPack) | Open-source ONNX Runtime + Kaldi2; F-Droid may request building from source or inclusion via IzzyOnDroid if prebuilt JNI is disallowed |
| `libvelum_needle.so` (Whistle/Needle) | Apache-2.0 | Built from NDK source | 16 KB page-size aligned, built with NDK r28 |
| `litertlm-android` (LiteRT-LM) | Apache-2.0 | Prebuilt AAR (Google Maven) | Open-source Google AI Edge runtime; same source-build note as `sherpa-onnx` |

## Anti-Features Assessment
- **Tracking / Ads / NonFreeAssets**: None. Zero telemetry, zero analytics, zero accounts in `oss`.
- **Optional Model Downloads**: On first run or in Model Manager, users may optionally download open-weight models (Parakeet, Whisper, SenseVoice, Whistle, Gemma) over HTTPS with mandatory SHA-256 verification. All network fetches are strictly user-initiated; the app works completely offline once models are cached or without models as a recorder/importer.

## Owner Submission Steps (`fdroiddata` MR)
1. Tag `v1.0.0` on `main` after Play/hardware sign-off.
2. Fork `https://gitlab.com/fdroid/fdroiddata` and copy `metadata/dev.velum.app.yml` to `metadata/dev.velum.app.yml` (updating `commit:` to the exact release tag).
3. Run `fdroid readmeta`, `fdroid rewritemeta dev.velum.app`, and `fdroid build -v -l dev.velum.app` in an F-Droid buildserver container.
4. Open the merge request to `fdroiddata` (or publish immediately on IzzyOnDroid using the signed GitHub Release `oss` APK).
