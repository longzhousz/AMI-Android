#!/usr/bin/env bash
set -euo pipefail

expected_digest=238e0c33d7deebc6dd873ae8f0e844cf626b873f2ddf2ea8900d4916e2dd6f39

if [[ "${1:-}" == --keystore ]]; then
  keystore="${2:?Usage: android-verify-music-preview-signature.sh --keystore KEYSTORE}"
  checksum=$(keytool -exportcert -keystore "$keystore" -storepass android -alias androiddebugkey | sha256sum)
  actual_digest="${checksum%% *}"
  printf 'Keystore certificate SHA-256 digest: %s\n' "$actual_digest"
else
  apk="${1:?Usage: android-verify-music-preview-signature.sh APK}"
  apksigner="${ANDROID_HOME:?ANDROID_HOME is required}/build-tools/36.0.0/apksigner"
  certificates=$("$apksigner" verify --print-certs "$apk")
  printf '%s\n' "$certificates"
  actual_digest=$(awk '/^Signer #[0-9]+ certificate SHA-256 digest: / { print $NF }' <<< "$certificates")
fi

if [[ "$actual_digest" != "$expected_digest" ]]; then
  printf 'Expected one signing certificate with SHA-256 %s\n' "$expected_digest" >&2
  exit 1
fi
