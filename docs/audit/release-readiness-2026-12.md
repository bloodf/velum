# Velum Release Readiness & Ship-Gate Audit (2026-12-09, #107)

## Scope Verified
Full Kotlin Multiplatform release audit across **Android**, **macOS Desktop (first)**, and **iOS**, covering all software issues and epics on `main`.

## Automated Verification Evidence (All Passing on `main`)

| Gate | Command / Check | Result |
|---|---|---|
| Protocol & Safety Guards | `:plaud-protocol:jvmTest :recorder:jvmTest :ble:jvmTest` (`ForbiddenOpcodes`, `ForbiddenSettings`, `GattArchitectureTest`, `BleFakesNotInProductionTest`) | **PASS** |
| Core DB & Migrations | `:core:verifyCommonMainVelumDatabaseMigration` (v1 → v8), `:core:jvmTest`, `:core:testDebugUnitTest` | **PASS** |
| Local AI, Diarization & Integrations | `:ai:jvmTest` (ASR, `SherpaTokenSegmenter`, `DualChannelMeetingPipeline`, `DesktopLocalAsrRuntime`, Google Workspace & Microsoft Graph `MockEngine` suites) | **PASS** |
| Multi-Device Drivers | Plaud (hardware-tested target) + Omi/Friend/DIY XIAO + Pocket + Soundcore D3200 (`MultiDeviceDriversViewModelTest`, write guards) | **PASS** |
| macOS Desktop Meeting App | `:composeApp:buildMacosHelper` (Swift `ScreenCaptureKit` + `AVFoundation` + `EventKit` + Keychain), `:composeApp:desktopTest`, `:composeApp:compileKotlinDesktop`, `VelumMcpServerTest` | **PASS** |
| iOS 1.0 Build & Security | `xcodegen generate`, `scripts/check-ios-plist.sh` (`Info.plist` + `PrivacyInfo.xcprivacy`), `:core/:ble/:ai/:cloud-store/:composeApp` `compileKotlinIosArm64` + `linkDebugTestIosSimulatorArm64`, `xcodebuild` iOS Simulator (`LiteRTLM 0.16.1`, `sherpa-onnx 1.13.8`, `onnxruntime-libs 1.28.2`), Keychain `IosSecureStore`, CryptoKit `ProfileCipher` | **PASS** |
| Serverless P2P Sync | Pure-Kotlin RFC 7748 X25519 + Noise-style handshake, QR/Beans-word pairing, SQLDelight v8 CRDT merge, LAN TCP/mDNS, WebRTC DataChannel, Bluetooth MTU, `.vlmb` SealedBundle | **PASS** |
| Velum Cloud `oss` vs `store` Isolation | `:cloud-store:jvmTest`, `scripts/check-oss-no-cloud.sh` on `composeApp-debug.apk` and `composeApp-minifiedTest.apk`, `-PvelumFlavor=store :composeApp:compileDebugKotlinAndroid` | **PASS** |
| Android Packaging & Release Scripts | `:composeApp:assembleDebug`, `:composeApp:assembleMinifiedTest`, `scripts/test-release-scripts.sh` (13/13), `scripts/check-release-signing.sh` | **PASS** |
| Marketing Website | `pnpm --dir website build` (11 prerendered routes) | **PASS** |
| Privacy Check | `sh scripts/check-privacy.sh` | **PASS** |

## Owner-Only Final Release Actions (Cannot Be Automated Locally)

1. **Plaud Note Pro physical hardware validation (`#3`–`#9`, `#12`, `#14`, `#85`, `#86`, `#98`, `#323`, `#11`)**:
   - Export real Note Pro identity (`snSignature`, bind token, optional RSA) via `docs/PLAUD_IMPORT.md`, run `docs/HARDWARE_VALIDATION.md` (BLE unlock, battery, multi-hour resume/CRC, Wi-Fi SoftAP `:8081`, real Ogg Opus decode, background FGS, thermal benchmark).
2. **Android Play Store & F-Droid (`#26`, `#27`)**:
   - Create upload keystore, configure `VELUM_UPLOAD_*` GitHub Actions secrets, push `v1.0.0` tag (`.github/workflows/release.yml`), complete Play Console Data Safety & Internal track.
   - Submit `metadata/dev.velum.app.yml` to `fdroiddata` (see `docs/FDROID_AUDIT.md`).
3. **macOS Desktop Notarization (`#33`)**:
   - Configure Apple Developer ID certificate & notarization secrets for `.github/workflows/release-macos.yml`.
4. **iOS Physical Device & TestFlight / App Store (`#35`, `#36`, `#37`, `#46`)**:
   - Verify Plaud BLE + on-device thermal behavior on a physical iPhone, configure Apple Developer / Fastlane Match secrets, run `.github/workflows/release-ios.yml` (`docs/IOS_RELEASE.md`).
5. **Third-Party OAuth App Registrations (`#49`, `#50`, `#64`)**:
   - Register Google Cloud OAuth client & Azure Entra public client app (`docs/OAUTH_SETUP.md`) — users can already supply their own client ID overrides immediately.
6. **Website & GitHub Social Preview (`#24`, `#25`, `#43`)**:
   - Attach domain & deploy `website/` on Vercel; upload social preview image in GitHub repo settings.
7. **Velum Cloud Private Server & Legal Publication (`#74`, `#77`, `#83`, `#84`)**:
   - Bootstrap private backend repo, publish final legal Terms/Privacy/LGPD-GDPR URLs, and inject `VELUM_CLOUD_BASE_URL` only into `store` CI release builds.
