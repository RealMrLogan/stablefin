#!/usr/bin/env bash
set -euo pipefail
eval "$(sed -n '/^fail()/,/^adb logcat -c/p' .github/scripts/check-update.sh | sed '$d')"
app=io.github.realmrlogan.stablefin
docker start stablefin-check-8096 > /dev/null
S=http://localhost:8096
C='MediaBrowser Client="admin", Device="admin", DeviceId="admin", Version="1"'
T=$(curl -s --fail --retry 60 --retry-delay 2 --retry-all-errors $S/Users/AuthenticateByName -H "Authorization: $C" -H 'Content-Type: application/json' -d '{"Username":"check","Pw":"check"}' | jq -r .AccessToken)
H="Authorization: $C, Token=\"$T\""
curl -s $S/Devices -H "$H" | jq -r '.Items[]|[.Id,.AppName]|@tsv'
id=$(curl -s $S/Devices -H "$H" | jq -r '[.Items[]|select(.AppName|test("stablefin";"i"))][0].Id')
curl -s --fail -X DELETE "$S/Devices?id=$id" -H "$H"
adb shell am force-stop "$app"
open_app
wait_for "Your sign-in has expired. Your downloads still play." > /dev/null
adb exec-out screencap -p > expired.png
wait_for "Test Pattern" > /dev/null
tap "Sign in"
type_into "Username" "check"
type_into "Password" "check"
adb exec-out screencap -p > signin.png
tap "Sign in"
sleep 10
adb exec-out screencap -p > connected.png
wait_for "Connected" > /dev/null
if [ -n "$(find_on_page 'Your sign-in has expired. Your downloads still play.')" ]; then fail "Still expired"; fi
no_crash
echo "Signed in again."
