# iOS Release & Verification Guide (#35–#37, #46)

## Local Build & CI Checks

```sh
cd iosApp && xcodegen generate && cd ..
sh scripts/check-ios-plist.sh
./gradlew :core:compileKotlinIosArm64 :ble:compileKotlinIosArm64 :ai:compileKotlinIosArm64 :composeApp:compileKotlinIosArm64
xcodebuild -project iosApp/iosApp.xcodeproj -scheme iosApp -sdk iphonesimulator \
  -destination 'generic/platform=iOS Simulator' CODE_SIGNING_ALLOWED=NO build
```

## App Store Privacy Nutrition Label

Velum ships with `iosApp/iosApp/PrivacyInfo.xcprivacy`:
- **Data Not Collected** (`NSPrivacyTracking = false`, `NSPrivacyCollectedDataTypes = []`).
- **Required Reason APIs**: `FileTimestamp` (`DDA9.1`) and `UserDefaults` (`CA92.1`).
- Secrets (Plaud identity keys, API keys, voice profile AES-256-GCM key) are stored in iOS Keychain with `kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly` (no iCloud Keychain sync).

## Owner-Gated Hardware & Store Steps

1. **Physical iPhone verification (#35, #36)**:
   - Install onto a physical iPhone via Xcode or TestFlight.
   - Verify Plaud Note Pro BLE unlock, session list, download, and decrypt in foreground + background (`bluetooth-central`).
   - Record from iPhone mic + import an audio file from Files/share sheet → run on-device Sherpa ASR + diarization + LiteRT-LM summary.
   - Record latency and thermal behavior on an older iPhone.
2. **TestFlight & App Store secrets (#37)**:
   - Create an App Store Connect API key and a private `fastlane match` git repository.
   - Set GitHub Actions secrets: `APPLE_TEAM_ID`, `APP_STORE_CONNECT_API_KEY_ID`, `APP_STORE_CONNECT_API_ISSUER_ID`, `APP_STORE_CONNECT_API_KEY_CONTENT` (base64 `.p8`), `MATCH_GIT_URL`, `MATCH_PASSWORD`.
   - Trigger `.github/workflows/release-ios.yml` (`lane: beta`) or push a `v*` tag to upload to TestFlight.
   - After verifying the TestFlight build, run `lane: release` and submit for App Store review.
