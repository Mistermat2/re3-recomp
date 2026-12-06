#!/bin/sh
# Build, package, install and start the game on the Thor, then print its log.
#   tools/run_thor.sh [seconds] [env-lines...]   e.g. tools/run_thor.sh 15 HLE_MSGTRACE=1
# The game files must already be in /sdcard/Android/data/com.re3thor.game/files.
set -eu
export MSYS_NO_PATHCONV=1
HERE=$(cd "$(dirname "$0")/.." && (pwd -W 2>/dev/null || pwd))
ADB=${ADB:-C:/Users/you/dev-tools/android-sdk/platform-tools/adb.exe}
D=/sdcard/Android/data/com.re3thor.game/files
WAIT=${1:-15}; [ $# -gt 0 ] && shift
sh "$HERE/tools/build_android.sh" > "$HERE/build/native.log" 2>&1 || { tail -20 "$HERE/build/native.log"; exit 1; }
( cd "$HERE/android" && JAVA_HOME=$(ls -d C:/Users/you/dev-tools/jdk-17* | head -1) ANDROID_HOME=C:/Users/you/dev-tools/android-sdk \
  C:/Users/you/dev-tools/gradle-9.9.3/bin/gradle --no-daemon --console=plain -q assembleDebug > "$HERE/build/gradle.log" 2>&1 ) \
  || { grep -A8 "went wrong" "$HERE/build/gradle.log"; exit 1; }
$ADB shell am force-stop com.re3thor.game
$ADB install -r "$HERE/android/app/build/outputs/apk/debug/app-debug.apk" > /dev/null
: > "$HERE/build/re3.env"
for kv in "$@"; do echo "$kv" >> "$HERE/build/re3.env"; done
$ADB push "$HERE/build/re3.env" $D/re3.env > /dev/null
$ADB logcat -c
$ADB shell am start -n com.re3thor.game/.GameActivity > /dev/null
sleep "$WAIT"
$ADB shell cat $D/re3.log > "$HERE/build/re3.log" || true
$ADB logcat -d > "$HERE/build/logcat.txt" || true
$ADB exec-out screencap -p > "$HERE/build/screen.png" || true
echo "alive: $($ADB shell pidof com.re3thor.game || echo no)"
wc -l < "$HERE/build/re3.log"
