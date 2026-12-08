package id.sanja.launcher.model

/**
 * What the adapter actually renders: slots flattened into rows, plus a section
 * header row wherever a slot starts a new letter.
 */
sealed interface HomeItem {
    val key: String
    val slot: Slot?
}

data class SectionItem(val letter: Char) : HomeItem {
    override val key: String get() = "section:$letter"
    override val slot: Slot? get() = null
}

data class SlotItem(override val slot: Slot) : HomeItem {
    override val key: String get() = slot.id
}

/** Where a letter lives in the flattened list — the rail binary-search target. */
data class SectionMark(val letter: Char, val position: Int)

/**
 * Flatten slots into rows. Only slots bound as [SectionBinding.Own] can start a
 * section; everything else stays attached to the section above it.
 */
fun buildItems(slots: List<Slot>, letterOf: (Slot) -> Char?): List<HomeItem> {
    val out = ArrayList<HomeItem>(slots.size + 8)
    var lastLetter: Char? = null
    for (slot in slots) {
        if (slot.section == SectionBinding.Own) {
            val letter = letterOf(slot)
            if (letter != null && letter != lastLetter) {
                out.add(SectionItem(letter))
                lastLetter = letter
            }
        }
        out.add(SlotItem(slot))
    }
    return out
}

fun sectionMarks(items: List<HomeItem>): List<SectionMark> =
    items.mapIndexedNotNull { index, item ->
        (item as? SectionItem)?.let { SectionMark(it.letter, index) }
    }
