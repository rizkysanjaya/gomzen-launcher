# Making it yours — placement, type, icons

You said: flexible placement of widgets/objects, my own font, my own icons, "more me centered".

That is a *different* architecture from Niagara, not a tweak on top of it. Niagara's list owns the y-axis **and** the x-axis — every row is full-width, same height rhythm, same alignment. You're asking to own x, width, height, insets and z. That's the right instinct for a personal launcher, but it costs you three specific things, and you need to decide how much you're willing to pay before writing the layout manager.

---

## 1. The one decision: which degrees of freedom

| Model | y | x / width | Reality |
|---|---|---|---|
| **A. Grid** (Nova, Lawnchair) | cell row | cell column + span | Free placement, dead one-handed reach, letter rail becomes meaningless, widgets dominate a fixed cell |
| **B. List + lateral freedom** ← recommended | owned by scroll (monotonic) | **yours**: width fraction or dp, alignment, insets, z | "1.5-D" placement: you still scroll one-handed through letters, but each row can be half-width, right-aligned, 320dp tall, inset 12dp, overlapping the next |
| **C. Free canvas** | absolute px | absolute px | True freeform widget board. No rail, no sections, no predictable fast-scroll. Hit-testing needs z-order. This is a *different product* |

Build **B** as your home surface. If you want C, give it its own page in a pager — a `FrameLayout` with absolutely-positioned children inside a scrollable container — and don't try to blend the two: their scroll physics and their section model are incompatible.

What B buys you: you keep the letter rail, you keep thumb-reach, and you get 90% of "placed how I want". What it costs: widgets can't be laid side by side unless you add a horizontal container slot.

---

## 2. The slot model

Everything in the list is a slot. Slots are what you persist; `HomeItem`s are what you render.

```kotlin
sealed interface SlotContent {
    data class App(val component: ComponentName, val user: UserHandle) : SlotContent
    data class Widget(val appWidgetId: Int) : SlotContent
    data class Shortcut(val pkg: String, val shortcutId: String, val user: UserHandle) : SlotContent
    data class Folder(val id: String) : SlotContent
    data class Builtin(val kind: Kind) : SlotContent   // Clock, Weather, Search, Spacer, Divider, Agenda
    data class Custom(val path: String) : SlotContent  // your own image/view
}

/** 0f..1f of the content width, measured after insets */
@JvmInline value class Fraction(val v: Float)

sealed interface Span {
    data class Of(val f: Fraction) : Span      // 0.5, 0.66, 1.0
    data class Dp(val dp: Int) : Span          // 240dp — may overflow on narrow screens, clamp it
    object FillInsets : Span                   // 1.0 minus insets
}

sealed interface Extent {
    object Wrap : Extent
    data class Dp(val dp: Int) : Extent
    data class Ratio(val wOverH: Float) : Extent        // 1.0 = square
    /** height in "row units" — keeps the list on a rhythm, keeps scroll math sane */
    data class Units(val n: Int) : Extent
}

enum class Align { Start, Center, End }

data class Slot(
    val id: String,                  // stable: "a:com.foo/.Main#u0", "w:<appWidgetId>", "x:<uuid>"
    val content: SlotContent,
    val span: Span = Span.FillInsets,
    val align: Align = Align.Start,
    val extend: Extent = Extent.Wrap,
    val insets: IntArray = intArrayOf(0, 0, 0, 0),  // l,t,r,b dp
    val lateralOffset: Int = 0,      // dp, applied after align — lets you nudge off-grid
    val z: Int = 0,                  // draw order for overlaps
    val section: SectionBinding = SectionBinding.Own
)

sealed interface SectionBinding {
    /** this slot owns a letter in the rail (apps usually do) */
    object Own : SectionBinding
    /** draws inside the previous section, no letter */
    object Inherit : SectionBinding
    /** hidden from sections entirely (e.g. a search bar pinned at top) */
    object None : SectionBinding
}
```

Three rules that keep this from turning into a bug farm:

1. **`Units` before `Dp`.** If every slot is wrap-content with arbitrary heights, the scroll bar and the letter rail both lose their proportional mapping and `scrollToPosition` starts visibly jumping. Row-unit heights keep a rhythm you can reason about; dp/wrap are escape hatches for widgets.
2. **Snap spans.** Offer 0.5 / 0.66 / 1.0 in the editor instead of a free slider. Free widths explode your `viewType` space and make reordering ambiguous.
3. **Overlap is opt-in and bounded.** If `z` differs, you're drawing outside your slot rect → the parent needs `clipChildren=false` and your `LayoutManager` must not assume each child occupies only its own band. Keep overlap to decorative items (clock behind a widget) and refuse it for anything tappable that sits under something else.

---

## 3. What breaks, and where

| Thing | What goes wrong | Fix |
|---|---|---|
| `computeVerticalScrollOffset` | wrong if you multiply `position * rowHeight` | accumulate real laid-out heights in a prefix array, invalidate on layout |
| Letter rail | sections must come from slots, not app list | build `List<SectionMark>` during list construction; only `Own` slots emit a letter |
| Recycling | `RecyclerView` caches by viewType, so half-width and full-width rows share a pool and re-measure every bind | encode `viewType = contentType * 4 + spanBucket` (and height bucket if `Units`) |
| Fast-scroll precision | wrapping widgets break the rhythm → rail jumps | use `Units` for widgets, or accept a "snap to nearest slot" on rail release |
| Drag to reorder | lateral positions make drop targets ambiguous | **don't** do free drag; do long-press → slot editor sheet with width/align/height/inset/z controls, plus up/down reorder. One-handed and debuggable. |
| Widget measurement | `AppWidgetHostView` needs an explicit size | call `updateAppWidgetSize(null, w, h, w, h)` from your slot's measured rect, and re-call on span change |

Also: `ItemTouchHelper` and a custom `LayoutManager` fight each other on `TranslationY`. If you allow drag at all, drag in the adapter's slot list and call `notifyItemMoved`, never translate views yourself.

---

## 4. Type

```kotlin
sealed interface FontSource {
    data class Bundled(val id: Int) : FontSource                 // R.font.your_face
    data class Installed(val path: String) : FontSource          // copied into filesDir/fonts
    data class System(val family: String) : FontSource
}

data class TypeSpec(
    val family: FontSource,
    val weight: Int = 400,
    val italic: Boolean = false,
    val sizeSp: Float = 14f,
    val letterSpacingEm: Float = 0f,
    val casing: Casing = Casing.None,     // None | Upper | SmallCaps
)
```

- **User-picked fonts:** `ActivityResultContracts.OpenDocument` → you get a `content://` URI, and `Typeface.createFromFile` wants a path. Copy the stream once into `filesDir/fonts/<sha256>.ttf` and build from that; keep the URI in prefs only as provenance.
- **Cache aggressively.** A `Typeface` parse is ~5–30 ms. Build once per `TypeSpec`, hold in a `TypefaceRegistry`, never inside `onBindViewHolder`.
- **SmallCaps can't be faked in one `TextView`.** Either ship a real small-caps face, or use a `Spannable` with `RelativeSizeSpan(0.8f)` on the capitals. For your letter rail, draw with `Paint` and `StaticLayout` so you control per-glyph size — that's also how you get Niagara's bulging-letter effect.
- **Where type earns its keep:** the letter rail, section headers, and the clock. Body rows should stay boring; a launcher that sets app names in a display face looks broken, not personal.
- `android:textAllCaps` applies a transform after layout and will break letter-spacing and your rail metrics. Do casing yourself.

---

## 5. Icons

Resolution order — implement it as one function and never bypass it:

```
user override  →  icon pack  →  adaptive icon (theme mask+bg)  →  system icon
```

```kotlin
data class IconKey(
    val component: ComponentName, val user: UserHandle,
    val shape: ShapeId, val bg: BackgroundId, val density: Int,
)
```

**Layers:** mask (`Path`) · background (`Shader` or color) · glyph (app icon or themed). This is exactly Niagara's `icon.icon_pack.anycons` structure — their variants are `Material`, `Outline`, `Dots`, `Watercolor`, `Sticker`, `Marble`, `Bright`, `OutlineChroma`, each with its own `ColorPalette`/`Thickness`/`Shape` config. They are **not** hand-drawn per app: they take the app's foreground layer, normalize it into a 108dp viewport, and push it through a style. That's why they can ship an "icon pack" that covers every app.

To do that yourself:

```kotlin
val d = ai.getBadgedIcon(density)                     // may be AdaptiveIconDrawable
val fg = (d as? AdaptiveIconDrawable)?.foreground ?: d
// normalize fg into a 108dp box, then:
canvas.saveLayer(0f, 0f, w, h, null)                  // isolate
paint.colorFilter = PorterDuffColorFilter(tint, SRC_IN)
paint.shader = LinearGradient(...)                    // or a pattern shader
canvas.drawRect(...)                                  // fill glyph with your style
drawMask(canvas, shapePath, PorterDuff.Mode.DST_IN)   // apply your shape
canvas.restore()
```

`AdaptiveIconDrawable` does not expose the `<monochrome>` layer publicly; don't promise monochrome theming you can't read. Tinting the foreground is the reliable path.

**Icon packs:** query `Intent("org.adw.launcher.THEMES")`, open the pack's `appfilter.xml` through `pm.getResourcesForApplication(packPkg)`, parse `item component="ComponentInfo{pkg/cls}" drawable="name"`, resolve `drawable` in the pack's resources. Parsing is slow (hundreds of entries) — serialize the resulting map to JSON keyed by pack versionCode and load it next launch.

**Per-app custom icons:** SAF pick → copy to `filesDir/icons/<componentHash>.webp` → decode at the target density → cache. This is the feature that actually makes the home screen feel like yours; build it in v1, not v2.

---

## 6. How this changes the build order

Insert between BUILD-PLAN steps 5 and 6:

| 5b | Slot model + `Span`/`Align`/`Extent` + slot editor sheet | you can make a row half-width, right-aligned, 2 units tall, and it survives reboot |
| 5c | Section rebuild from slots (`SectionMark` list) | rail still lands on the right app after reordering |
| 3b | `TypefaceRegistry` + rail/header type specs | your font renders in the rail at any weight |
| 11 → 11a | icon resolution pipeline (override → pack → mask/bg) | same app can appear in three styles without touching assets |

Font goes early because the rail is the one place it's structurally load-bearing. Icons go late because the pipeline is only worth building once the list is stable.

---

## 7. The honest tension

Flexible lateral placement and a letter rail pull in opposite directions: the rail assumes rows are predictable vertical stops. You can keep both, but only if you accept **snapped spans + row-unit heights** for app rows and reserve free width/height for widgets and built-ins. If you insist on free width *and* free height everywhere, drop the rail and go full canvas (model C) — because a rail over a chaotic canvas is a rail that lies about where things are.
