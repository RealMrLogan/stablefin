#!/usr/bin/env bash
# Uses the app on a running emulator the way a person does: sign in with the version that is out now, install the new
# one over it, look at the main pages, download a movie, and play it without the server.
# Usage: check-update.sh <new apk> [<current apk>]. Needs the server from start-jellyfin.sh on port 8096.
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

# Prints the middle of the first element with this text or description. A "field:" in front asks for the text field, not
# its label, and a "last:" for the last element, such as the button on a page with the same title.
find_on_page() {
  adb shell uiautomator dump /sdcard/page.xml > /dev/null 2>&1 || return 0
  local pattern="(text|content-desc)=\"${1#last:}\"" which="head"
  case $1 in
    field:*) pattern="content-desc=\"${1#field:}\"" ;;
    last:*) which="tail" ;;
  esac
  adb exec-out cat /sdcard/page.xml | tr '>' '\n' | grep -E "$pattern" | "$which" -1 |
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
  adb shell am start -W -n "$app/io.github.realmrlogan.stablefin.MainActivity" > /dev/null
}

no_crash() {
  if adb logcat -d -b crash | grep -q "$app"; then fail "The app crashed."; fi
}

mkdir -p out; k=0
shot() { k=$((k+1)); sleep 2; adb exec-out screencap -p > out/$(printf %02d $k)-$1.png; }
down() { for _ in 1 2 3 4 5 6 7; do adb shell input swipe $X $Y1 $X $Y2 250; done; sleep 2; }
adb shell settings put system accelerometer_rotation 0
if [ "$SHAPE" = phone ]; then adb shell wm size 1080x2220; adb shell wm density 420; X=700 Y1=1500 Y2=500; else X=1000 Y1=800 Y2=300; fi
signin() { open_app; type_into "Server address" "http://10.0.2.2:8096"; type_into "Username" check; type_into "Password" check; tap "Sign in"; wait_for Library >/dev/null; }
lists() { tap Library; tap Shows; wait_for "Show 01" >/dev/null; sleep 4; down; shot $1-shows; }
adb install "$2"; signin; lists old; adb uninstall $app
app=$app.debug; adb install "$1"; signin; lists new
tap Settings; sleep 2; down; shot settings
tap Library; tap Movies; tap "Test Pattern"; shot movie; adb shell input keyevent BACK
tap Shows; sleep 1; tap "Show 01"; wait_for "Stream S1 E1" >/dev/null; shot show
down; shot show-end
for _ in 1 2 3 4 5 6 7; do adb shell input swipe $X $Y2 $X $Y1 250; done
tap "Stream S1 E1"; sleep 25; shot streaming; adb shell input keyevent BACK
wait_for "Resume stream of S1 E1" >/dev/null; shot resume
adb emu network speed 3000:3000
tap "Select .*(2|02)"; shot picked
tap "Download.*"; sleep 6; shot downloading
place=$(adb shell uiautomator dump /sdcard/page.xml >/dev/null; adb exec-out cat /sdcard/page.xml | tr '>' '\n' | grep -E 'text="[^"]*(% downloaded|waiting to download)' | head -1 | sed -E 's/.*bounds="\[([0-9]+),([0-9]+)\]\[([0-9]+),([0-9]+)\]".*/\1 \2/')
adb shell input tap $place; shot episode; sleep 10; shot episode-later
adb emu network speed full; wait_for Play >/dev/null; shot episode-done
no_crash; echo ALL-OK
