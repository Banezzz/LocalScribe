#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")/../.."
out="${1:?Supply an output directory}"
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
