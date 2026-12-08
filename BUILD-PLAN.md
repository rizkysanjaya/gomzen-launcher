# Build your own vertical-list launcher — engineering plan

Companion to `ANALYSIS.md`. That file describes Niagara; this one describes **your** build, using the same architecture where it earns its keep and different choices where Niagara's are legacy.

Target: an Android launcher, single-column list with a letter rail, widgets mixed into the list, your own visual language. Tweaks to be decided per-feature.

---

## 0. Stack decisions (lock these first)

| Decision | Pick | Why |
|---|---|---|
| Language | Kotlin 2.x | Niagara is Kotlin; nothing here needs Java |
| UI | **Jetpack Compose for every screen except the home list**; the home list is `RecyclerView` + custom `LayoutManager` | A 500–2,000-item scroll surface with mixed view types and elastic overscroll is still a Views problem. Compose `LazyColumn` can do it, but custom `LayoutManager` gives you exact control of scroll physics, recycling and `ItemDecoration`. Niagara made this exact split (33 Compose classes, Views for the list). |
| DI | **Koin** (or Hilt — pick one, don't hand-roll) | Niagara: Koin via `androidx.startup` initializer |
| Prefs | DataStore (Preferences or Proto) | Niagara: DataStore + Room |
| Images | Coil 3 for network, **your own `LruCache` for launcher icons** | Launcher icons are the #1 jank source; Coil's async machinery is overkill for an already-local `Drawable` |
| minSdk | 26 (same as Niagara) | `LauncherApps`, `AdaptiveIconDrawable`, `GLOBAL_ACTION_LOCK_SCREEN`(28), widgets all fine |
| targetSdk | 36 | predictive back, notification permission, foreground-service types |

---

## 1. Manifest skeleton

```xml
<uses-permission android:name="android.permission.QUERY_ALL_PACKAGES"/>
<uses-permission android:name="android.permission.BIND_APPWIDGET"/>
<uses-permission android:name="android.permission.EXPAND_STATUS_BAR"/>
<uses-permission android:name="android.permission.SET_WALLPAPER"/>
<uses-permission android:name="android.permission.VIBRATE"/>
<uses-permission android:name="android.permission.POST_NOTIFICATIONS"/>
<uses-permission android:name="android.permission.REQUEST_DELETE_PACKAGES"/>
<uses-permission android:name="android.permission.RECEIVE_BOOT_COMPLETED"/>
<!-- optional, each one is a user grant -->
<uses-permission android:name="android.permission.PACKAGE_USAGE_STATS" tools:ignore="ProtectedPermissions"/>
<uses-permission android:name="android.permission.READ_CALENDAR"/>
<uses-permission android:name="android.permission.READ_CONTACTS"/>
<uses-permission android:name="android.permission.ACCESS_COARSE_LOCATION"/>

<queries>
  <intent><action android:name="org.adw.launcher.THEMES"/></intent>  <!-- icon packs -->
</queries>

<application android:name=".LauncherApp" android:enableOnBackInvokedCallback="true"
             android:extractNativeLibs="false">

  <activity android:name=".ui.HomeActivity"
      android:exported="true"
      android:launchMode="singleTask"
      android:taskAffinity=""
      android:clearTaskOnLaunch="true"
      android:stateNotNeeded="true"
      android:screenOrientation="nosensor"
      android:windowSoftInputMode="adjustResize|stateAlwaysHidden"
      android:theme="@style/HomeTheme">
    <intent-filter>
      <action android:name="android.intent.action.MAIN"/>
      <category android:name="android.intent.category.HOME"/>
      <category android:name="android.intent.category.LAUNCHER"/>
      <category android:name="android.intent.category.DEFAULT"/>
    </intent-filter>
  </activity>

  <!-- mandatory if you use PACKAGE_USAGE_STATS, or Play rejects the app -->
  <activity android:name=".ui.PermissionUsageActivity" android:exported="true"
      android:permission="android.permission.START_VIEW_PERMISSION_USAGE"
      android:excludeFromRecents="true" android:autoRemoveFromRecents="true">
    <intent-filter>
      <action android:name="android.intent.action.VIEW_PERMISSION_USAGE"/>
      <action android:name="android.intent.action.VIEW_PERMISSION_USAGE_FOR_PERIOD"/>
      <category android:name="android.intent.category.DEFAULT"/>
    </intent-filter>
  </activity>

  <!-- system asks you to confirm a pin request -->
  <activity android:name=".ui.AddItemActivity" android:exported="true"
      android:theme="@style/TransparentTheme" android:excludeFromRecents="true">
    <intent-filter>
      <action android:name="android.content.pm.action.CONFIRM_PIN_SHORTCUT"/>
      <action android:name="android.content.pm.action.CONFIRM_PIN_APPWIDGET"/>
    </intent-filter>
  </activity>

  <service android:name=".notif.NotifListener" android:exported="true"
      android:permission="android.permission.BIND_NOTIFICATION_LISTENER_SERVICE">
    <intent-filter><action android:name="android.service.notification.NotificationListenerService"/></intent-filter>
  </service>

  <receiver android:name=".widget.WidgetsRestoredReceiver" android:exported="true">
    <intent-filter><action android:name="android.appwidget.action.APPWIDGET_HOST_RESTORED"/></intent-filter>
  </receiver>
</application>
```

Deliberately **absent**: any `PACKAGE_ADDED` receiver. You get package changes from `LauncherApps.Callback` at runtime.

---

## 2. Module layout

```
:app              HomeActivity, manifest, Koin wiring, onboarding
:core-ui          custom LayoutManagers, RubberBand*, FadingEdge, letter rail
:core-model       HomeScreenItem (HSI) model + diffing
:data-apps        LauncherApps wrapper, app registry, icon cache, icon packs
:data-prefs       DataStore schemas
:widget-host      AppWidgetHost lifecycle + widget-as-list-item
:notif-bridge     NotificationListenerService + badge aggregation
:feature-search   in-app search (+ optional web suggestions)
```

Niagara's equivalent is one module with 30 packages; do not copy that — the seams above are where you'll actually work.

---

## 3. The core model: one list item type

```kotlin
sealed interface HomeItem {
    val key: String                       // stable id for DiffUtil / RecyclerView
    val section: Char?                    // 'A'..'Z','#', or null for non-app rows
}

data class AppItem(
    override val key: String,             // "app:com.foo/.Main"
    override val section: Char,
    val component: ComponentName,
    val user: UserHandle,
    val label: CharSequence,
) : HomeItem

data class WidgetItem(override val key: String, val appWidgetId: Int) : HomeItem {
    override val section: Char? = null
}
data class ShortcutItem(override val key: String, val id: String,
                        val pkg: String, val user: UserHandle) : HomeItem {
    override val section: Char? = null
}
data class HeaderItem(override val key: String, val title: String) : HomeItem {
    override val section: Char? = null
}
object SectionLetter : HomeItem { override val key = "section"; override val section = null }
```

Rules that come straight out of Niagara's design:

- `key` must be stable across reloads or your scroll position jumps on every package change.
- `section` is the letter-rail contract: app items map to a letter, everything else is `null` and stays attached to its nearest app section. Do not compute sections inside the adapter — compute once when you build the list, so the rail can binary-search it.
- Keep the *presentation* model separate from the persisted layout. Persisted = `appWidgetId`s, pinned shortcuts, section order, favorites. Derived = the flattened list.

---

## 4. Data layer: apps

```kotlin
class AppRepository(private val ctx: Context) {
    private val la = ctx.getSystemService(LauncherApps::class.java)

    fun load(): List<AppItem> = la.getProfiles().flatMap { user ->
        la.getActivityList(null, user).map { ai ->
            AppItem(
                key = "app:${ai.componentName.flattenToString()}#${user.hashCode()}",
                section = sectionOf(ai.label),
                component = ai.componentName,
                user = user,
                label = ai.label,
            )
        }
    }

    private val cb = object : LauncherApps.Callback() {
        override fun onPackageAdded(p: String, u: UserHandle) = invalidate()
        override fun onPackageRemoved(p: String, u: UserHandle) = invalidate()
        override fun onPackageChanged(p: String, u: UserHandle) = invalidate()
        override fun onPackagesAvailable(p: Array<String>, u: UserHandle, r: Boolean) = invalidate()
        override fun onPackagesUnavailable(p: Array<String>, u: UserHandle, r: Boolean) = invalidate()
    }
    fun start() = la.registerCallback(cb)
    fun stop()  = la.unregisterCallback(cb)
}
```

Then launching — **never** use `PackageManager.getLaunchIntentForPackage` + `startActivity`; it loses the user handle and breaks work-profile apps and the launch animation:

```kotlin
la.startMainActivity(item.component, item.user, sourceBounds, opts)
```

`opts` = `ActivityOptions.makeCustomAnimation(...)` or `makeScaleUpAnimation(view, ...)` for your open animation. App details page:
```kotlin
la.startAppDetailsActivity(component, user, sourceBounds, opts)
```

Section letter for any locale — do **not** use `label.first()`:
```kotlin
fun sectionOf(label: CharSequence): Char {
    val c = Normalizer.normalize(label.toString(), Normalizer.Form.NFD).firstOrNull() ?: '#'
    return if (c.isLetter()) c.uppercaseChar() else '#'
}
```
That's Latin-only; for a real multi-locale launcher use `Collator` + ICU, and keep `#` for everything non-alphabetic.

### Icon loading (the part that decides whether your launcher feels fast)

```kotlin
val density = ctx.resources.displayMetrics.densityDpi
val icon = ai.getBadgedIcon(density)   // BADGED, not getIcon — work-profile badges + adaptive icons
```
- Decode off the main thread, one pass, at startup; cache in `LruCache<String, Drawable>` sized by count (~2 entries × app count) or by bytes.
- Invalidate the cache entry on `onPackageChanged` — not the whole cache.
- Never call `getBadgedIcon` from `onBindViewHolder`.

---

## 5. Widgets in a scrolling list (the hard one)

```kotlin
private val host by lazy { AppWidgetHost(ctx, HOST_ID) }   // HOST_ID in 0x100..0x2FF

override fun onStart() { host.startListening() }
override fun onStop()  { host.stopListening() }

val id = host.allocateAppWidgetId()
val mgr = AppWidgetManager.getInstance(ctx)
val provider = mgr.installedProviders.first { it.provider == picked }
if (mgr.bindAppWidgetIdIfAllowed(id, provider.provider)) {
    val view = host.createView(ctx, id, provider)   // this is an AppWidgetHostView
    // wrap it, then attach as a list item
} else {
    // user must grant: AppWidgetManager.ACTION_APPWIDGET_BIND with EXTRA_APPWIDGET_ID/PROVIDER
    startActivityForResult(bindIntent, REQ_BIND)
}
```

Platform pain you *will* hit, in order:

1. `AppWidgetHostView` inside a scrolling parent needs explicit height. Give your wrapper a `onMeasure` that reports the provider's `minHeight`/`minResizeHeight` and keep it out of `RecyclerView`'s recycled pool (`setIsRecyclable(false)` for the pooled item) or widgets will render blank after scroll.
2. Call `view.updateAppWidgetSize(null, w, h, w, h)` after first layout and on size change, or widgets won't resize their content.
3. Widgets that need configuration: `host.startAppWidgetConfigureActivityForResult(activity, id, 0, REQ_CONFIGURE, null)`.
4. `AppWidgetsRestoredReceiver` (`APPWIDGET_HOST_RESTORED`) must re-map restored IDs — this is why Niagara declares that receiver.
5. `BIND_APPWIDGET` is signature-level; you request it in the manifest and the *user* grants via the bind intent flow.

Do this after the app list works. It is the single largest source of bugs in every launcher ever written.

---

## 6. Notifications → badges

`NotificationListenerService` only:

```kotlin
class NotifListener : NotificationListenerService() {
    override fun onNotificationPosted(sbn: StatusBarNotification) { repo.upsert(sbn) }
    override fun onNotificationRemoved(sbn: StatusBarNotification) { repo.remove(sbn) }
    // then: repo.counts.groupBy { it.packageName } -> Map<String, Int> for badges
}
```
User must enable you in Settings → Notification access. Detect with
`Settings.Secure.getString(resolver, "enabled_notification_listeners")` and deep-link with
`Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS`.

There is **no** reliable badge API. Counting active notifications per package is what Niagara does (`notification/batching` classes exist for the aggregated view). `Notification.getNumber()` is app-provided and often wrong — prefer counting.

---

## 7. The list behaviour that makes it feel like Niagara

Order of work, because each layer invalidates the previous one if you do it out of order:

1. **Plain `LinearLayoutManager` + `RecyclerView`** with your `HomeItem` adapter. Correct scroll, correct keys, section headers as sticky decorations.
2. **Replace with a custom `LayoutManager`** when you need: variable row heights driven by the item type, snapping to sections, and a scroll offset you can map to a letter. Override `onLayoutChildren`, `scrollVerticallyBy`, `computeVerticalScrollOffset/Extent`, `canScrollVertically`, `generateDefaultLayoutParams`. Keep it dumb — layout only, no business logic.
3. **Elastic overscroll.** Do not hack `overScrollBy` in the LayoutManager. Wrap the list in a `MotionLayout` (or a custom `ViewGroup`) that translates/compresses the list on edge overscroll and springs back. Niagara's `RubberBandLayout` + `MotionLayoutRubberBandChild` + `ElasticDragDismissFrameLayout` trio is exactly that split: physics in a container, layout in the manager.
4. **Letter rail.** A separate `View` overlaying the right edge with `A`–`Z`+`#` drawn at computed intervals. Touch → map y to letter → `list.scrollToPosition(sectionIndex[letter])`. The "wave" is a `ValueAnimator` that scales/bulges letters as the thumb passes — the animation is decoration; the mapping is the feature.
5. **Fades and cutouts.** `FadingEdgeLayout`: two `LinearGradient` shader rects drawn over the list, alpha driven by scroll offset. Cutout: read `DisplayCutout` in `onApplyWindowInsets`, offset your top padding, never hardcode.
6. **Keyboard/DPAD.** `onKeyDown`/`dispatchKeyEvent` on the activity, moving selection by item. This is where launchers silently fail on Android TV and desktop mode.

---

## 8. Optional-but-high-value surfaces

| Feature | API | Note |
|---|---|---|
| Status-bar pull-down | `StatusBarManager.expandNotificationsPanel()` via reflection; needs `EXPAND_STATUS_BAR` | Reflection on a hidden class; works but is the most fragile thing you can ship. Accessibility fallback: `GLOBAL_ACTION_NOTIFICATIONS`. |
| Lock screen | Accessibility service + `GLOBAL_ACTION_LOCK_SCREEN` (API 28+) | Niagara's choice: no device-admin consent dialog |
| Wallpaper palette | `WallpaperManager.getWallpaperColors(FLAG_SYSTEM)` | Niagara explicitly does *not* use Material You; it derives its own palette from the wallpaper |
| Usage-based ordering | `UsageStatsManager.queryEvents(...)` | Requires `PACKAGE_USAGE_STATS` **and** `PermissionUsageActivity` |
| Shortcut pinning | receive `CONFIRM_PIN_SHORTCUT` in `AddItemActivity`, then `ShortcutManagerCompat.requestPinShortcut` / `LauncherApps.pinShortcuts` | |
| Shortcut listing/launch | `launcherApps.getShortcuts(ShortcutQuery().setPackage(pkg).setQueryFlags(FLAG_MATCH_DYNAMIC or FLAG_MATCH_MANIFEST or FLAG_MATCH_PINNED), user)` then `launcherApps.startShortcut(id, pkg, null, null, user)` | `ShortcutManager` alone misses work-profile apps |
| Icon packs | intent `org.adw.launcher.THEMES`; read the pack's `appfilter.xml` via `pm.getResourcesForApplication(packPkg)` then `getXml(R.xml...)`; map `ComponentName → drawableName` | Cache the resolved map; packs are slow to parse |
| Predictive back | `onBackInvokedDispatcher.registerOnBackInvokedCallback(PRIORITY_DEFAULT) {}` + `enableOnBackInvokedCallback="true"` | Must intercept back so the launcher doesn't close |
| Foldables | `WindowInfoTracker.getOrCreate(activity).windowLayoutInfo(activity)` → `FoldingFeature` | Niagara ships `androidx.window.sidecar` |
| Freeform / desktop | `resizeableActivity="true"`, `defaultWidth/Height`, `gravity` | Niagara declares 200dp defaults — launcher usable as a small floating window |

---

## 9. Suggested sequence

| # | Milestone | Done when |
|---|---|---|
| 1 | Project skeleton, Koin, theme tokens | app launches, empty list |
| 2 | `AppRepository` + `LauncherApps.Callback` | install/uninstall an app, list updates live |
| 3 | RecyclerView list + launch intent + icon cache | tapping launches the right app in the right profile; scroll is 60fps |
| 4 | Set as HOME, back-press interception, task flags | back doesn't kill it; it's the only thing on the home button |
| 5 | Sections + letter rail | touch-to-jump works, fast-scroll doesn't jump |
| 6 | Custom `LayoutManager` + elastic overscroll | feels right, no recycled-view corruption |
| 7 | DataStore persistence (pins, order, hidden apps) | reboot keeps layout |
| 8 | Widget host in the list | widget survives scroll + reboot + restore |
| 9 | Notification listener + badges | badge counts match reality |
| 10 | Search (apps, contacts, settings, optional web) | |
| 11 | Icon packs / adaptive icon tuning | |
| 12 | Onboarding + permission ladder | first-run user can reach a working home screen |

Two weeks of focused work gets you a real launcher at step 7. Steps 8 and 9 are where launchers get abandoned.

---

## 10. What I'd take from Niagara, and what I wouldn't

**Take:** the single heterogeneous HSI list · a dedicated `LayoutManager` over decoration hacks · physics-in-a-container + layout-in-the-manager · freeform window flags · `LauncherApps.Callback` instead of manifest receivers · accessibility lock instead of device-admin · Firebase/analytics collection disabled in the manifest and enabled after consent · an exported provider bridge if you want third-party integrations · theme import/export as a document type.

**Don't take:** 12,480 classes in one module · obfuscating your own code to the point where a stack trace is unreadable (keep a `mapping.txt` for symbolication) · rolling your own theming engine before you have users · an on-device AI agent bridge before the list even scrolls.

---

## 11. Open questions you need to answer before step 5

1. Column count on tablets — one column everywhere (Niagara's default) or a grid above 600dp?
2. Do letter sections bind to first letter only, or do you want "frecency"-ordered sections?
3. Widgets inline in the flow, or in a separate pane?
4. Folders — nested list items, or a separate screen?
5. Which of Niagara's Pro features are in *your* v1? (themes, icon packs, hidden apps, search providers)
