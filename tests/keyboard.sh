#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")/.."
build="${LS_BUILD:-$PWD/build/typing}"
mkdir -p "$build/ModuleCache"
cxx=("${CXX:-clang++}" -std=c++17 -O2 -Wall -Wextra -Werror)
"${cxx[@]}" -c keyboard/engine.cpp -o "$build/engine.o"
"${cxx[@]}" keyboard/test.cpp "$build/engine.o" -o "$build/test-typing"
"$build/test-typing" --fixture > "$build/fixture.tsv"
python3 -B keyboard/pack.py "$build/fixture.tsv" "$build/fixture.lex"
"$build/test-typing" "$build/fixture.lex"
"$build/test-typing" keyboard/mobile.lex --real
if [[ "$(uname -s)" == Darwin ]]; then
    swiftc -swift-version 5 -parse-as-library -module-cache-path "$build/ModuleCache" \
      -import-objc-header apple/KeyboardBridge.h -lc++ \
      apple/Keyboard/{KeyboardLexicon,KeyboardComposition,TypingLayout}.swift \
      "$build/engine.o" tests/typing.swift -o "$build/typing-swift"
    "$build/typing-swift" keyboard/mobile.lex
fi
