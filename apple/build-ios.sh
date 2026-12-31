#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")/.."
sdk="${1:-iphoneos}"
case "$sdk" in
    iphoneos|iphonesimulator) ;;
    *) echo "Use iphoneos or iphonesimulator" >&2; exit 2 ;;
esac
build="$PWD/apple/build/$sdk"
cmake -S . -B "$build" -G Xcode -DCMAKE_SYSTEM_NAME=iOS \
    -DCMAKE_OSX_SYSROOT="$sdk" -DCMAKE_OSX_ARCHITECTURES=arm64 \
    -DCMAKE_OSX_DEPLOYMENT_TARGET=17.0 -DCMAKE_XCODE_ATTRIBUTE_CODE_SIGNING_ALLOWED=NO \
    -DCMAKE_XCODE_ATTRIBUTE_ONLY_ACTIVE_ARCH=NO -DCMAKE_XCODE_ATTRIBUTE_ENABLE_BITCODE=NO
cmake --build "$build" --config Release --target localscribe --parallel "${LS_JOBS:-4}"
libs=()
for name in localscribe whisper llama ggml ggml-base ggml-cpu; do
    path=$(find "$build" -type f -name "lib$name.a" -print -quit)
    test -n "$path" || { echo "Missing lib$name.a"; exit 1; }
    libs+=("$path")
done
blas=$(find "$build" -type f -name libggml-blas.a -print -quit)
if [[ -n "$blas" ]]; then libs+=("$blas"); fi
xcrun libtool -static -o "$build/libLocalScribeKit.a" "${libs[@]}"
xcodegen generate --spec apple/project.yml
