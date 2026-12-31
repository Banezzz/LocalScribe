#!/bin/bash
set -euo pipefail
set +x
umask 077
cd "$(dirname "$0")/../.."
fail() { echo "::error::$1" >&2; exit 1; }
[[ "${GITHUB_EVENT_NAME:-}" == workflow_dispatch && "${GITHUB_REF:-}" == refs/heads/main &&
   "${GITHUB_REPOSITORY:-}" == Banezzz/LocalScribe && "$(git rev-parse HEAD)" == "${GITHUB_SHA:-}" ]] ||
    fail "Only a manual workflow for the checked-out main commit may sign."
for name in APPLE_CERTIFICATE_P12_BASE64 APPLE_CERTIFICATE_PASSWORD APPLE_TEAM_ID \
            APPLE_NOTARY_KEY_BASE64 APPLE_NOTARY_KEY_ID APPLE_NOTARY_ISSUER_ID; do
    [[ -n "${!name:-}" ]] || fail "Missing apple-release secret: $name"
done
[[ "$APPLE_TEAM_ID" =~ ^[A-Z0-9]{10}$ ]] || fail "Invalid Apple team ID"
app=build/mac/LocalScribe.app
[[ -d "$app" && ! -L "$app" ]] || fail "Expected a fresh LocalScribe app"
shopt -s nullglob
libs=("$app"/Contents/Frameworks/*.dylib)
[[ ${#libs[@]} -eq 3 ]] || fail "Expected three embedded dynamic libraries"

temp=$(mktemp -d "${RUNNER_TEMP:?}/localscribe-sign.XXXXXXXX")
chain="$temp/signing.keychain-db"
cleanup() {
    security delete-keychain "$chain" >/dev/null 2>&1 || true
    rm -rf -- "$temp"
}
trap cleanup EXIT
trap 'exit 1' INT TERM
printf '%s' "$APPLE_CERTIFICATE_P12_BASE64" | base64 -D > "$temp/identity.p12"
printf '%s' "$APPLE_NOTARY_KEY_BASE64" | base64 -D > "$temp/notary.p8"
unset APPLE_CERTIFICATE_P12_BASE64 APPLE_NOTARY_KEY_BASE64
password=$(openssl rand -hex 32)
security create-keychain -p "$password" "$chain"
security set-keychain-settings -lut 3600 "$chain"
security unlock-keychain -p "$password" "$chain"
security import "$temp/identity.p12" -k "$chain" -P "$APPLE_CERTIFICATE_PASSWORD" -T /usr/bin/codesign >/dev/null
unset APPLE_CERTIFICATE_PASSWORD
rm "$temp/identity.p12"
security set-key-partition-list -S apple-tool:,apple:,codesign: -s -k "$password" "$chain" >/dev/null
unset password
identity=$(security find-identity -v -p codesigning "$chain" |
    awk -v team="($APPLE_TEAM_ID)" '/"Developer ID Application: / && index($0,team) {print $2}')
[[ "$identity" =~ ^[A-Fa-f0-9]{40}$ ]] || fail "Expected one valid Developer ID Application identity for this team"
sign=(codesign --force --keychain "$chain" --sign "$identity" --timestamp --options runtime)
for lib in "${libs[@]}"; do
    [[ -f "$lib" && ! -L "$lib" ]] || fail "Invalid embedded library"
    "${sign[@]}" "$lib"
    codesign --verify --strict "$lib"
done
"${sign[@]}" --entitlements apple/release/microphone.entitlements "$app"
codesign --verify --strict --deep "$app"
details=$(codesign -dv --verbose=4 "$app" 2>&1)
[[ "$details" == *"TeamIdentifier=$APPLE_TEAM_ID"* && "$details" == *"(runtime)"* ]] ||
    fail "Expected this team and hardened runtime"
codesign -d --entitlements - "$app" 2>/dev/null > "$temp/signed.plist"
test "$(/usr/libexec/PlistBuddy -c 'Print :com.apple.security.device.audio-input' "$temp/signed.plist")" = true
ditto -c -k --keepParent "$app" "$temp/submit.zip"
xcrun notarytool submit "$temp/submit.zip" --wait --timeout 40m \
    --key "$temp/notary.p8" --key-id "$APPLE_NOTARY_KEY_ID" --issuer "$APPLE_NOTARY_ISSUER_ID" \
    --output-format json > "$temp/report.json"
[[ "$(plutil -extract status raw -o - "$temp/report.json")" == Accepted ]] ||
    fail "Apple did not accept the notarization submission"
xcrun stapler staple "$app"
xcrun stapler validate "$app"
codesign --verify --strict --deep "$app"
spctl --assess --type execute --verbose=2 "$app"
out=build/mac/LocalScribe-notarized.zip
ditto -c -k --keepParent "$app" "$out"
ditto -x -k "$out" "$temp/check"
codesign --verify --strict --deep "$temp/check/LocalScribe.app"
xcrun stapler validate "$temp/check/LocalScribe.app"
shasum -a 256 "$out"
