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
for name in ggml-metal whisper.coreml; do
    archive=$(find "$build" -type f -name "lib$name.a" -print -quit)
    if [[ -n "$archive" ]]; then libs+=("$archive"); fi
done
slice=ios-arm64
if [[ "$sdk" == iphonesimulator ]]; then slice=ios-arm64_x86_64-simulator; fi
sherpa=$(find "$build" -path "*/sherpa-onnx.xcframework/$slice/sherpa-onnx.a" -print -quit)
ort=$(find "$build" -path "*/onnxruntime.xcframework/$slice/onnxruntime.framework/onnxruntime" -print -quit)
test -f "$sherpa" && test -f "$ort" || { echo "Missing recognition assets for $slice"; exit 1; }
libs+=("$sherpa" "$ort")
xcrun libtool -static -o "$build/libLocalScribeKit.a" "${libs[@]}"
xcodegen generate --spec apple/project.yml
