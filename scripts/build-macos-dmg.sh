#!/usr/bin/env bash
set -euo pipefail

# Build, optionally codesign + notarize, and verify the macOS Velum DMG (#33).
# Requires macOS with JDK 17 and Xcode CLI tools (`swiftc`, `codesign`, `xcrun notarytool`).

ROOT_DIR="$(cd "$(dirname "$0")/.." && pwd)"
cd "$ROOT_DIR"

echo "==> 1/3 Building native macOS helper (ScreenCaptureKit + CoreAudio + Keychain + EventKit)"
./gradlew :composeApp:buildMacosHelper

HELPER_BIN="composeApp/build/macos-helper/VelumMacosHelper"
if [[ -n "${APPLE_SIGNING_IDENTITY:-}" && -f "$HELPER_BIN" ]]; then
  echo "==> Signing embedded macOS helper with Apple Developer ID"
  codesign --force --options runtime --timestamp --sign "$APPLE_SIGNING_IDENTITY" "$HELPER_BIN"
  codesign --verify --strict --verbose=2 "$HELPER_BIN"
fi

echo "==> 2/3 Packaging macOS app + DMG via Compose Desktop"
./gradlew :composeApp:packageReleaseDmg

APP_PATH="$(find composeApp/build/compose/binaries/main-release/app -maxdepth 1 -name '*.app' | head -n 1 || true)"
if [[ -n "${APPLE_SIGNING_IDENTITY:-}" && -n "${APP_PATH:-}" && -d "$APP_PATH" ]]; then
  echo "==> Signing nested .app bundle with Apple Developer ID"
  codesign --force --deep --options runtime --timestamp --sign "$APPLE_SIGNING_IDENTITY" "$APP_PATH"
  codesign --verify --deep --strict --verbose=2 "$APP_PATH"
fi

DMG_PATH="$(find composeApp/build/compose/binaries/main-release/dmg -maxdepth 1 -name '*.dmg' | head -n 1)"
if [[ -z "${DMG_PATH:-}" || ! -f "$DMG_PATH" ]]; then
  echo "ERROR: DMG not found under composeApp/build/compose/binaries/main-release/dmg" >&2
  exit 1
fi
echo "Built DMG: $DMG_PATH"

if [[ -n "${APPLE_SIGNING_IDENTITY:-}" ]]; then
  echo "==> 3/3 Codesigning DMG with Apple Developer ID"
  codesign --force --options runtime --timestamp --sign "$APPLE_SIGNING_IDENTITY" "$DMG_PATH"
  codesign --verify --verbose=2 "$DMG_PATH"
  if [[ -n "${APPLE_NOTARY_PROFILE:-}" ]]; then
    echo "==> Submitting DMG for Apple notarization"
    xcrun notarytool submit "$DMG_PATH" --keychain-profile "$APPLE_NOTARY_PROFILE" --wait
    xcrun stapler staple "$DMG_PATH"
    xcrun stapler validate "$DMG_PATH"
  else
    echo "NOTE: APPLE_NOTARY_PROFILE not set; skipped notarization."
  fi
else
  echo "==> 3/3 APPLE_SIGNING_IDENTITY not set; produced unsigned local test DMG."
fi

shasum -a 256 "$DMG_PATH"
