set -u
export PATH=$ANDROID_HOME/emulator:$ANDROID_HOME/platform-tools:$ANDROID_HOME/cmdline-tools/latest/bin:$PATH
export ANDROID_AVD_HOME=$HOME/avds; mkdir -p $ANDROID_AVD_HOME shots
pulseaudio -D --exit-idle-time=-1; sleep 1
pactl load-module module-native-protocol-unix socket=/tmp/pulse.sock auth-anonymous=1; export PULSE_SERVER=unix:/tmp/pulse.sock
pactl load-module module-null-sink sink_name=speech; pactl load-module module-null-sink sink_name=phone
pactl set-default-sink phone; pactl set-default-source speech.monitor; pactl info | grep Default
line() { if command -v pico2wave >/dev/null; then pico2wave -l en-US -w $2 "$1"; else flite -voice slt -t "$1" -o $2; fi; sox $2 -r 44100 -c 2 r-$2 gain -n -3; }
line "Hello there. This is a test of live captions on my glasses." a.wav
line "I would like to see whether every word arrives, even after a long pause." b.wav
line "The weather in the mountains is cold today, but the sky is clear." c.wav
line "Thank you for listening. Goodbye." d.wav
sox -n -r 44100 -c 2 s2.wav trim 0 2.5; sox -n -r 44100 -c 2 s4.wav trim 0 4; sox -n -r 44100 -c 2 s1.wav trim 0 1
sox r-a.wav s2.wav r-b.wav s4.wav r-c.wav s1.wav r-d.wav speech.wav; soxi -D speech.wav; sox speech.wav -r 16000 -c 1 -b 16 -e signed-integer -t raw speech.raw; ls -la speech.raw
curl -sSL -o old.apk https://github.com/SovereignOperator/Meizu-Myvu-SDK/releases/download/build-6/MYVU-Sample.apk
for i in $(seq 150); do [ -f sdk.done ] && break; sleep 2; done
echo no | avdmanager create avd -f -n t -k "system-images;android-34;google_apis;x86_64" >/dev/null
C=$ANDROID_AVD_HOME/t.avd/config.ini
sed -i '/hw.lcd\|hw.keyboard=\|hw.ramSize\|hw.audio/d' "$C"
printf 'hw.lcd.width=1080\nhw.lcd.height=2340\nhw.lcd.density=450\nhw.keyboard=yes\nhw.ramSize=4096\nhw.audioInput=yes\nhw.audioOutput=yes\n' >> "$C"
QEMU_AUDIO_DRV=pa nohup emulator -avd t -no-window -no-boot-anim -no-snapshot -gpu swiftshader_indirect -allow-host-audio > emu.log 2>&1 &
timeout 90 adb wait-for-device || { tail -40 emu.log | tee shots/emu.txt; exit 1; }
for i in $(seq 100); do [ "$(adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = 1 ] && break; sleep 2; done
sleep 4; adb emu avd hostmicon; grep -i audio emu.log | head -5
for s in window_animation_scale transition_animation_scale animator_duration_scale; do adb shell settings put global $s 0; done
python3 ci/captions.py sample-app/build/outputs/apk/debug/sample-app-debug.apk old.apk
