package id.sanja.launcher.data

import android.content.Context
import id.sanja.launcher.model.Align
import id.sanja.launcher.model.Extent
import id.sanja.launcher.model.SectionBinding
import id.sanja.launcher.model.Slot
import id.sanja.launcher.model.SlotContent
import id.sanja.launcher.model.Span
import org.json.JSONArray
import org.json.JSONObject

/**
 * Persists the slot list. org.json on purpose: the schema is tiny, it is in the
 * platform, and it keeps the scaffold dependency-free. Swap to DataStore/Proto
 * when you add migrations.
 *
 * Content is stored as *stable keys*, never as live objects — a slot outlives the
 * process, the app and the work profile it points at.
 */
class LayoutStore(context: Context) {

    private val prefs = context.getSharedPreferences("layout", Context.MODE_PRIVATE)

    fun load(): List<Slot> {
        val raw = prefs.getString(KEY, null) ?: return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            (0 until array.length()).mapNotNull { i ->
                runCatching { decode(array.getJSONObject(i)) }.getOrNull()
            }
        }.getOrDefault(emptyList())
    }

    fun save(slots: List<Slot>) {
        val array = JSONArray()
        slots.forEach { array.put(encode(it)) }
        prefs.edit().putString(KEY, array.toString()).apply()
    }

    /** First-run layout: every app in one column, 64dp tall, letter-sectioned. */
    fun defaults(apps: List<AppRepository.InstalledApp>): List<Slot> = apps.map { app ->
        Slot(
            id = app.key,
            content = SlotContent.App(app.key),
            extend = Extent.Dp(64),
        )
    }

    private fun encode(slot: Slot): JSONObject = JSONObject().apply {
        put("id", slot.id)
        put("align", slot.align.name)
        put("section", slot.section.id)
        put("insetStart", slot.insetStartDp)
        put("insetEnd", slot.insetEndDp)
        put("insetTop", slot.insetTopDp)
        put("insetBottom", slot.insetBottomDp)
        put("lateralOffset", slot.lateralOffsetDp)
        put("z", slot.z)

        when (val span = slot.span) {
            is Span.Of -> {
                put("spanKind", "of")
                put("spanValue", span.fraction.toDouble())
            }

            is Span.Dp -> {
                put("spanKind", "dp")
                put("spanValue", span.dp)
            }

            Span.Fill -> put("spanKind", "fill")
        }

        when (val extent = slot.extend) {
            is Extent.Dp -> {
                put("extentKind", "dp")
                put("extentValue", extent.dp)
            }

            is Extent.Units -> {
                put("extentKind", "units")
                put("extentValue", extent.n)
            }

            Extent.Wrap -> put("extentKind", "wrap")
        }

        when (val content = slot.content) {
            is SlotContent.App -> {
                put("contentKind", "app")
                put("appKey", content.appKey)
            }

            is SlotContent.Widget -> {
                put("contentKind", "widget")
                put("appWidgetId", content.appWidgetId)
            }

            is SlotContent.Builtin -> {
                put("contentKind", "builtin")
                put("builtin", content.kind)
            }
        }
    }

    private fun decode(o: JSONObject): Slot {
        val span: Span = when (o.optString("spanKind", "fill")) {
            "of" -> Span.Of(o.optDouble("spanValue", 1.0).toFloat())
            "dp" -> Span.Dp(o.optInt("spanValue", 0))
            else -> Span.Fill
        }

        val extent: Extent = when (o.optString("extentKind", "wrap")) {
            "dp" -> Extent.Dp(o.optInt("extentValue", 0))
            "units" -> Extent.Units(o.optInt("extentValue", 1))
            else -> Extent.Wrap
        }

        val content: SlotContent = when (o.optString("contentKind", "builtin")) {
            "app" -> SlotContent.App(o.getString("appKey"))
            "widget" -> SlotContent.Widget(o.optInt("appWidgetId", -1))
            else -> SlotContent.Builtin(o.optString("builtin", "unknown"))
        }

        return Slot(
            id = o.getString("id"),
            content = content,
            span = span,
            align = runCatching { Align.valueOf(o.optString("align", "Start")) }.getOrDefault(Align.Start),
            extend = extent,
            insetStartDp = o.optInt("insetStart", 0),
            insetEndDp = o.optInt("insetEnd", 0),
            insetTopDp = o.optInt("insetTop", 0),
            insetBottomDp = o.optInt("insetBottom", 0),
            lateralOffsetDp = o.optInt("lateralOffset", 0),
            z = o.optInt("z", 0),
            section = when (o.optString("section", "Own")) {
                "Inherit" -> SectionBinding.Inherit
                "None" -> SectionBinding.None
                else -> SectionBinding.Own
            },
        )
    }

    private companion object {
        const val KEY = "slots_v1"
    }
}
