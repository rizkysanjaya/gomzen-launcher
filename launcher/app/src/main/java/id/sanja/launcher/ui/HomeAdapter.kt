/*
 * Header Doc:
 * - Purpose: RecyclerView adapter rendering Niagara Home (Clock + Favorites) and All Apps (Sections + Apps) with tight icon/label hitboxes.
 * - Used by: HomeActivity.
 * - Dependencies: IconLoader, WallpaperTheme, Tokens, ListRow, ClockView.
 * - Public entries: HomeAdapter (submit, refreshClock, appAtAdapterPosition, interactiveViewOf).
 * - Side effects: Binds icons/text, attaches rounded RippleDrawable + 0.95x press animations on wrapped content hitbox, dispatches row/clock callbacks.
 */
package id.sanja.launcher.ui

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.TextUtils
import android.text.format.DateFormat
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import id.sanja.launcher.R
import id.sanja.launcher.data.AppRepository
import id.sanja.launcher.data.IconLoader
import id.sanja.launcher.model.ListRow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private fun Context.dp(value: Number): Int =
    (value.toFloat() * resources.displayMetrics.density + 0.5f).toInt()

private fun Context.dpFloat(value: Number): Float =
    value.toFloat() * resources.displayMetrics.density

class HomeAdapter(
    private val iconLoader: IconLoader,
    private val theme: () -> WallpaperTheme.Palette,
    private val use24Hour: () -> Boolean?,
    private val hideFavoriteLabels: () -> Boolean,
    private val onClockClick: () -> Unit,
    private val onClockLongClick: () -> Unit,
    private val onAppClick: (AppRepository.InstalledApp, View) -> Unit,
    private val onAppLongClick: (AppRepository.InstalledApp, View) -> Unit,
    private val onEmptyFavoritesClick: () -> Unit,
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

    private var rows: List<ListRow> = emptyList()
    private var isHomeMode: Boolean = true

    fun submit(newRows: List<ListRow>, homeMode: Boolean) {
        rows = newRows
        isHomeMode = homeMode
        notifyDataSetChanged()
    }

    fun refreshClock() {
        val idx = rows.indexOfFirst { it is ListRow.ClockHeader }
        if (idx >= 0) notifyItemChanged(idx)
    }

    fun appAtAdapterPosition(position: Int): AppRepository.InstalledApp? {
        if (position !in rows.indices) return null
        return (rows[position] as? ListRow.AppRow)?.app
    }

    fun interactiveViewOf(rowRoot: View): View? = (rowRoot.tag as? RowRefs)?.content

    override fun getItemCount(): Int = rows.size

    override fun getItemViewType(position: Int): Int = when (rows[position]) {
        is ListRow.ClockHeader -> TYPE_CLOCK
        is ListRow.SectionHeader -> TYPE_SECTION
        is ListRow.AppRow -> TYPE_APP
        is ListRow.EmptyFavoritesHint -> TYPE_EMPTY_HINT
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val ctx = parent.context
        return when (viewType) {
            TYPE_CLOCK -> ClockHolder(buildClock(ctx))
            TYPE_SECTION -> buildSection(ctx)
            TYPE_EMPTY_HINT -> buildEmptyHint(ctx)
            else -> buildRow(ctx).let { AppHolder(it.tag as RowRefs, it) }
        }
    }

    // ------------------------------------------------------------------ clock

    private fun buildClock(ctx: Context): LinearLayout {
        val block = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.BOTTOM or Gravity.START
            layoutParams = RecyclerView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ctx.dp(Tokens.HEADER_HEIGHT),
            )
            setPadding(0, 0, 0, ctx.dp(Tokens.CLOCK_BOTTOM_PAD))
        }
        val time = ClockView(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
        }
        val date = TextView(ctx).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, Tokens.DATE_TEXT_SP)
            typeface = Typeface.create(Tokens.FONT_MEDIUM, Typeface.NORMAL)
            includeFontPadding = false
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                marginStart = ctx.dp(Tokens.HEADER_INDENT)
                topMargin = ctx.dp(Tokens.CLOCK_DATE_GAP)
            }
        }
        block.addView(time)
        block.addView(date)
        block.tag = ClockRefs(date, time)
        bindClock(block)
        return block
    }

    private fun bindClock(block: LinearLayout) {
        val refs = block.tag as? ClockRefs ?: return
        val p = theme()
        val now = Date()
        val is24 = use24Hour() ?: DateFormat.is24HourFormat(block.context)
        val pattern = if (is24) "HH:mm" else "h:mm"
        refs.time.setTime(SimpleDateFormat(pattern, Locale.getDefault()).format(now))
        refs.time.applyPalette(p)
        refs.date.text = SimpleDateFormat("EEE, MMM d", Locale.getDefault()).format(now)
        refs.date.setTextColor(p.muted)
        refs.date.setShadowLayer(p.shadowRadius, 0f, p.shadowDy, p.shadowColor)

        refs.time.setOnClickListener { onClockClick() }
        refs.date.setOnClickListener { onClockClick() }
        block.setOnLongClickListener {
            onClockLongClick()
            true
        }
        refs.time.setOnLongClickListener {
            onClockLongClick()
            true
        }
    }

    // --------------------------------------------------------------- section

    private fun buildSection(ctx: Context): SectionHolder {
        val label = TextView(ctx).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, Tokens.SECTION_TEXT_SP)
            typeface = Typeface.create(Tokens.FONT_MEDIUM, Typeface.NORMAL)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            includeFontPadding = false
            setPadding(
                ctx.dp(Tokens.SECTION_PAD_HORIZONTAL),
                ctx.dp(Tokens.SECTION_PAD_TOP),
                ctx.dp(Tokens.SECTION_PAD_HORIZONTAL),
                ctx.dp(Tokens.SECTION_PAD_BOTTOM),
            )
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER_VERTICAL,
            )
        }
        val root = FrameLayout(ctx).apply {
            layoutParams = RecyclerView.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
            addView(label)
        }
        return SectionHolder(root, label)
    }

    // ------------------------------------------------------------ empty hint

    private fun buildEmptyHint(ctx: Context): EmptyHintHolder {
        val label = TextView(ctx).apply {
            setText(R.string.empty_favorites_hint)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, Tokens.DATE_TEXT_SP)
            typeface = Typeface.create(Tokens.FONT_REGULAR, Typeface.NORMAL)
            includeFontPadding = false
            setPadding(
                ctx.dp(Tokens.HEADER_INDENT),
                ctx.dp(16),
                ctx.dp(Tokens.HEADER_INDENT),
                ctx.dp(16),
            )
            layoutParams = RecyclerView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
        }
        return EmptyHintHolder(label)
    }

    // ------------------------------------------------------------- app rows

    private fun buildRow(ctx: Context): FrameLayout {
        val wrapper = FrameLayout(ctx).apply {
            isClickable = false
            isFocusable = false
            layoutParams = RecyclerView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ctx.dp(Tokens.ROW_HEIGHT),
            )
        }
        val content = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            isFocusable = true
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
                Gravity.START or Gravity.CENTER_VERTICAL,
            )
        }
        val icon = ImageView(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(
                ctx.dp(Tokens.ICON_SIZE),
                ctx.dp(Tokens.ICON_SIZE),
            )
            scaleType = ImageView.ScaleType.FIT_CENTER
        }
        val maxLabelWidth = (ctx.resources.displayMetrics.widthPixels -
            ctx.dp(
                Tokens.LIST_INSET_START +
                    Tokens.LIST_INSET_END +
                    Tokens.ROW_ICON_INSET +
                    Tokens.ICON_SIZE +
                    Tokens.LABEL_GAP +
                    Tokens.ROW_LABEL_END_PAD,
            )).coerceAtLeast(ctx.dp(80))
        val label = TextView(ctx).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, Tokens.LABEL_TEXT_SP)
            typeface = Typeface.create(Tokens.FONT_MEDIUM, Typeface.NORMAL)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            includeFontPadding = false
            maxWidth = maxLabelWidth
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                marginStart = ctx.dp(Tokens.LABEL_GAP)
            }
        }
        content.addView(icon)
        content.addView(label)
        wrapper.addView(content)
        wrapper.tag = RowRefs(icon, label, content)
        return wrapper
    }

    // ----------------------------------------------------------------- bind

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        val p = theme()
        when (holder) {
            is ClockHolder -> bindClock(holder.block)

            is SectionHolder -> {
                val section = rows[position] as? ListRow.SectionHeader ?: return
                holder.text.text = section.letter.toString()
                holder.text.setTextColor(p.primary)
                holder.text.setShadowLayer(p.shadowRadius, 0f, p.shadowDy, p.shadowColor)
            }

            is EmptyHintHolder -> {
                holder.text.setTextColor(p.muted)
                holder.text.setShadowLayer(p.shadowRadius, 0f, p.shadowDy, p.shadowColor)
                holder.text.setOnClickListener { onEmptyFavoritesClick() }
            }

            is AppHolder -> {
                val item = rows[position] as? ListRow.AppRow ?: return
                val app = item.app
                val refs = holder.refs
                val ctx = refs.content.context
                val hideLabel = isHomeMode && item.isFavorite && hideFavoriteLabels()

                if (hideLabel) {
                    refs.label.visibility = View.GONE
                    refs.content.setPadding(
                        ctx.dp(Tokens.ROW_ICON_INSET), 0,
                        ctx.dp(Tokens.ROW_ICON_INSET), 0,
                    )
                } else {
                    refs.label.visibility = View.VISIBLE
                    refs.content.setPadding(
                        ctx.dp(Tokens.ROW_ICON_INSET), 0,
                        ctx.dp(Tokens.ROW_LABEL_END_PAD), 0,
                    )
                }

                refs.label.text = app.label
                refs.label.setTextColor(p.primary)
                refs.label.setShadowLayer(p.shadowRadius, 0f, p.shadowDy, p.shadowColor)
                refs.icon.setImageDrawable(iconLoader.iconFor(app))

                refs.content.background = roundedWallpaperRipple(ctx, p.isDarkWallpaper)
                refs.content.translationX = 0f
                refs.content.scaleX = 1f
                refs.content.scaleY = 1f
                refs.content.setOnClickListener { onAppClick(app, refs.icon) }
                refs.content.setOnLongClickListener {
                    onAppLongClick(app, refs.content)
                    true
                }
                attachPress(refs.content)
            }
        }
    }

    private fun roundedWallpaperRipple(ctx: Context, isDarkWallpaper: Boolean): RippleDrawable {
        val rippleColor = if (isDarkWallpaper) 0x33FFFFFF else 0x22000000
        val mask = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = ctx.dpFloat(Tokens.RIPPLE_CORNER_RADIUS_DP)
            setColor(Color.BLACK)
        }
        return RippleDrawable(ColorStateList.valueOf(rippleColor), null, mask)
    }

    /** animator/selection_scale_down from the target APK: 0.95 while pressed */
    private fun attachPress(content: View) {
        content.setOnTouchListener { _, event ->
            val target = when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> Tokens.PRESS_SCALE
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> 1f
                else -> return@setOnTouchListener false
            }
            content.animate()
                .scaleX(target).scaleY(target)
                .setDuration(Tokens.PRESS_DURATION_MS.toLong())
                .setInterpolator(DecelerateInterpolator())
                .start()
            false
        }
    }

    private class RowRefs(val icon: ImageView, val label: TextView, val content: View)

    private class ClockRefs(val date: TextView, val time: ClockView)

    private class ClockHolder(val block: LinearLayout) : RecyclerView.ViewHolder(block)

    private class SectionHolder(root: FrameLayout, val text: TextView) : RecyclerView.ViewHolder(root)

    private class EmptyHintHolder(val text: TextView) : RecyclerView.ViewHolder(text)

    private class AppHolder(val refs: RowRefs, root: FrameLayout) : RecyclerView.ViewHolder(root)

    private companion object {
        const val TYPE_CLOCK = 0
        const val TYPE_SECTION = 1
        const val TYPE_APP = 2
        const val TYPE_EMPTY_HINT = 3
    }
}
