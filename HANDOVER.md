<!--
Header Doc:
- Purpose: Project architecture and environment handover guide for Gomzen Launcher (`com.gomzen.launcher`).
- Used by: Engineers and AI agents onboarding onto the Gomzen Launcher repository.
- Dependencies: `launcher/`, `ANALYSIS.md`, `BUILD-PLAN.md`, `PERSONALIZATION.md`.
- Public entries: Architecture map, toolchain setup, build/emulator loop, key design decisions.
- Side effects: None (documentation only).
-->
# HANDOVER — Gomzen Launcher

Everything another agent (or you) needs to pick this up. Written 2026-12-08.

---

## 1. What this project is

An Android launcher, package `com.gomzen.launcher`, built as a **1:1 reproduction of
Niagara Launcher 1.16.40** (`bitpit.launcher`). Once parity is close enough, we
start customizing: flexible per-slot placement, own fonts, own icons.

Repo root: `C:\Users\sanja\OneDrive\Documents\Hermes Project\niagara-clone`

```
ANALYSIS.md        static breakdown of the Niagara APK (read this first for architecture)
BUILD-PLAN.md      generic launcher engineering plan (widgets, notif, search APIs)
PERSONALIZATION.md the design for your custom placement/font/icon system
apk/               the target APK + all extracted evidence
launcher/          the actual Android project (this is the code)
```

---

## 2. Target APK + analysis artifacts

| File | What it is |
|---|---|
| `apk/niagara-1.16.40.apk` | the target. sha256 `c10be8a630bd00537a050510b525dbc105abfb9710da519580f4cd1414ae00cb` |
| `apk/ANALYSIS.md` → `../ANALYSIS.md` | full breakdown: R8 obfuscation, 652 readable classes, manifest, subsystems |
| `apk/AndroidManifest.decoded.xml` | decoded manifest, 697 lines |
| `apk/niagara-resources.txt` | **the money file** — 83,677 lines of `aapt2 dump resources`. Resource *names* survived R8, only file paths were shrunk. Every dimen/color/style value below came from here. |
| `apk/classes-bitpit.txt` | 652 unobfuscated class names |
| `apk/pkg.json`, `apk/pkg-full.json`, `apk/niagara-evidence.json` | REA evidence bundles |
| `apk/*.py` | the scripts used to extract/grep the above |

**Key finding:** the APK is **not** packed. Obscured by R8 (11,688 classes flattened
into `b/`, no `mapping.txt`) but resource names and layouts are fully readable.
To dump a layout: `aapt2 dump xmltree niagara-1.16.40.apk --file res/<x>.xml`,
where `<x>` is found by `grep -A2 "layout/home_tile_default$" niagara-resources.txt`.

---

## 3. The Android project

`launcher/` — Gradle 8.14.8 / AGP 8.13.2 / Kotlin 2.3.21 / compileSdk 36 / minSdk 26.

```
app/src/main/java/com/gomzen/launcher/
  LauncherApp.kt          Koin DI module (AppRepository, IconLoader, LayoutStore, LauncherPrefs)
  model/Slot.kt           Slot model: span, align, extent, insets, z, section binding
  model/HomeItem.kt       Slot -> flat rows + SectionMark list
  model/NiagaraState.kt   SurfaceMode (HOME/ALL_APPS/SEARCH), ListRow, WaveEntry builders
  data/AppRepository.kt   LauncherApps inventory, shortcuts, search/recent/favorite helpers
  data/IconLoader.kt      getBadgedIcon behind an LruCache
  data/LayoutStore.kt     slot persistence (org.json), first-run defaults
  data/LauncherPrefs.kt   ordered favorites, hidden apps, hide-labels & 24h clock toggles
  ui/Tokens.kt            ALL measured geometry constants (see section 4)
  ui/WallpaperTheme.kt    WallpaperColors -> light/dark text palette
  ui/AlphabetWaveView.kt  raised-cosine leftward wave bulge + floating 44dp handle pill
  ui/ClockView.kt         custom Paint clock matching BasicClockView bounds
  ui/SearchOverlayView.kt pull-down search bar (⋮/✕) + two-line recent rows
  ui/AppPopupView.kt      in-place card (`res/uU.xml`): shortcuts, favorite/move, hide, info, uninstall
  ui/SettingsSheetView.kt minimal core settings sheet (default home, toggles, hidden, favorites)
  ui/HomeAdapter.kt       clock + favorites/directory + rounded ripple + 0.95x press scale
  ui/HomeActivity.kt      3-mode surface, swipe gestures, wave, fading edges, adaptive system bars
```

Deleted on purpose: `SlotRowView.kt`, `WallpaperScrimView.kt` (the flexible-placement
row wrapper is **not** in the 1:1 clone; it comes back during customization).

### Build

```bash
cd launcher
bash ../build-helper.sh assembleDebug     # see section 6 — kills emulator first
# or manually:
export JAVA_HOME="C:/Program Files/Microsoft/jdk-17.0.21.21-hotspot"
export ANDROID_HOME="K:/Android/Sdk"
"$LOCALAPPDATA/gradle-dist/gradle-8.14.8/bin/gradle.bat" --no-daemon assembleDebug
```

Output: `launcher/app/build/outputs/apk/debug/app-debug.apk`

---

## 4. Measured geometry — the source of truth

Measured by running the real Niagara on a **1080×2400 / 420dpi (density 2.625)**
Pixel 7 AVD and reading `uiautomator dump` bounds. Cross-checked against
`apk/niagara-resources.txt`.

### Niagara's live view tree

```
RecyclerView            [105,0][928,2400]
  header ViewGroup      [105,136][928,818]    682px = 260dp
    time   View         [105,593][389,718]    125px, 48dp font
    date   TextView     [126,732][328,791]    14sp, secondary colour
  app row ViewGroup     [105,818][928,966]    148px = 56dp
    icon  ImageView     [121,834][237,950]    116px = 44dp, +16px x, +16px y
    label TextView      [290,863][912,922]    starts 290 = 20dp after icon
  recent row ViewGroup  [105,346][928,495]    149px = 57dp
    icon  ImageView     [121,371][221,471]    100px = 38dp, +25px y
    title TextView      [274,362][912,421]
    subtitle TextView   [274,426][912,479]    "Recently installed"
```

### Constants in `ui/Tokens.kt` (all verified against the APK)

| Constant | Value | Source |
|---|---|---|
| `LIST_INSET_START` | 40dp | RecyclerView x=105 / 2.625 |
| `LIST_INSET_END` | 58dp | 1080−928 / 2.625 |
| `HEADER_HEIGHT` | 260dp | 682px |
| `CLOCK_TEXT_DP` | 48dp | `dimen/default_clock_text_size` |
| `DATE_TEXT_SP` | 14sp | `dimen/secondary_text_size` |
| `CLOCK_BOTTOM_PAD` | 10dp | date bottom 791 → header bottom 818 |
| `CLOCK_DATE_GAP` | 5dp | time bottom 718 → date top 732 |
| `ROW_HEIGHT` | 56dp | 148px |
| `ICON_SIZE` | 44dp | 116px (`default_app_icon_size`, 44 at h800dp) |
| `ROW_ICON_INSET` | 6dp | 121−105 |
| `LABEL_GAP` | 20dp | 290−237 (`tile_icon_margin_end`) |
| `LABEL_TEXT_SP` | 16sp | `dimen/primary_text_size` |
| `RECENT_ICON_SIZE` | 38dp | 100px |
| `PRESS_SCALE` | 0.95f | `animator/selection_scale_down` |

Type: `Text.Primary.OnWallpaper` = 16sp `sans-serif-medium`, shadow dy 2 / radius 4 /
`#d0000000`. Colours: `color/on_background_dark`, `color/shadow` = `#d0000000`.

**Niagara's background on the test device sampled as (213,213,219) — a LIGHT
wallpaper, with dark adaptive text.** It does not dim the wallpaper. `WallpaperTheme`
picks the palette from `WallpaperManager.getWallpaperColors()` luminance (>0.55 = light).

---

## 5. Current parity status

Verified by A/B `uiautomator dump` on `launcher_api36` (1080×2400 / 420dpi):

| Element | Niagara | Clone | Δ |
|---|---|---|---|
| List column | `[105,0][928,2400]` | same | **0** |
| Header | `[105,136][928,818]` | `[105,136][928,819]` | 1px |
| App row | h=148 | `[105,928][928,1075]` (h=147) | 1px |
| Icon | `[121,834][237,950]` | `[121,943][237,1059]` | **0** (x) |
| Label x | 290 | `[290,977][912,1026]` | **0** |
| Time (`ClockView`) | `[105,593][389,718]` (h=125) | `[105,612][458,737]` (h=125) | **0** (x, h) |
| Date | `[126,732][328,791]` | `[126,750][294,793]` | **0** (x), +2px bottom |
| Section letter | short wrapped band | `[105,819][181,928]` (w=76, h=109) | wrapped |
| Search EditText | top pill `EditText` | `[126,168][880,315]` | verified |
| Recent row title / subtitle x | `274` | `[274,373][912,422]` / `[274,427][557,470]` | **0** (x) |

**Status of gaps (1:1 Core Niagara build, zero Pro/ads/bloat):**

1. **Section letter (`res/4c.xml`)** — **verified on emulator**: `FrameLayout(WRAP_CONTENT, WRAP_CONTENT)` + `20sp` `TextView` (`[105,819][181,928]` / `[105,297][184,406]`).
2. **Clock x-inset & height (`res/Br.xml`)** — **verified on emulator**: `ClockView` starts at `x=105`, `h=125px` (`[105,612][386,737]`, Δ 0px vs Niagara's `125px`), date at `x=126` (Δ 0px), live `ACTION_TIME_TICK` + 12h/24h support.
3. **Favorites Home ↔ All Apps ↔ AlphabetWave** — **verified on emulator**: Home shows Clock + curated Favorites (`Phone`, `Messages`, `Chrome`, `Camera`, `Photos`, `Calendar`) without A–Z headers; compact right-edge `AlphabetWaveView` (`★`, `A–Z`, `🔍`) renders with `64dp` cosine leftward bulge + `44dp` handle + `CLOCK_TICK` haptics and switches smoothly between Home, All Apps (`BackgroundTintView` dimming + fading edges), and Search.
4. **Pull-down search overlay (`res/NR.xml` `toolbar_box`) & "Recently installed" (`res/mB1.xml`)** — **verified on emulator**: `list`/`wave` hide cleanly (`INVISIBLE`) during search so zero text ghosts behind results; pill shows `⋮` (settings) when empty and `✕` when typing; two-line `57dp` recent rows align at `x=274`.
5. **In-place App Pop-up Card (`res/uU.xml`) & Core Settings Sheet** — **verified on emulator**: swipe-right or long-press opens `AppPopupView` with `LauncherApps` shortcuts (e.g. `New contact` on Phone), Favorite/Move, Hide, App Info, Uninstall; `SettingsSheetView` covers default home, hide-labels, 24h clock, hidden apps, and favorites curation.
6. **Optional future extensions (not required for core parity):** home widgets (`AppWidgetHost`), notification listener/badges, icon packs, and the custom slot editor in `PERSONALIZATION.md`.

---

## 6. Environment — read before building

**This machine cannot build and run the emulator at the same time.** 16 GB total.

| Piece | Location |
|---|---|
| Android SDK | `K:\Android\Sdk` (moved off `C:`, which is 100% full) |
| AVD | `C:\Users\sanja\AppData\Local\Android\avd\launcher_api36.avd` |
| Gradle 8.14.8 | `%LOCALAPPDATA%\gradle-dist\gradle-8.14.8` (not on PATH) |
| JDK | `C:\Program Files\Microsoft\jdk-17.0.21.21-hotspot` |

Symptom of the memory problem: Kotlin daemon dies with `Connection reset`, or
`InternalError: a fault occurred in a recent unsafe memory access`. Not a code bug.

`launcher/gradle.properties` already sets:
```
kotlin.compiler.execution.strategy=in-process
kotlin.incremental=false
org.gradle.parallel=false
org.gradle.jvmargs=-Xmx2048m -XX:MaxMetaspaceSize=768m
```

Loop that works today:
```bash
bash build-helper.sh       # kills emulator, builds, ~1 min
emulator -avd launcher_api36 -gpu host -no-snapshot -no-boot-anim   # ~2 min boot
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell am start -n com.gomzen.launcher/.ui.HomeActivity
```
Closing Brave (2.3 GB) would let both run at once — then it's a ~20 s loop.

Emulator notes: `K:` is a USB HDD, so the AVD **must** stay on NVMe `C:`. `-gpu host`
(nvidia RTX 4050); `angle_indirect` is not a valid value on emulator 37.3.10.
`-partition-size` max is 2047. `-no-snapshot` so it doesn't write a 2.5 GB RAM dump to `C:`.

Also installed on the emulator for A/B: the real Niagara (`bitpit.launcher`). Uninstall
with `adb uninstall bitpit.launcher` when done comparing.

---

## 7. Non-obvious decisions already made

- **`LauncherApps`, never `PackageManager`.** Only it returns the right activity per app,
  per user profile, with badges. Package changes come from `LauncherApps.Callback` at
  runtime — **no** `PACKAGE_ADDED` receiver (throttled and unreliable).
- **Launch with `launcherApps.startMainActivity(component, user, bounds, opts)`**, not
  `getLaunchIntentForPackage` — the latter loses the `UserHandle` and breaks work profiles.
- **Row height is fixed per type**, not wrap-content. A launcher's scrollbar and letter
  rail both assume a rhythm; wrap-content breaks `computeVerticalScrollOffset`.
- **The list column is inset via RecyclerView padding**, not per-row padding. That is how
  Niagara gets the symmetric gutter and clears the rail.
- **`androidx.core` pinned to 1.17.0** via `resolutionStrategy.force`. 1.18+ requires
  compileSdk 37 **and** AGP 9.1+; removing the pin fails at `checkDebugAarMetadata`.
- Manifest flags that make it behave like a home surface (copy these):
  `taskAffinity=""`, `clearTaskOnLaunch="true"`, `stateNotNeeded="true"`,
  `launchMode="singleTask"`, `screenOrientation="nosensor"`.
- Back is intercepted with `onBackPressedDispatcher.addCallback(this) { }`.

---

## 8. Customization design (when you get there)

`PERSONALIZATION.md` has the full plan. The short version:

- The `Slot` model in `model/Slot.kt` already supports span (`0.5/0.66/1.0`), align,
  height in row-units, insets, lateral offset and z-order. Nothing renders it yet —
  `HomeAdapter` currently ignores span and uses fixed heights.
- **Snap spans, don't offer a free slider.** Free width explodes viewTypes and makes the
  rail lie about where things are.
- **Row-unit heights over wrap-content** for apps; reserve free width/height for widgets
  and built-ins.
- **No free drag-and-drop.** Long-press → editor sheet with width/align/height/inset.
  Drag inside a custom `LayoutManager` fights `ItemTouchHelper` on `TranslationY`.
- Fonts: `TypeSpec` + a `TypefaceRegistry` cache (a parse is 5–30 ms, never in
  `onBindViewHolder`). SAF gives a `content://` URI which `Typeface.createFromFile`
  can't take — copy into `filesDir/fonts/<sha>.ttf` first.
- Icons: one resolution function `user override → icon pack → adaptive mask/bg → system`,
  cached by `(component, shape, bg, density)`. Niagara's "Anycons" never draws per app; it
  pushes the app's foreground layer through a style + shader + mask. Do that, don't
  hand-draw.

---

## 9. Tooling

- **REA 7.0.0** is installed and registered with Hermes (`mcp_servers.rea` in
  `%LOCALAPPDATA%\hermes\config.yaml`). JADX provider is configured:
  `REA_JADX_MCP_JAR=C:/Users/sanja/.local/share/rea/android/jadx-headless-mcp-0.8.0-all.jar`
  (sha256 verified `4b9a01c2…a2372`), `JAVA_HOME` = the JDK above.
  CLI works today: `npx -y rea-agents@latest inspect-android-package <apk> --json`.
- **Antigravity** (your new home for this): open the `launcher/` folder directly. It will
  regenerate a Gradle wrapper, which is better than depending on
  `%LOCALAPPDATA%\gradle-dist`. If it complains about `local.properties`, it already
  points at `K:\Android\Sdk`.
