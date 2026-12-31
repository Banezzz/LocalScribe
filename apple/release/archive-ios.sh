#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")/../.."
: "${APPLE_TEAM_ID:?Set the signing team ID}"
: "${LS_BUNDLE:?Set your registered iOS bundle ID}"
: "${LS_BUILD_NUMBER:?Set an unused numeric build number}"
[[ "$APPLE_TEAM_ID" =~ ^[A-Z0-9]{10}$ ]]
[[ "$LS_BUNDLE" =~ ^[a-zA-Z0-9-]+(\.[a-zA-Z0-9-]+)+$ ]]
[[ "$LS_BUILD_NUMBER" =~ ^[1-9][0-9]*$ ]]

out="$PWD/build/ios-$LS_BUILD_NUMBER"
mkdir -p build
mkdir "$out"
assets=apple/build/Release.xcassets
icon="$assets/AppIcon.appiconset"
mkdir -p "$icon"
echo '{"info":{"author":"xcode","version":1}}' > "$assets/Contents.json"
cat > "$icon/Contents.json" <<'JSON'
{
  "info":{"author":"xcode","version":1},
  "images":[{"filename":"Icon.png","idiom":"universal","platform":"ios","size":"1024x1024"}]
}
JSON
swift apple/Icon.swift "$out/art"
swift apple/release/iOS-icon.swift "$out/art/icon_512x512@2x.png" "$icon/Icon.png"
sips -g hasAlpha "$icon/Icon.png" | grep -q 'hasAlpha: no'
bash apple/build-ios.sh iphoneos
archive="$out/LocalScribe.xcarchive"
xcodebuild -project apple/LocalScribe.xcodeproj -scheme LocalScribe \
    -configuration Release -destination "generic/platform=iOS" \
    -archivePath "$archive" -derivedDataPath "$out/DerivedData" \
    "LS_BUNDLE=$LS_BUNDLE" "LS_GROUP=group.$LS_BUNDLE" "DEVELOPMENT_TEAM=$APPLE_TEAM_ID" \
    "CURRENT_PROJECT_VERSION=$LS_BUILD_NUMBER" LS_APP_ICON=AppIcon archive
app="$archive/Products/Applications/LocalScribe.app"
codesign --verify --deep --strict "$app"
for target in "$app" "$app"/PlugIns/*.appex; do
    test "$(/usr/libexec/PlistBuddy -c 'Print :LocalScribeGroup' "$target/Info.plist")" = "group.$LS_BUNDLE"
    codesign -d --entitlements - "$target" 2>/dev/null > "$out/entitlements.plist"
    test "$(/usr/libexec/PlistBuddy -c 'Print :com.apple.security.application-groups:0' "$out/entitlements.plist")" = "group.$LS_BUNDLE"
done
options="$out/export.plist"
plutil -create xml1 "$options"
plutil -insert teamID -string "$APPLE_TEAM_ID" "$options"
plutil -insert method -string app-store-connect "$options"
plutil -insert destination -string export "$options"
plutil -insert signingStyle -string automatic "$options"
plutil -insert manageAppVersionAndBuildNumber -bool NO "$options"
xcodebuild -exportArchive -archivePath "$archive" \
    -exportPath "$out/export" -exportOptionsPlist "$options"
ls "$out"/export/*.ipa
