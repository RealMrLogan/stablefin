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

