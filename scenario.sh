#!/usr/bin/env bash
set -uo pipefail
export PATH="$ANDROID_HOME/platform-tools:$PATH"
app=io.github.realmrlogan.stablefin.debug; mkdir -p out; . ./lib.sh
curl -sSLf -o old.apk https://github.com/RealMrLogan/stablefin/releases/download/0.3.39/stablefin-0.3.39.apk
adb install $1.apk; open_app
type_into "Server address" "http://10.0.2.2:8096"; type_into Username check; type_into Password check; tap "Sign in"
wait_for Library >/dev/null; sleep 4; tap Library; tap "Test Pattern"; sleep 2
tap Download; sleep 2; tap "last:Download"; wait_for "(Play|Resume)" >/dev/null
for i in 1 2 3 4 5 6; do
  [ $((i % 2)) = 1 ] && adb install -r $1.apk >/dev/null
  adb shell am force-stop $app; open_app; tap "Test Pattern"; place=$(wait_for "(Play|Resume)"); adb logcat -c; adb shell log -t FLASH "== tap $i"; adb shell input tap $place; sleep 6
  adb logcat -d -v time -s FLASH | grep -v "^---" | cut -c7-140 >> out/$1.txt
  adb shell input keyevent BACK; sleep 1
done
