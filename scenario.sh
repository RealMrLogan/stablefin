#!/usr/bin/env bash
set -uo pipefail
export PATH="$ANDROID_HOME/platform-tools:$PATH"
app=io.github.realmrlogan.stablefin
mkdir -p out media/movies/"Zqtest (2026)"
printf ';FFMETADATA1\n[CHAPTER]\nTIMEBASE=1/1\nSTART=0\nEND=60\ntitle=The city above\n[CHAPTER]\nTIMEBASE=1/1\nSTART=60\nEND=200\ntitle=The machine halls\n[CHAPTER]\nTIMEBASE=1/1\nSTART=200\nEND=600\ntitle=The flood\n' > media/ch.txt
docker run -d --name jf --network host -v "$PWD/media:/media" jellyfin/jellyfin:12.4 >/dev/null
s=http://localhost:8096
ask(){ curl -sS --fail --retry 60 --retry-delay 2 --retry-all-errors "$s/$1" "${@:2}"; }
post(){ ask "$1" -H 'Content-Type: application/json' -d "$2" "${@:3}"; }
ask Startup/Configuration >/dev/null
post Startup/Configuration '{"ServerName":"Check","UICulture":"en-US","MetadataCountryCode":"US","PreferredMetadataLanguage":"en"}'
ask Startup/User >/dev/null
post Startup/User '{"Name":"check","Password":"check"}'
post Startup/RemoteAccess '{"EnableRemoteAccess":true,"EnableAutomaticPortMapping":false}'
ask Startup/Complete -X POST
docker exec jf /usr/lib/jellyfin-ffmpeg/ffmpeg -y -v error -f lavfi -i testsrc2=s=1920x1080:r=24:d=600 -f lavfi -i "sine=f=300:d=600" -i /media/ch.txt -map 0:v -map 1:a -map_metadata 2 -c:v libx264 -preset ultrafast -b:v 6M -maxrate 6M -bufsize 12M -pix_fmt yuv420p -c:a aac -ac 2 "/media/movies/Zqtest (2026)/Zqtest (2026).mkv"
A='Authorization: MediaBrowser Client="c", Device="c", DeviceId="c", Version="1"'
T=$(post Users/AuthenticateByName '{"Username":"check","Pw":"check"}' -H "$A" | python3 -c 'import json,sys;print(json.load(sys.stdin)["AccessToken"])')
AT="$A, Token=\"$T\""
post "Library/VirtualFolders?name=Movies&collectionType=movies&refreshLibrary=true" '{"LibraryOptions":{"Enabled":true,"EnableTrickplayImageExtraction":true,"ExtractTrickplayImagesDuringLibraryScan":true,"PathInfos":[{"Path":"/media/movies"}]}}' -H "$AT"
sleep 60
ask "Items?recursive=true&includeItemTypes=Movie&fields=Trickplay,Chapters" -H "$AT" | head -c 1500; echo
echo 1000000000 > /tmp/rate
python3 proxy.py > out/proxy.txt 2>&1 &
. ./lib.sh
set -e
adb shell wm size 1920x1200; adb shell wm density 240
adb install app.apk
P=$app
start_times(){ adb shell cmd package compile -f -m $1 $P; for i in $(seq 12); do adb shell am force-stop $P; sleep 1.5; adb shell am start -W -n $P/.MainActivity | sed -n 's/TotalTime: //p'; done | sort -n | tr '\n' ' '; echo " start with $1"; }
adb logcat -c
open_app
type_into "Server address" "http://10.0.2.2:8097"; type_into Username check; type_into Password check; tap "Sign in"
wait_for Library >/dev/null; sleep 5; start_times verify; start_times speed-profile; sleep 5; tap Library; tap "Zqtest" ; sleep 3
shot(){ adb exec-out screencap -p > /tmp/s.png; python3 -c "
from PIL import Image
im=Image.open('/tmp/s.png').convert('RGB'); im.resize((960,600)).save('out/$1.jpg',quality=80)"; }
note(){ echo "== $1" >> out/proxy.txt; }
D="1455 57"
note "fast"; tap "Stream"; sleep 6; set +e; adb shell input tap 960 250; sleep 0.7; shot 01-controls; adb shell input tap $D; sleep 1; shot 02-details
adb shell input tap 1647 57; sleep 1; shot 03-quality; adb shell input tap 960 500; sleep 1
(adb shell input swipe 600 1137 1100 1137 5000 &) ; sleep 3.5; shot 04-drag; sleep 3; shot 05-dropped
adb shell input tap 960 250; sleep 0.5; adb shell input tap $D; sleep 1
run(){ for i in $(seq -w "$2"); do shot "$1-$i"; sleep 4; done; }
note "2 Mbps"; echo 2000000 > /tmp/rate; run 10-slow 22
note "fast again"; echo 1000000000 > /tmp/rate; run 20-fast 14
note "gone"; echo -1 > /tmp/rate; run 30-gone 16
note "back"; echo 1000000000 > /tmp/rate; run 40-back 8
note "server cpu 0.25"; docker update --cpus 0.25 jf >/dev/null; run 50-cpu 26
adb logcat -d > out/log.txt; adb logcat -d -b crash > out/crash.txt
grep -E "AndroidRuntime|PlayerModel|Streams|stablefin" out/log.txt | tail -200 > out/app.txt; rm out/log.txt
