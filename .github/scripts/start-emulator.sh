#!/usr/bin/env bash
# Starts an emulator with Android 11, as on a Fire HD 10, and waits until it can be used. Its log is in emulator.log.
set -euo pipefail

tools="$ANDROID_HOME/cmdline-tools/latest/bin"
image="system-images;android-30;default;x86_64"
export ANDROID_AVD_HOME="$HOME/.android/avd"
mkdir -p "$ANDROID_AVD_HOME"

echo 'KERNEL=="kvm", GROUP="kvm", MODE="0666", OPTIONS+="static_node=kvm"' | sudo tee /etc/udev/rules.d/99-kvm.rules > /dev/null
sudo udevadm control --reload-rules
sudo udevadm trigger --name-match=kvm

(yes || true) | "$tools/sdkmanager" emulator platform-tools "$image" > /dev/null
echo no | "$tools/avdmanager" create avd --force --name fire --package "$image"
config="$ANDROID_AVD_HOME/fire.avd/config.ini"
sed -i -E '/^(hw\.lcd\.|skin\.|disk\.dataPartition)/d' "$config"
# The screen of a Fire HD 10.
printf '%s\n' hw.lcd.width=1920 hw.lcd.height=1200 hw.lcd.density=240 disk.dataPartition.size=2G >> "$config"

nohup "$ANDROID_HOME/emulator/emulator" -avd fire -no-window -no-audio -no-boot-anim -no-snapshot \
  -gpu swiftshader_indirect -memory 3072 > emulator.log 2>&1 &
emulator=$!

adb="$ANDROID_HOME/platform-tools/adb"
for _ in $(seq 150); do
  if ! kill -0 $emulator 2> /dev/null; then break; fi
  if [ "$("$adb" shell getprop sys.boot_completed 2> /dev/null | tr -d '\r')" = 1 ]; then
    # Without an on-screen keyboard, all fields stay in view.
    for keyboard in $("$adb" shell ime list -a -s | tr -d '\r'); do "$adb" shell ime disable "$keyboard"; done
    echo "The emulator is ready."
    exit 0
  fi
  sleep 2
done
echo "::error::The emulator did not start. $(tail -25 emulator.log | sed 's/%/%25/g' | tr '\n' '~' | sed 's/~/%0A/g')"
exit 1
