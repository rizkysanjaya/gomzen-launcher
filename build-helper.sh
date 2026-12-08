#!/usr/bin/env bash
# Build the launcher. Kills the emulator first: this 16GB host cannot compile
# Kotlin while qemu holds ~2.5GB (Kotlin daemon dies with "Connection reset",
# or in-process with "unsafe memory access").
#
# Usage: bash build-helper.sh [gradle tasks...]
#        bash build-helper.sh              # -> assembleDebug
set -u

export JAVA_HOME="C:/Program Files/Microsoft/jdk-17.0.21.21-hotspot"
export ANDROID_HOME="K:/Android/Sdk"
export ANDROID_SDK_ROOT="K:/Android/Sdk"
export ANDROID_AVD_HOME="C:/Users/sanja/AppData/Local/Android/avd"

DIR="$(cd "$(dirname "$0")" && pwd)"
PROJ="$DIR/launcher"
GRADLE="$LOCALAPPDATA/gradle-dist/gradle-8.14.8/bin/gradle.bat"
ADB="K:/Android/Sdk/platform-tools/adb.exe"

if "$ADB" get-state >/dev/null 2>&1; then
  echo "== emulator running: shutting it down to free RAM =="
  "$ADB" emu kill >/dev/null 2>&1 || true
  for _ in $(seq 1 25); do
    tasklist 2>/dev/null | grep -qi qemu-system || break
    sleep 1
  done
fi

cd "$PROJ" || exit 1
tasks=("$@")
[ ${#tasks[@]} -eq 0 ] && tasks=(assembleDebug)

"$GRADLE" --no-daemon --console=plain "${tasks[@]}" > build.log 2>&1
rc=$?
echo "EXIT=$rc"
grep -E "^e: |FAILURE|BUILD " build.log | head -20
if [ "$rc" -eq 0 ]; then
  echo "APK: $PROJ/app/build/outputs/apk/debug/app-debug.apk"
fi
exit "$rc"
