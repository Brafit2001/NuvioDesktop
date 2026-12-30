#!/usr/bin/env bash
# Run on a local copy of the createDistributable app, after any profile overrides.
set -euo pipefail

app=${1:?Pass the path to the local Nuvio .app}
helper=${2:?Pass the path to the matching macOS nuviots binary}
launcher="$app/Contents/MacOS/Nuvio"
[[ -x "$launcher" && -f "$helper" ]]
lipo "$helper" -verify_arch "$(lipo -archs "$launcher")"
identifier=$(/usr/libexec/PlistBuddy -c 'Print :CFBundleIdentifier' "$app/Contents/Info.plist")
binary="$app/Contents/MacOS/nuviots"
install -m 755 "$helper" "$binary"
codesign --force --sign - --identifier "$identifier.nuviots" "$binary"
codesign --force --sign - "$app"
codesign --verify --deep --strict "$app"
