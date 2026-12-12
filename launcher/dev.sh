#!/usr/bin/env bash
# Header Doc:
# - Purpose: Fast local development helper for Gomzen Launcher (com.gomzen.launcher) on Windows (git-bash) to launch the emulator, build/deploy the fullDebug APK, set default HOME, and capture screenshots.
# - Used by: Local developers running ./dev.sh {emu|deploy|home|shot} from launcher/.
# - Dependencies: Gradle 8.14.8 (assembleFullDebug), Android SDK adb/emulator, AVD launcher_api36, launcher/app/build.gradle.kts.
# - Public entries: Subcommands emu, deploy (default), home, shot.
# - Side effects: Starts Android emulator, builds app-full-debug.apk, installs/launches APK via adb, updates default HOME activity, or writes launcher/screen.png.
set -euo pipefail

DIR="$(cd "$(dirname "$0")" && pwd)"
export JAVA_HOME="C:/Program Files/Microsoft/jdk-17.0.21.21-hotspot"
export ANDROID_SDK_ROOT="K:/Android/Sdk"
export ANDROID_HOME="K:/Android/Sdk"
export ANDROID_AVD_HOME="C:/Users/sanja/AppData/Local/Android/avd"

GRADLE="$LOCALAPPDATA/gradle-dist/gradle-8.14.8/bin/gradle.bat"
ADB="K:/Android/Sdk/platform-tools/adb.exe"
EMU="K:/Android/Sdk/emulator/emulator.exe"
APK="$DIR/app/build/outputs/apk/full/debug/app-full-debug.apk"
AVD="launcher_api36"

case "${1:-deploy}" in
  emu)
    nohup "$EMU" -avd "$AVD" -gpu host -no-snapshot -no-boot-anim >/dev/null 2>&1 &
    echo "Launching $AVD..."
    ;;
  deploy)
    cd "$DIR"
    "$GRADLE" --no-daemon --console=plain assembleFullDebug
    "$ADB" install -r "$APK"
    "$ADB" shell am start -n com.gomzen.launcher/.ui.HomeActivity
    ;;
  home)
    "$ADB" shell cmd package set-home-activity com.gomzen.launcher/.ui.HomeActivity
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
