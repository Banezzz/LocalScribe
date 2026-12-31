#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")/.."
build="${LS_BUILD:-$PWD/build/mac}"
out="${LS_OUT:-$build/LocalScribe.app}"
export MACOSX_DEPLOYMENT_TARGET=14.0
export CLANG_MODULE_CACHE_PATH="$build/ModuleCache"
mkdir -p "$CLANG_MODULE_CACHE_PATH"
cmake -S . -B "$build" -DCMAKE_BUILD_TYPE=Release "$@"
cmake --build "$build" --target localscribe --parallel "${LS_JOBS:-4}"
base="$out/Contents"
mkdir -p "$base/MacOS" "$base/Frameworks" "$base/Resources/Notices"
cp apple/Mac/Info.plist "$base/"
cp "$build/liblocalscribe.dylib" "$base/Frameworks/"
cp "$build/libsherpa-onnx-c-api.dylib" "$build"/libonnxruntime.*.dylib "$base/Frameworks/"
cp models/catalog.json models/professional.txt "$base/Resources/"
cp LICENSE licenses/*.txt "$base/Resources/Notices/"
swift -module-cache-path "$CLANG_MODULE_CACHE_PATH" apple/Icon.swift "$build/LocalScribe.iconset"
iconutil -c icns "$build/LocalScribe.iconset" -o "$base/Resources/LocalScribe.icns"
args=(-swift-version 5 -parse-as-library -O -module-cache-path "$CLANG_MODULE_CACHE_PATH")
args+=(-target "$(uname -m)-apple-macosx14.0" -import-objc-header core/localscribe.h)
args+=(-L "$build" -llocalscribe -Xlinker -rpath -Xlinker @executable_path/../Frameworks)
swiftc "${args[@]}" apple/App/*.swift apple/Mac/*.swift -o "$base/MacOS/LocalScribe"
for lib in "$base"/Frameworks/*.dylib; do
    codesign --force --sign - "$lib"
done
codesign --force --sign - "$out"
codesign --verify --deep --strict "$out"
echo "$out"
