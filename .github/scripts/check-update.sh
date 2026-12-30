#!/usr/bin/env bash
# Uses the app on a running emulator the way a person does: sign in with the version that is out now, install the new
# one over it, and look at the main pages. Usage: check-update.sh <new apk> [<current apk>]
# Needs a Jellyfin server on port 8096 with the user "check" and the password "check".
set -euo pipefail

new=$1
current=${2:-$1}
app=io.github.realmrlogan.stablefin

fail() {
  {
    echo "::error::$1"
    adb exec-out cat /sdcard/page.xml | grep -oE ' (text|content-desc)="[^"]+"' || true
    adb logcat -d -b crash | tail -60
  } >&2
  exit 1
}

# Prints the middle of the first element with this text or description. A "field:" in front asks for the text field, not its label.
find_on_page() {
  adb shell uiautomator dump /sdcard/page.xml > /dev/null 2>&1 || return 0
  local pattern="(text|content-desc)=\"$1\""
  case $1 in field:*) pattern="content-desc=\"${1#field:}\"" ;; esac
  adb exec-out cat /sdcard/page.xml | tr '>' '\n' | grep -E "$pattern" | head -1 |
    sed -E 's/.*bounds="\[([0-9]+),([0-9]+)\]\[([0-9]+),([0-9]+)\]".*/\1 \2 \3 \4/' |
    awk 'NF == 4 { print int(($1 + $3) / 2), int(($2 + $4) / 2) }'
}

wait_for() {
  local place
  for _ in $(seq 40); do
    place=$(find_on_page "$1" || true)
    if [ -n "$place" ]; then
      echo "Found: $1" >&2
      echo "$place"
      return
    fi
    sleep 2
  done
  fail "\"$1\" does not appear."
}

tap() {
  local place
  place=$(wait_for "$1")
  # shellcheck disable=SC2086
  adb shell input tap $place
}

type_into() {
  tap "field:$1"
  sleep 1
  adb shell input text "$2"
  # The keyboard would cover the next field. Back closes it, but without a keyboard it would close the app.
  if adb shell dumpsys input_method | grep -q mInputShown=true; then adb shell input keyevent BACK; fi
}

open_app() {
  adb shell am start -W -n "$app/.MainActivity" > /dev/null
}

no_crash() {
  if adb logcat -d -b crash | grep -q "$app"; then fail "The app crashed."; fi
}

adb logcat -c -b all || true
adb uninstall "$app" > /dev/null 2>&1 || true

echo "Sign in with the current version"
adb install "$current"
open_app
type_into "Server address" "http://10.0.2.2:8096"
type_into "Username" "check"
type_into "Password" "check"
tap "Sign in"
wait_for "Library" > /dev/null
no_crash

echo "Install the new version over it"
adb install -r "$new"
open_app
wait_for "Downloaded" > /dev/null
tap "Queued"
wait_for "No active downloads" > /dev/null
tap "Library"
wait_for "Not downloaded" > /dev/null
tap "Settings"
wait_for "Server and account" > /dev/null

echo "Start again"
adb shell am force-stop "$app"
open_app
wait_for "Downloaded" > /dev/null
no_crash
echo "The update works."
