#!/bin/bash
set -euo pipefail
phone=$(xcrun simctl list devices available -j | python3 -c 'import sys,json; print(next(d["udid"] for k,ds in json.load(sys.stdin)["devices"].items() if "iOS" in k for d in ds if d["name"].startswith("iPhone")))')
test -n "$phone"
xcrun simctl bootstatus "$phone" -b
trap 'xcrun simctl shutdown "$phone" || true' EXIT
ditto -x -k ios/dist/*simulator*.zip "$RUNNER_TEMP/veloxsim"
xcrun simctl install "$phone" "$RUNNER_TEMP/veloxsim/Velox.app"
xcrun simctl launch "$phone" com.saif.downloader
sleep 4
xcrun simctl spawn "$phone" launchctl list | grep -F com.saif.downloader
xcrun simctl io "$phone" screenshot "$RUNNER_TEMP/ios-launch.png"
