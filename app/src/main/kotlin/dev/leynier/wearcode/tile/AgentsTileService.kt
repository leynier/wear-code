package dev.leynier.wearcode.tile

import android.content.Context
import android.text.format.DateUtils
import androidx.wear.protolayout.ActionBuilders
import androidx.wear.protolayout.ColorBuilders.argb
import androidx.wear.protolayout.DimensionBuilders.dp
import androidx.wear.protolayout.DimensionBuilders.expand
import androidx.wear.protolayout.DimensionBuilders.sp
import androidx.wear.protolayout.LayoutElementBuilders
import androidx.wear.protolayout.ModifiersBuilders
import androidx.wear.protolayout.ResourceBuilders
import androidx.wear.protolayout.TimelineBuilders
import androidx.wear.tiles.RequestBuilders
import androidx.wear.tiles.TileBuilders
import androidx.wear.tiles.TileService
import com.google.common.util.concurrent.ListenableFuture
import dev.leynier.wearcode.R
import dev.leynier.wearcode.core.domain.Summary
import dev.leynier.wearcode.core.domain.SummaryThread
import dev.leynier.wearcode.core.domain.ThreadStatus
import dev.leynier.wearcode.data.SummaryStore
import dev.leynier.wearcode.ui.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.guava.future

private const val RESOURCES_VERSION = "1"

/** Reads the stored summary only; the app and the refresh worker keep it current. */
class AgentsTileService : TileService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onTileRequest(requestParams: RequestBuilders.TileRequest): ListenableFuture<TileBuilders.Tile> = scope.future {
        val summary = SummaryStore(this@AgentsTileService).load()
        TileBuilders.Tile.Builder()
            .setResourcesVersion(RESOURCES_VERSION)
            .setFreshnessIntervalMillis(30 * 60 * 1000L)
            .setTileTimeline(TimelineBuilders.Timeline.fromLayoutElement(layout(this@AgentsTileService, summary)))
            .build()
    }

    @Deprecated("Kept for hosts that still request resources separately")
    override fun onTileResourcesRequest(requestParams: RequestBuilders.ResourcesRequest): ListenableFuture<ResourceBuilders.Resources> =
        scope.future { ResourceBuilders.Resources.Builder().setVersion(RESOURCES_VERSION).build() }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val ACCENT = 0xFFFFB74D.toInt()
        private const val WORKING = 0xFF81C995.toInt()
        private const val MUTED = 0xFFB0B0B0.toInt()

        fun layout(context: Context, summary: Summary): LayoutElementBuilders.LayoutElement {
            val content = LayoutElementBuilders.Column.Builder()
                .setHorizontalAlignment(LayoutElementBuilders.HORIZONTAL_ALIGN_CENTER)
            if (summary.environmentsTotal == 0 && summary.updatedAtEpochMs == 0L) {
                content.addContent(text(context.getString(R.string.tile_no_data), 14f, MUTED, maxLines = 3))
            } else {
                content.addContent(
                    LayoutElementBuilders.Row.Builder()
                        .addContent(counter(summary.needsUser.toString(), context.getString(R.string.tile_waiting), ACCENT))
                        .addContent(LayoutElementBuilders.Spacer.Builder().setWidth(dp(16f)).build())
                        .addContent(counter(summary.working.toString(), context.getString(R.string.tile_working), WORKING))
                        .build(),
                )
                content.addContent(spacer(8f))
                summary.top.take(2).forEach { content.addContent(threadRow(context, it)) }
                if (summary.updatedAtEpochMs > 0) {
                    content.addContent(spacer(6f))
                    val elapsed = System.currentTimeMillis() - summary.updatedAtEpochMs
                    val age = if (elapsed < DateUtils.MINUTE_IN_MILLIS) context.getString(R.string.just_now)
                    else DateUtils.getRelativeTimeSpanString(summary.updatedAtEpochMs, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString()
                    content.addContent(text(age, 11f, MUTED))
                }
            }
            return LayoutElementBuilders.Box.Builder()
                .setWidth(expand())
                .setHeight(expand())
                .setModifiers(ModifiersBuilders.Modifiers.Builder().setClickable(open(context, null)).build())
                .addContent(content.build())
                .build()
        }

        private fun threadRow(context: Context, thread: SummaryThread): LayoutElementBuilders.LayoutElement {
            val color = if (runCatching { ThreadStatus.valueOf(thread.status).needsAttention }.getOrDefault(false)) ACCENT else WORKING
            return LayoutElementBuilders.Box.Builder()
                .setModifiers(ModifiersBuilders.Modifiers.Builder().setClickable(open(context, thread)).build())
                .addContent(text("● " + thread.title, 13f, color))
                .build()
        }

        private fun counter(value: String, label: String, color: Int) = LayoutElementBuilders.Column.Builder()
            .setHorizontalAlignment(LayoutElementBuilders.HORIZONTAL_ALIGN_CENTER)
            .addContent(text(value, 30f, color))
            .addContent(text(label, 12f, MUTED))
            .build()

        private fun text(value: String, size: Float, color: Int, maxLines: Int = 1) = LayoutElementBuilders.Text.Builder()
            .setText(value)
            .setMaxLines(maxLines)
            .setFontStyle(LayoutElementBuilders.FontStyle.Builder().setSize(sp(size)).setColor(argb(color)).build())
            .build()

        private fun spacer(height: Float) = LayoutElementBuilders.Spacer.Builder().setHeight(dp(height)).build()

        private fun open(context: Context, thread: SummaryThread?): ModifiersBuilders.Clickable {
            val activity = ActionBuilders.AndroidActivity.Builder()
                .setPackageName(context.packageName)
                .setClassName(MainActivity::class.java.name)
            if (thread != null) {
                activity.addKeyToExtraMapping(MainActivity.EXTRA_ENVIRONMENT, ActionBuilders.AndroidStringExtra.Builder().setValue(thread.environmentId).build())
                activity.addKeyToExtraMapping(MainActivity.EXTRA_THREAD, ActionBuilders.AndroidStringExtra.Builder().setValue(thread.threadId).build())
            }
            return ModifiersBuilders.Clickable.Builder()
                .setId(thread?.threadId ?: "open")
                .setOnClick(ActionBuilders.LaunchAction.Builder().setAndroidActivity(activity.build()).build())
                .build()
        }
    }
}
