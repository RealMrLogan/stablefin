#!/usr/bin/env bash
set -uo pipefail
export PATH="$ANDROID_HOME/platform-tools:$PATH"
app=io.github.realmrlogan.stablefin; mkdir -p out
. ./lib.sh
curl -sSLf -o app.apk https://github.com/RealMrLogan/stablefin/releases/download/0.3.39/stablefin-0.3.39.apk; adb install app.apk
sleep 45
open_app
type_into "Server address" "http://10.0.2.2:8096"; type_into Username check; type_into Password check; tap "Sign in"
wait_for Library >/dev/null; sleep 4; tap Library; tap "Test Pattern"; sleep 2
tap Download; sleep 2; tap "last:Download"; wait_for "(Play|Resume)" >/dev/null
starts(){
  adb logcat -c
  for i in 1 2 3 4 5; do
    adb shell log -t MARK "start $1 $i"; tap "(Play|Resume)"; sleep 5
    [ $i = 5 ] && { adb shell screenrecord --time-limit 8 --bit-rate 4000000 /sdcard/$1.mp4; adb pull /sdcard/$1.mp4 out/ >/dev/null; python3 frames.py out/$1.mp4; adb exec-out screencap -p > out/$1.png; }
    adb shell input keyevent BACK; sleep 3
  done
  adb logcat -d > out/$1.txt
  adb logcat -d -s MARK Codec2Client CCodecBufferChannel SurfaceView | grep -E "MARK|setOutputSurface -- gen|Created output|surface" | cut -c1-170
}
starts old
adb install -r new.apk; open_app; sleep 3; tap Library; tap "Test Pattern"; sleep 2
starts new
