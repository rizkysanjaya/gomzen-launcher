<!--
Header Doc:
- Purpose: Build, install, and architecture overview for the Gomzen Launcher Android project (`com.gomzen.launcher`).
- Used by: Developers building or deploying Gomzen Launcher locally via Gradle or `./dev.sh`.
- Dependencies: Gradle 8.14.8, Android SDK 36, JDK 17, `launcher/dev.sh`, `launcher/app/build.gradle.kts`.
- Public entries: Build commands, `./dev.sh` usage, module overview, build constraints.
- Side effects: None (documentation only).
-->
# Gomzen Launcher

A real, compiling Android launcher skeleton built from the analysis in
`../ANALYSIS.md` and the design decisions in `../PERSONALIZATION.md`.

Built and verified on this machine: Gradle 8.14.8 · AGP 8.13.2 · Kotlin 2.3.21 ·
compileSdk/targetSdk 36 · minSdk 26 · JDK 17.

```
app-debug.apk   (4.4 MB, package com.gomzen.launcher, HOME + LAUNCHER activity)
```

## Build it

```bash
export JAVA_HOME="C:/Program Files/Microsoft/jdk-17.0.21.21-hotspot"
export ANDROID_HOME="K:/Android/Sdk"
export ANDROID_AVD_HOME="C:/Users/sanja/AppData/Local/Android/avd"

# gradle is not on PATH on this machine; it lives here:
"$LOCALAPPDATA/gradle-dist/gradle-8.14.8/bin/gradle.bat" --no-daemon assembleDebug
```

Or use the included helper script:
```bash
./dev.sh emu      # start the Pixel 7 API 36 emulator window (on K:\Android)
./dev.sh deploy   # build debug APK, install, and launch HomeActivity
./dev.sh home     # set as default HOME and press Home
./dev.sh shot     # grab a screenshot to screen.png
```

`local.properties` already points at the SDK. Opening the folder in Android
Studio works too — it will regenerate the wrapper.

## Install / try it

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
# then: Home button -> choose launcher, or Settings > Apps > Default apps > Home app
```

## What is actually implemented

| File | Role |
|---|---|
| `LauncherApp.kt` | Koin module: repository, icon cache, layout store |
| `model/Slot.kt` | **the placement model** — span, align, extent, insets, z, section binding |
| `model/HomeItem.kt` | slots → flat rows + section marks for the rail |
| `data/AppRepository.kt` | `LauncherApps` inventory, runtime `Callback`, launch with `UserHandle` |
| `data/IconLoader.kt` | `getBadgedIcon` behind an `LruCache` |
| `data/LayoutStore.kt` | slot persistence (org.json), first-run defaults |
| `ui/SlotRowView.kt` | **where span/align/height are applied** — full-width row, sized child |
| `ui/HomeAdapter.kt` | section / app / placeholder view types |
| `ui/AlphabetRailView.kt` | letter rail, y → letter mapping |
| `ui/HomeActivity.kt` | wiring, back interception, launch animation, rail → scroll |

Working end to end: app inventory with work-profile support, live
install/uninstall updates, letter sections, rail jump, persisted layout,
span-aware rows.

## Deliberately not implemented yet

- **Widget hosting.** `BIND_APPWIDGET` is declared, but `AppWidgetHost`,
  the bind-permission flow and `APPWIDGET_HOST_RESTORED` handling are the next
  chunk. See `../BUILD-PLAN.md` §5 for the trap list — it is the biggest source
  of launcher bugs and deserves its own session.
- **Fonts.** `TypefaceRegistry` + `TypeSpec` are designed in
  `../PERSONALIZATION.md` §4, not coded.
- **Icons.** No mask/background/tint pipeline, no icon-pack parsing yet.
- **Slot editor UI.** The model supports half-width, right-aligned, 3-unit-tall
  rows; there is no UI to change them yet — edit the JSON in
  `SharedPreferences("layout")` or call `LayoutStore.save()`.
- **Notifications / badges.** No `NotificationListenerService` yet.
- **Search.** None.

## Two build constraints worth knowing

1. `androidx.core` is pinned to 1.17.0 via `resolutionStrategy.force`.
   1.18+ requires `compileSdk 37` **and** AGP 9.1+. When you move to AGP 9,
   remove the force block and bump `compileSdk` — otherwise the build fails at
   `checkDebugAarMetadata` with a very clear message.
2. Gradle lives in `$LOCALAPPDATA/gradle-dist`, not on PATH. Generate a wrapper
   (`gradle wrapper`) once you open this in Android Studio so the project is
   self-contained.
