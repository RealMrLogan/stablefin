#!/usr/bin/env bash
set -uo pipefail
export PATH="$ANDROID_HOME/platform-tools:$PATH"
app=io.github.realmrlogan.stablefin; mkdir -p out; . ./lib.sh
curl -sSLf -o old.apk https://github.com/RealMrLogan/stablefin/releases/download/0.3.39/stablefin-0.3.39.apk
adb install $1.apk; open_app
type_into "Server address" "http://10.0.2.2:8096"; type_into Username check; type_into Password check; tap "Sign in"
wait_for Library >/dev/null; sleep 4; tap Library; tap "Test Pattern"; sleep 2
tap Download; sleep 2; tap "last:Download"; wait_for "(Play|Resume)" >/dev/null
for i in 1 2 3 4 5; do
  adb install -r $1.apk >/dev/null; open_app; tap "Test Pattern"; place=$(wait_for "(Play|Resume)"); adb logcat -c; adb shell input tap $place; sleep 4
  adb shell screenrecord --time-limit 4 /sdcard/r.mp4; adb pull /sdcard/r.mp4 out/r.mp4 >/dev/null
   adb shell input keyevent BACK; sleep 2; adb shell input keyevent BACK
  echo "$1 $i: moves $(adb logcat -d | grep -cE 'setOutputSurface|connectToSurface|PlaceholderSurface'), migrations: $(adb logcat -d | grep -oE 'local generation change.*|buffer migration.*' | tr '\n' ';'); $(python3 frames.py out/r.mp4 | tr '\n' ' ')" | tee -a out/$1.txt
  [ $i = 1 ] && adb logcat -d | grep -iE "surface|MediaCodec|CCodec" | grep -v "query -- param" | cut -c1-150 | head -25 > log1.txt
done
