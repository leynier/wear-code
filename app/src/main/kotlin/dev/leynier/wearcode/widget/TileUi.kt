package dev.leynier.wearcode.widget

import android.content.Context
import android.text.format.DateUtils
import androidx.wear.protolayout.ColorBuilders.argb
import androidx.wear.protolayout.DimensionBuilders.dp
import androidx.wear.protolayout.DimensionBuilders.expand
import androidx.wear.protolayout.DimensionBuilders.sp
import androidx.wear.protolayout.DimensionBuilders.wrap
import androidx.wear.protolayout.LayoutElementBuilders
import androidx.wear.protolayout.ModifiersBuilders
import dev.leynier.wearcode.R
import dev.leynier.wearcode.core.domain.SummaryThread
import dev.leynier.wearcode.core.domain.ThreadStatus

/** The few building blocks the tiles share, so they look like one family. */
object TileUi {
    const val ACCENT = 0xFFFFB74D.toInt()
    const val WORKING = 0xFF81C995.toInt()
    const val MUTED = 0xFFB0B0B0.toInt()
    const val SURFACE = 0xFF2A2A30.toInt()
    const val URGENT = 0xFF3D2A0E.toInt()
    const val PRIMARY = 0xFFD0BCFF.toInt()
    const val ON_PRIMARY = 0xFF381E72.toInt()

    fun text(value: String, size: Float, color: Int, maxLines: Int = 1, bold: Boolean = false): LayoutElementBuilders.Text =
        LayoutElementBuilders.Text.Builder()
            .setText(value)
            .setMaxLines(maxLines)
            .setMultilineAlignment(LayoutElementBuilders.TEXT_ALIGN_CENTER)
            .setOverflow(LayoutElementBuilders.TEXT_OVERFLOW_ELLIPSIZE_END)
            .setFontStyle(
                LayoutElementBuilders.FontStyle.Builder()
                    .setSize(sp(size))
                    .setColor(argb(color))
                    .apply { if (bold) setWeight(LayoutElementBuilders.FONT_WEIGHT_BOLD) }
                    .build(),
            )
            .build()

    fun spacer(height: Float) = LayoutElementBuilders.Spacer.Builder().setHeight(dp(height)).build()

    fun isUrgent(thread: SummaryThread) = runCatching { ThreadStatus.valueOf(thread.status).needsAttention }.getOrDefault(false)

    /** A full-width pill for one thread: amber for "needs you", green for working. */
    fun threadChip(context: Context, thread: SummaryThread, width: Float, route: String? = null): LayoutElementBuilders.LayoutElement {
        val urgent = isUrgent(thread)
        return LayoutElementBuilders.Box.Builder()
            .setWidth(dp(width))
            .setHeight(dp(34f))
            .setHorizontalAlignment(LayoutElementBuilders.HORIZONTAL_ALIGN_CENTER)
            .setModifiers(
                ModifiersBuilders.Modifiers.Builder()
                    .setClickable(Launch.clickable(context, "t-${thread.threadId}-${route.orEmpty()}", route, thread.environmentId, thread.threadId))
                    .setBackground(
                        ModifiersBuilders.Background.Builder()
                            .setColor(argb(if (urgent) URGENT else SURFACE))
                            .setCorner(ModifiersBuilders.Corner.Builder().setRadius(dp(17f)).build())
                            .build(),
                    )
                    .setPadding(ModifiersBuilders.Padding.Builder().setStart(dp(10f)).setEnd(dp(10f)).build())
                    .build(),
            )
            .addContent(text(thread.title.ifBlank { "—" }, 13f, if (urgent) ACCENT else 0xFFFFFFFF.toInt()))
            .build()
    }

    /** A round action with a text glyph: tiles avoid image resources this way. */
    fun roundAction(context: Context, id: String, glyph: String, label: String, route: String?, background: Int, foreground: Int, environmentId: String? = null, threadId: String? = null) =
        LayoutElementBuilders.Column.Builder()
            .setHorizontalAlignment(LayoutElementBuilders.HORIZONTAL_ALIGN_CENTER)
            .addContent(
                LayoutElementBuilders.Box.Builder()
                    .setWidth(dp(52f))
                    .setHeight(dp(52f))
                    .setModifiers(
                        ModifiersBuilders.Modifiers.Builder()
                            .setClickable(Launch.clickable(context, id, route, environmentId, threadId))
                            .setBackground(
                                ModifiersBuilders.Background.Builder()
                                    .setColor(argb(background))
                                    .setCorner(ModifiersBuilders.Corner.Builder().setRadius(dp(26f)).build())
                                    .build(),
                            )
                            .build(),
                    )
                    .addContent(text(glyph, 22f, foreground, bold = true))
                    .build(),
            )
            .addContent(spacer(4f))
            .addContent(text(label, 11f, MUTED))
            .build()

    fun age(context: Context, updatedAtEpochMs: Long): String {
        val elapsed = System.currentTimeMillis() - updatedAtEpochMs
        return if (elapsed < DateUtils.MINUTE_IN_MILLIS) context.getString(R.string.just_now)
        else DateUtils.getRelativeTimeSpanString(updatedAtEpochMs, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString()
    }

    fun root(content: LayoutElementBuilders.LayoutElement, onTap: ModifiersBuilders.Clickable? = null) = LayoutElementBuilders.Box.Builder()
        .setWidth(expand())
        .setHeight(expand())
        .apply { if (onTap != null) setModifiers(ModifiersBuilders.Modifiers.Builder().setClickable(onTap).build()) }
        .addContent(content)
        .build()

    fun row(vararg items: LayoutElementBuilders.LayoutElement, gap: Float = 12f): LayoutElementBuilders.Row {
        val row = LayoutElementBuilders.Row.Builder().setWidth(wrap()).setVerticalAlignment(LayoutElementBuilders.VERTICAL_ALIGN_CENTER)
        items.forEachIndexed { index, item ->
            if (index > 0) row.addContent(LayoutElementBuilders.Spacer.Builder().setWidth(dp(gap)).build())
            row.addContent(item)
        }
        return row.build()
    }
}
