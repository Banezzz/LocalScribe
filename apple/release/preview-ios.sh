#!/bin/bash
# Device and Simulator bundles must be built from the same client and keyboard.
set -euo pipefail
cd "$(dirname "$0")/../.."
sdk="${1:?Specify iphoneos or iphonesimulator}"
out="$PWD/build/preview-$sdk"
case "$sdk" in
    iphoneos)
        destination="generic/platform=iOS"
        flags=(CODE_SIGNING_ALLOWED=NO)
        archive="LocalScribe-iOS-arm64-unsigned.ipa"
        ;;
    iphonesimulator)
        destination="generic/platform=iOS Simulator"
        flags=(ARCHS=arm64 ONLY_ACTIVE_ARCH=NO CODE_SIGN_IDENTITY=-)
        archive="LocalScribe-iOS-Simulator-arm64.zip"
        ;;
    *) exit 2 ;;
esac
mkdir -p "$out"
bash apple/release/ios-assets.sh "$out"
bash apple/build-ios.sh "$sdk"
xcodebuild -project apple/LocalScribe.xcodeproj -scheme LocalScribe \
    -configuration Release -sdk "$sdk" -destination "$destination" \
    -derivedDataPath "$out/Xcode" LS_APP_ICON=AppIcon "${flags[@]}" build
app="$out/Xcode/Build/Products/Release-$sdk/LocalScribe.app"
extension="$app/PlugIns/ScribeKeyboard.appex"
test -x "$app/LocalScribe"
test -x "$extension/ScribeKeyboard"
cmp keyboard/mobile.lex "$extension/mobile.lex"
cmp models/catalog.json "$app/catalog.json"
cmp models/professional.txt "$app/professional.txt"
for bundle in "$app" "$extension"; do
    info="$bundle/Info.plist"
    bin="$bundle/$(plutil -extract CFBundleExecutable raw -o - "$info")"
    archs=$(xcrun lipo -archs "$bin")
    if [[ "$archs" != arm64 ]]; then
        echo "Expected an arm64-only $sdk executable in $bundle, got $archs" >&2
        exit 1
    fi
    test "$(plutil -extract LocalScribeGroup raw -o - "$info")" = group.org.localscribe.mobile
    test "$(plutil -extract DTPlatformName raw -o - "$info")" = "$sdk"
done
if [[ "$sdk" == iphoneos ]]; then
    temp=$(mktemp -d "$out/package.XXXXXX")
    mkdir "$temp/Payload"
    ditto "$app" "$temp/Payload/LocalScribe.app"
    ditto -c -k --norsrc --keepParent "$temp/Payload" "$archive"
else
    ditto -c -k --norsrc --keepParent "$app" "$archive"
fi
unzip -tq "$archive"
