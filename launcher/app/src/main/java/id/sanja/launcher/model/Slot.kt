package id.sanja.launcher.model

/**
 * The persisted home layout is a list of Slots.
 *
 * y is owned by the scroll (monotonic, so the letter rail works); everything
 * lateral — span, alignment, height, insets, z — belongs to the slot.
 *
 * Content references are *stable keys*, not live objects, so a slot survives
 * process death, work-profile restarts and app reinstall. The repository
 * resolves `SlotContent.App.appKey` at bind time.
 */
sealed interface Span {
    /** fraction of the content width, 0f..1f */
    data class Of(val fraction: Float) : Span

    /** absolute width; clamp it, it can overflow a narrow screen */
    data class Dp(val dp: Int) : Span

    /** full width minus insets */
    data object Fill : Span
}

sealed interface Extent {
    data object Wrap : Extent
    data class Dp(val dp: Int) : Extent

    /** height in row units. Keeps the list on a rhythm so scroll math stays sane. */
    data class Units(val n: Int) : Extent
}

enum class Align { Start, Center, End }

sealed interface SectionBinding {
    /** stable token for persistence */
    val id: String

    /** this slot owns a letter in the rail (apps usually do) */
    data object Own : SectionBinding {
        override val id: String get() = "Own"
    }

    /** draws inside the previous section, no letter */
    data object Inherit : SectionBinding {
        override val id: String get() = "Inherit"
    }

    /** hidden from sections entirely */
    data object None : SectionBinding {
        override val id: String get() = "None"
    }
}

sealed interface SlotContent {
    data class App(val appKey: String) : SlotContent
    data class Widget(val appWidgetId: Int) : SlotContent
    data class Builtin(val kind: String) : SlotContent
}

data class Slot(
    val id: String,
    val content: SlotContent,
    val span: Span = Span.Fill,
    val align: Align = Align.Start,
    val extend: Extent = Extent.Wrap,
    val insetStartDp: Int = 0,
    val insetEndDp: Int = 0,
    val insetTopDp: Int = 0,
    val insetBottomDp: Int = 0,
    val lateralOffsetDp: Int = 0,
    val z: Int = 0,
    val section: SectionBinding = SectionBinding.Own,
)
