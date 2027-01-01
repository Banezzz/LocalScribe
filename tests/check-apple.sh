#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")/.."
build="${LS_BUILD:-$PWD/build/mac}"
mkdir -p "$build/ModuleCache"
flags=(-swift-version 5 -parse-as-library -module-cache-path "$build/ModuleCache")
swiftc "${flags[@]}" -import-objc-header apple/KeyboardBridge.h \
  apple/Shared/*.swift apple/Host/*.swift tests/keyboard.swift -o "$build/keyboard-check"
"$build/keyboard-check" "$build"
swiftc "${flags[@]}" apple/App/RecentDrafts.swift tests/drafts.swift -o "$build/draft-check"
"$build/draft-check"
swiftc "${flags[@]}" -D LS_RENDER -target "$(uname -m)-apple-macosx14.0" \
  -import-objc-header core/localscribe.h apple/App/*.swift apple/Mac/*.swift \
  tests/sync_client.swift -L "$build" -llocalscribe -Xlinker -rpath -Xlinker "$build" -o "$build/sync-client"
python3 -B tests/sync_flow.py "$build/sync-client"
