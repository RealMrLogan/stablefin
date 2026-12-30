#!/usr/bin/env bash
set -uo pipefail
export PATH="$ANDROID_HOME/platform-tools:$PATH"
app=io.github.realmrlogan.stablefin; mkdir -p out
. ./lib.sh
curl -sSLf -o app.apk https://github.com/RealMrLogan/stablefin/releases/download/0.3.39/stablefin-0.3.39.apk; adb install app.apk
open_app
type_into "Server address" "http://10.0.2.2:8096"; type_into Username check; type_into Password check; tap "Sign in"
wait_for Library >/dev/null; sleep 4; tap Library; tap "Test Pattern"; sleep 2
rec(){ adb shell screenrecord --time-limit $2 --bit-rate 8000000 /sdcard/$1.mp4; adb pull /sdcard/$1.mp4 out/ >/dev/null; python3 frames.py out/$1.mp4; }
tap Download; sleep 2; tap "last:Download"; wait_for "(Play|Resume)" >/dev/null
adb logcat -c; tap "(Play|Resume)"; sleep 8; rec local-hidden 12
adb shell input tap 1200 250; sleep .4; adb shell input tap 1859 73; rec local-panel 10
adb exec-out screencap -p > out/a.png
adb logcat -d | grep -iE "surface|codec|framerate|stablefin|Choreo" | tail -500 > out/log.txt
adb shell dumpsys SurfaceFlinger | grep -iE "refresh|SurfaceView|frameRate" | head -60 > out/sf.txt
