#!/usr/bin/env bash
# CI guard (#75): verify an open-source (oss) APK contains ZERO :cloud-store classes,
# store-only account/billing/hosted-AI implementations, or injected cloud endpoints.
# Usage: sh scripts/check-oss-no-cloud.sh [path/to/app.apk]
set -euo pipefail

apk="${1:-composeApp/build/outputs/apk/debug/composeApp-debug.apk}"
if [ ! -f "$apk" ]; then
  echo "FAIL: APK not found: $apk" >&2
  exit 1
fi

tmpdir=$(mktemp -d)
trap 'rm -rf "$tmpdir"' EXIT

unzip -q -o "$apk" 'classes*.dex' -d "$tmpdir"
if ! ls "$tmpdir"/classes*.dex >/dev/null 2>&1; then
  echo "FAIL: no classes*.dex found inside $apk" >&2
  exit 1
fi

forbidden=(
  "Ldev/velum/cloud/store/"
  "StoreAccountClient"
  "StoreBillingClient"
  "HostedAiClient"
  "CloudBackupRelayClient"
  "ManagedIntegrationBrokerClient"
  "StoreCloudConfig"
)

failed=0
for pat in "${forbidden[@]}"; do
  if grep -a -q "$pat" "$tmpdir"/classes*.dex; then
    echo "FAIL: oss APK $apk contains forbidden cloud symbol: $pat" >&2
    failed=1
  fi
done

if [ "$failed" -ne 0 ]; then
  exit 1
fi

echo "ok: $apk has zero cloud-store classes or endpoints"
