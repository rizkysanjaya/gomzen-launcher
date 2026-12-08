# Niagara Launcher 1.16.40 — static breakdown

**Target:** `apk/niagara-1.16.40.apk` · sha256 `c10be8a630bd00537a050510b525dbc105abfb9710da519580f4cd1414ae00cb` · 14,669,622 bytes
**Method:** REA 7.0.0 + jadx-headless-mcp 0.8.0 (Java 17), static only. The APK was never executed.
**Evidence files in this folder:** `niagara-evidence.json` (complete REA Evidence, 139 KB — contains the full decoded manifest + per-component inventory), `pkg-full.json`, `AndroidManifest.decoded.xml` (36,096 UTF-16 units, byte-exact), `classes-bitpit.txt` (652 readable class names), `class-*.json` (per-class member inventories).

Every claim below is tagged:
`[O]` observed in the manifest/resources/dex · `[I]` inference from structure · `[U]` unknown / not established.

---

## 1. Identity and build

| Field | Value | |
|---|---|---|
| package | `bitpit.launcher` | [O] |
| versionName / code | `1.16.40` / `1646` | [O] |
| minSdk / targetSdk | **26** (Android 8.0) / **36** (Android 16) | [O] |
| classes | 12,480 | [O] |
| resources | 1,985 | [O] |
| dex files | 2 (`classes.dex` 10.9 MB, `classes2.dex` ~1 KB — effectively single-dex) | [O] |
| native libs | 2 per ABI × 4 ABIs: `libandroidx.graphics.path.so`, `libdatastore_shared_counter.so` | [O] |
| Kotlin | 2.2.20, Gradle 9.6.1, Java target 11 | [O] `kotlin-tooling-metadata.json` |
| signature | **v2 only**, RSA/SHA-256, self-signed `CN=Peter Huber, O=–, L=Koenigsbrunn, DE`, serial `1BD0D1B7`, valid 2017→2042; declared content digest matches the APK; `self_consistent: true`, no v1, no v3, no rotation, no source stamp | [O] |
| packer | **none.** No jiagu/360/legu, no VM, no encrypted dex. Legalize R8 output. | [O] |
| obfuscation | **R8 with package flattening**: 11,688 classes repackaged into `b/`; 652 classes keep readable names under `bitpit.launcher.*`. Member names are obfuscated *even in the kept classes* — `HomeActivity` retains only framework overrides (`onCreate`, `onLayoutChange`, `dispatchKeyEvent`, …), everything else is `Rrm0CqVUIOQjOKR9v1O1BIBtMb`. No `mapping.txt` in the APK. | [O] |

**Consequence for you:** there is no honest way to read Niagara's business logic out of this APK at the source level. What *is* fully readable is architecture, capability surface, and every framework API it touches. That's what this document is.

---

## 2. Stack census (from the dex class-descriptor histogram)

| Concern | What's actually in the APK | |
|---|---|---|
| Main UI | **Views, not Compose.** AppCompat (18 classes) + RecyclerView + ConstraintLayout + Fragment + ViewPager-dots + Lottie + `com.bekawestberg.loopinglayout` | [O] |
| Compose | only **~33 classes** (`androidx/compose/ui`, `foundation`, `runtime`, `animation`, `material`) — a corner of the app, not the launcher surface | [O] |
| DI | **Koin** (`org/koin/core`), bootstrapped by `bitpit.launcher.core.startup.KoinInitializer` declared in `androidx.startup.InitializationProvider` | [O] |
| Persistence | DataStore-preferences (20 classes), Room present (`androidx.room.RoomDatabase`, `MultiInstanceInvalidationService` declared) | [O] |
| Async | kotlinx-coroutines | [O] |
| Net/serialization | OkHttp, kotlinx.serialization (11), Gson, protobuf (Sesame bridge) | [O] |
| Images | **Coil 3** | [O] |
| Media | media3 ExoPlayer/datasource/decoder/extractor (~60 classes) + `MediaSessionManager` referenced | [O] |
| Window/foldable | `androidx.window`, `window.sidecar`, `window.area`, `window.layout`; `enableOnBackInvokedCallback="true"` (predictive back on) | [O] |
| Analytics / monetization | Firebase (messaging, remoteconfig, crashlytics, analytics-connector, sessions, installations, abt), Play Billing, Play Core, Singular, Auth0, ML Kit + `com.google.android.apps.aicore.service.BIND_SERVICE` | [O] |
| **Not present** | **No Material You dynamic color** (no `DynamicColors`/`Monet`/`MaterialColors`), no `DevicePolicyManager`, no `SearchManager`, no `PredictedApp`/`Ranking` API | [O] |

That last row matters: Niagara's theming is 100% custom (121 + 30 + 25 + 65 classes). They own their palette instead of inheriting the wallpaper palette.

---

## 3. Manifest: the launcher capability surface

33 `uses-permission`, 56 components (25 activities, 2 aliases, 15 services, 9 receivers, 5 providers), 19 exported by declaration.

### 3.1 The home activity — the most instructive block in the whole APK

```xml
<activity android:name="bitpit.launcher.ui.HomeActivity"
    android:enabled="true" exported="true"
    android:taskAffinity=""  android:clearTaskOnLaunch="true"
    android:stateNotNeeded="true"  android:launchMode="singleTask"
    android:screenOrientation="nosensor"
    android:gravity="end|bottom"
    android:minWidth="200dp" android:minHeight="200dp"
    android:defaultWidth="200dp" android:defaultHeight="200dp"
    android:resizeableActivity="true"
    android:windowSoftInputMode="adjustResize|stateAlwaysHidden"
    android:resumeWhilePausing="true">
  <intent-filter>
    <action android:name="android.intent.action.MAIN"/>
    <category android:name="android.intent.category.LAUNCHER"/>
    <category android:name="android.intent.category.HOME"/>   <!-- the actual launcher -->
    <category android:name="android.intent.category.DEFAULT"/>
    <category android:name="android.intent.category.MONKEY"/>
  </intent-filter>
```

Read what each flag is doing: `taskAffinity=""` + `clearTaskOnLaunch` + `singleTask` + `stateNotNeeded` is the four-flag combination that makes a home activity behave like a system surface instead of an app (never stacked, never restored from a saved state, one instance forever). `nosensor` stops rotation jank on the list. And `gravity=end|bottom` + `minWidth/defaultWidth=200dp` + `resizeableActivity` means **Niagara declares itself as a small freeform/floating window** — that's the desktop-mode and tablet-pen-window trick, not an accident. `[O]` for the flags, `[I]` for the intent behind them.

`FakeActivity` is the same HOME filter with `enabled="false"` — a placeholder/probe used for launcher-role checks or debugging. `[I]`

### 3.2 In-app URL router

`HomeActivity` also owns five more intent filters `[O]`:

- `niagara://` with hosts `agenda`, `search`, `secret-command`, `complete-survey`
- `https://niagaralauncher.app/app-link/*`
- `http(s)://niagaralauncher.com/app-link/*`
- `http(s)://nlaun.ch/c/*` — short invite links
- `https://get.niagaralauncher.app`

Plus `asset_statements` meta-data = Digital Asset Links verification for those https links, and `OpenNiagaraFile` alias accepting `.nlb` / `.nlt` files (backup and theme import). A launcher shipping its own deep-link scheme and its own document type is a deliberate product decision — worth copying if themes/backup are on your roadmap.

### 3.3 System-integration components

| Component | Type | Why it exists | |
|---|---|---|---|
| `NotificationListener` | service, `BIND_NOTIFICATION_LISTENER_SERVICE` | reads notifications → badges, "notification HSI" list items, batched-notification sheet | [O] |
| `LockScreenService` | AccessibilityService (`res/xml/lock_screen_service`) | lock the phone — chose accessibility `GLOBAL_ACTION_LOCK_SCREEN` over DevicePolicyManager device-admin **because it needs no admin grant** | [O]+[I] |
| `AppWidgetsRestoredReceiver` | receiver, `APPWIDGET_HOST_RESTORED` | re-bind hosted widgets after a backup restore | [O] |
| `AddItemActivity` | activity | `CONFIRM_PIN_SHORTCUT` + `CONFIRM_PIN_APPWIDGET` — the system's "add this to home screen?" flow, which a launcher must own to show its own preview | [O] |
| `PermissionUsageActivity` | activity, `START_VIEW_PERMISSION_USAGE` | **mandatory** if you use `PACKAGE_USAGE_STATS`; Play rejects you without it | [O] |
| `SesameConfigActivity` | activity | `ninja.sesame.app.action.CONFIG_INTEGRATION` | [O] |
| `ninja.sesame.*.BeaconActivity` / `RelayActivity` | exported activities | third-party integration endpoints (Sesame search) | [O] |
| `ninja.sesame.*.CommandProvider` / `IconProvider` | exported providers | lets Sesame query commands/icons | [O] |
| `ApplyIconPackActivity` | activity, `bitpit.launcher.APPLY_ICONS` | icon pack apply flow | [O] |
| `CreateTheme` | alias → `ThemeEditorActivity` | accepts `SEND`/`ATTACH_DATA`/`CROP_AND_SET_WALLPAPER` for `image/*` — build a theme from any shared image | [O] |
| `BatchedNotificationsActivity`, `ThemeEditorActivity`, `SettingsActivity`, `PurchaseProActivity`, `ThemesActivity`, `AtAGlanceStylesActivity`, `WallpaperCollectionActivity`, `AccessDeniedActivity` | activities | feature screens | [O] |

**What is *not* in the manifest:** there is **no** `PACKAGE_ADDED/REMOVED/REPLACED` receiver. Package lifecycle is handled at runtime through `LauncherApps.Callback` (`LauncherApps`, `LauncherApps$Callback` both present in the dex). That is the correct modern pattern — manifest package broadcasts stopped being reliable long ago and are throttled. `[O]`+`[I]`

### 3.4 Privacy-ish details worth stealing

`[O]` Firebase analytics, crashlytics, performance and ad-id collection are all **disabled in the manifest** (`firebase_analytics_collection_enabled=false`, etc.) and enabled at runtime after consent. `firebase_messaging_auto_init_enabled=false`. `nfc.disable_beam_default=true`. `samsung.android.icon_container.has_icon_container=true` (Samsung adaptive-icon workaround). `<queries>` lists only `com.google.android.aicore`, Play Billing intents, and **`net.nurik.roman.muzei`** (Muzei wallpaper integration).

---

## 4. The architecture that actually makes it Niagara

### 4.1 Everything on the home screen is one type: HSI

`[O]` class names: `bitpit.launcher.screen.home.hsi.HomeScreenItemsFilter`, `WidgetPreviewHsi`, `WidgetPreviewHeaderHsi`, `ShortcutPreviewHsi`, `ShortcutPreviewHeaderHsi`, `BatchedNotificationHsi`.

**HSI = Home Screen Item.** Apps, widgets, shortcut previews, notifications and section headers are all items in *one* heterogeneous list model, rendered by *one* RecyclerView with multiple view types. This is the single most important design decision in the app and the reason the "one column, scroll through letters" interaction works at all — an app grid can't mix widgets and notifications into the scroll.

Everything else (filters, previews, the header rows) hangs off that model. Copy this first; it dictates your adapter, your persistence, and your diffing.

### 4.2 Custom layout managers, not ItemDecoration hacks

`[O]` `bitpit.launcher.ui`:

| Class | Role | |
|---|---|---|
| `HomeListLayoutManager` | the single-column list — the core scroll surface | [O] |
| `HomeTabletGridLayoutManager` | tablet / wide layout | [O] |
| `HomeIconPackGridLayoutManager` | icon-browsing grid | [O] |
| `RubberBandListLayoutManager`, `RubberBandLayout`, `MotionLayoutRubberBandChild`, `ElasticDragDismissFrameLayout` | the elastic overscroll physics — the "feel" | [I] |
| `FadingEdgeLayout` | top/bottom fade masks | [O] |
| `CutoutOverlayView` | display-cutout aware overlay | [O] |
| `CloseAppAnimationView` | the close animation when returning home | [O] |
| `AlphabetWaveView`, `AlphabetWaveHandle`, `preview/PreviewAlphabetWaveView` | the letter rail + its wave animation | [O] |
| `MaxLinearLayout`, `RoundedImageView`, `BackgroundRoundedTopView`, `ButtonDefaultBackground`, `ButtonOnBackground`, `SheetView`, `SettingsToolbar` | small hand-rolled widgets — they don't lean on Material components | [O] |

`HomeListLayoutManager` exposes only two non-framework methods in metadata, so the heavy lifting sits in an obfuscated base class. `[U]` how the letter-rail ↔ list scroll coupling is implemented internally.

`HomeActivity`'s surviving overrides tell you what the surface has to handle: `onLayoutChange`, `onGlobalLayout`, `onConfigurationChanged`, `dispatchKeyEvent`, `onKeyDown`, `onKeyUp`, `startSearch`, `recreate`, `onNewIntent`, `onWindowFocusChanged`, `onSharedPreferenceChanged`, `onEnterAnimationComplete`. That's a keyboard-navigable, search-integrated, preference-reactive, configuration-aware list. `[O]`

### 4.3 Subsystem map (readable package census — 652 classes)

| Package | Classes | What it is | |
|---|---|---|---|
| `backend/` | 171 | server-side client: analytics 44, purchase 24, weather 23, account 19, push 13, application/session 7, deviceverification 6, invite 6, takeout 6, trial 6, categorization 6, reward 6, attestation 5 | [O]+[I] |
| `theming/` | 121 (+`themes` 30) | theme engine; **`theming/sharing` alone is 65 classes** — theme export/import is a first-class product | [O] |
| `ataglance/` | 70 (clock 14) | the clock/weather/agenda strip; multiple clock styles are serializable models | [O] |
| `savesystem/` | 24 | state/preference persistence, incl. `GetPreferenceAgentFunction` (agent hooks) | [O]+[I] |
| `icon/` | 23 (+`icon_pack` 22) | icon packs, `Anycons` (their generated icon set: Material/Outline/Doodle/Dots/Watercolor/Sticker variants), custom-icon upload worker | [O] |
| `analytics/` | 15 (singular 3) | | |
| `backup/` | 13 (+widgets) | | |
| `settings/` `onboarding/` (flow_engine) `categorization/` `usage/` (survey) `genai/` `niagarald/` `secretcmd/` `widget/` `screen/` `text/` (RemoteFont) `shortcut/` `play_store/` `clicks/` (attestation) `notification/` (batching) `search/` (web_suggestions → DuckDuckGo DTO) `fcm/` `core/` `invite/` `weather/` `purchase/` `alphabet_wave/` `lock_screen/` `sesame/` `agent_bridge/` | — | | [O] |

Notable oddities: `genai/` + `agent_bridge/` + `screen/CurrentScreenAgentFunction` + the `aicore` binding permission = **an on-device AI agent surface** in the launcher, gated on Google's AICore. `[O]+[I]` `secretcmd/` (7 classes) is an easter-egg/command system behind the `niagara://secret-command` link.

---

## 5. Platform APIs it actually calls (verified present in the dex string pool)

| API | Present | Use | |
|---|---|---|---|
| `LauncherApps` + `LauncherApps$Callback` | yes | app inventory + package lifecycle | [O] |
| `AppWidgetHost`, `AppWidgetHostView`, `AppWidgetManager` | yes | widget hosting in-process | [O] |
| `NotificationListenerService` | yes | notification/badge data | [O] |
| `AccessibilityService` | yes | lock screen | [O] |
| `UsageStatsManager` | yes | usage-based ordering/insights | [O] |
| `AdaptiveIconDrawable`, icon-pack path | yes (`IconPack` × 35 string entries) | adaptive icons + third-party packs | [O] |
| `WallpaperManager`, `WallpaperColors` | yes | wallpaper palette, no Material You | [O] |
| `MediaSessionManager` | yes | now-playing surface | [O] |
| `KeyguardManager`, `VibrationEffect` | yes | lock state, haptics | [O] |
| `DevicePolicyManager`, `ShortcutManager`, `SearchManager` | **absent** | — | [O] |

---

## 6. Honest limits of this analysis

- Static decompiler output; **no runtime observation**, no device, no emulator. Nothing here claims "the app does X at runtime" — only "X is declared/referenced".
- 11,688 classes are R8-renamed with no mapping file. Package-level and class-level structure is trustworthy; **per-method behaviour inside `b/` is not established**.
- The signature check confirms the APK is internally consistent and self-signed by Niagara's cert; it does **not** prove APKPure served you an unmodified build of Niagara — see §7.
- Resource names were also shrunk (`res/` entries flattened to `a.xml`, `A1.xml`, …), so layout structure had to be read from code/metadata, not XML.

## 7. Provenance caution (the one real caveat)

v2-only, self-signed, single cert, digest matches the archive — i.e. the file is a correctly-signed Niagara build signed by Peter Huber's key. But a repackager who *re-signs* after modifying would produce a different cert, so the cert match is meaningful: this archive carries Niagara's original signature block. Keep the sha256 above as your reference hash, and if you ever ship anything derived from this, derive from *behaviour*, not from their assets or code.
