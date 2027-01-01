#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")/.."
root=$(mktemp -d "${RUNNER_TEMP:-/tmp}/preview.XXXXXX")
ditto -x -k LocalScribe-iOS-Simulator-arm64.zip "$root"
phone=$(xcrun simctl list devices available -j | python3 -c '
import json, sys
runtimes = json.load(sys.stdin)["devices"]
options = [(tuple(map(int, runtime.rsplit("iOS-", 1)[1].split("-"))), d["udid"])
           for runtime, devices in runtimes.items() if ".iOS-" in runtime
           for d in devices if d["name"].startswith("iPhone") and d["state"] == "Shutdown"]
if not options or max(options)[0][0] < 17:
    sys.exit("Missing iOS 17+ Simulator device")
print(max(options)[1])')
xcrun simctl boot "$phone"
trap 'xcrun simctl shutdown "$phone"' EXIT
xcrun simctl bootstatus "$phone" -b
xcrun simctl install "$phone" "$root/LocalScribe.app"
installed=$(xcrun simctl get_app_container "$phone" org.localscribe.mobile app)
test -x "$installed/PlugIns/ScribeKeyboard.appex/ScribeKeyboard"
xcrun simctl launch "$phone" org.localscribe.mobile
xcrun simctl io "$phone" screenshot "$root/launch.png"
xcrun simctl terminate "$phone" org.localscribe.mobile
