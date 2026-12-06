#!/bin/sh
# Build the public APK: no game code in it. It makes the game on the phone from the user's own
# ResidentEvil3.exe (lift with pcrecomp, compile and link with clang, about 3 minutes on the
# AYN Thor), so it can be shared. Output: build/re3-recomp-<version>.apk (the version from git describe).
#
# Needs what tools/build_android.sh needs, plus the project's .venv (capstone's Python part is
# packed from it). Downloads the pinned Termux packages (clang, lld, Python, capstone; about
# 75 MB) into build/termux the first time.
# Env: as build_android.sh (DEV_TOOLS, ANDROID_HOME, ...), JAVA_HOME, GRADLE.
set -eu
HERE=$(cd "$(dirname "$0")/.." && (pwd -W 2>/dev/null || pwd))
DEV_TOOLS=${DEV_TOOLS:-$(cd ~ && (pwd -W 2>/dev/null || pwd))/dev-tools}
export DEV_TOOLS
ANDROID_HOME=${ANDROID_HOME:-$DEV_TOOLS/android-sdk}
NDK=${NDK:-$(ls -d "$ANDROID_HOME"/ndk/* | tail -1)}
PCRECOMP=${PCRECOMP:-$DEV_TOOLS/pcrecomp}
PLMPEG=${PLMPEG:-$DEV_TOOLS/pl_mpeg}
JDK=${JAVA_HOME:-$(ls -d "$DEV_TOOLS"/jdk-17* | head -1)}
GRADLE=${GRADLE:-$(ls -d "$DEV_TOOLS"/gradle-*/bin/gradle | tail -1)}
PY="$HERE/.venv/Scripts/python.exe"; [ -x "$PY" ] || PY="$HERE/.venv/bin/python"

# the runtime (and SDL2), with pcrecomp's patches applied; no game code
RUNTIME_ONLY=1 sh "$HERE/tools/build_android.sh"
HERE="$HERE" PCRECOMP="$PCRECOMP" PLMPEG="$PLMPEG" TERMUX="$HERE/build/termux" \
  NDK_TC="$(ls -d "$NDK"/toolchains/llvm/prebuilt/* | head -1)" "$PY" "$HERE/tools/pack_ondevice.py"
( cd "$HERE/android" && JAVA_HOME="$JDK" ANDROID_HOME="$ANDROID_HOME" "$GRADLE" --no-daemon -q -Pondevice=true clean assembleDebug )
APK="$HERE/build/re3-recomp-$(git -C "$HERE" describe --tags --always --dirty).apk"
cp "$HERE/android/app/build/outputs/apk/debug/app-debug.apk" "$APK"
ls -la "$APK"
