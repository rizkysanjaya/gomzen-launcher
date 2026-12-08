#!/usr/bin/env bash
# Fast dev loop for id.sanja.launcher on Windows (git-bash)
# Usage:
#   ./dev.sh emu      -> launch the launcher_api36 emulator window
#   ./dev.sh deploy   -> build debug APK, install on emulator, open HomeActivity
#   ./dev.sh home     -> set id.sanja.launcher as default HOME on emulator
#   ./dev.sh shot     -> capture screenshot to ./screen.png
set -euo pipefail

DIR="$(cd "$(dirname "$0")" && pwd)"
export JAVA_HOME="C:/Program Files/Microsoft/jdk-17.0.21.21-hotspot"
export ANDROID_SDK_ROOT="K:/Android/Sdk"
export ANDROID_HOME="K:/Android/Sdk"
export ANDROID_AVD_HOME="C:/Users/sanja/AppData/Local/Android/avd"

GRADLE="$LOCALAPPDATA/gradle-dist/gradle-8.14.8/bin/gradle.bat"
ADB="K:/Android/Sdk/platform-tools/adb.exe"
EMU="K:/Android/Sdk/emulator/emulator.exe"
APK="$DIR/app/build/outputs/apk/debug/app-debug.apk"
AVD="launcher_api36"

case "${1:-deploy}" in
  emu)
    nohup "$EMU" -avd "$AVD" -gpu host -no-snapshot -no-boot-anim >/dev/null 2>&1 &
    echo "Launching $AVD..."
    ;;
  deploy)
    cd "$DIR"
    "$GRADLE" --no-daemon --console=plain assembleDebug
    "$ADB" install -r "$APK"
    "$ADB" shell am start -n id.sanja.launcher/.ui.HomeActivity
    ;;
  home)
    "$ADB" shell cmd package set-home-activity id.sanja.launcher/.ui.HomeActivity
    "$ADB" shell input keyevent KEYCODE_HOME
    ;;
  shot)
    "$ADB" exec-out screencap -p > "$DIR/screen.png"
    echo "Saved $DIR/screen.png"
    ;;
  *)
    echo "Usage: $0 {emu|deploy|home|shot}"
    exit 1
    ;;
esac
