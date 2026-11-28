package dev.leynier.wearcode.widget

import android.graphics.drawable.Icon
import androidx.wear.watchface.complications.data.ComplicationData
import androidx.wear.watchface.complications.data.ComplicationType
import androidx.wear.watchface.complications.data.LongTextComplicationData
import androidx.wear.watchface.complications.data.MonochromaticImage
import androidx.wear.watchface.complications.data.MonochromaticImageComplicationData
import androidx.wear.watchface.complications.data.PlainComplicationText
import androidx.wear.watchface.complications.data.RangedValueComplicationData
import androidx.wear.watchface.complications.data.ShortTextComplicationData
import androidx.wear.watchface.complications.datasource.ComplicationRequest
import androidx.wear.watchface.complications.datasource.SuspendingComplicationDataSourceService
import dev.leynier.wearcode.R
import dev.leynier.wearcode.core.domain.Summary
import dev.leynier.wearcode.core.domain.SummaryThread
import dev.leynier.wearcode.core.domain.ThreadStatus
import dev.leynier.wearcode.data.SummaryStore
import dev.leynier.wearcode.ui.MainActivity

private fun text(value: String) = PlainComplicationText.Builder(value).build()

/** Agents working right now; the ranged form fills up as more of the active threads are busy. */
class WorkingComplicationService : SuspendingComplicationDataSourceService() {
    override suspend fun onComplicationRequest(request: ComplicationRequest): ComplicationData? = build(request.complicationType, SummaryStore(this).load())

    override fun getPreviewData(type: ComplicationType): ComplicationData? = build(type, Summary(1, 3, emptyList(), 0, 1, 1))

    private fun build(type: ComplicationType, summary: Summary): ComplicationData? {
        val image = MonochromaticImage.Builder(Icon.createWithResource(this, R.drawable.ic_wearcode_mono)).build()
        val description = text(getString(R.string.complication_working_label))
        val tap = Launch.pending(this, 11)
        val active = summary.working + summary.needsUser
        return when (type) {
            ComplicationType.SHORT_TEXT -> ShortTextComplicationData.Builder(text(summary.working.toString()), description)
                .setTitle(text(getString(R.string.tile_working)))
                .setMonochromaticImage(image)
                .setTapAction(tap)
                .build()
            ComplicationType.RANGED_VALUE -> RangedValueComplicationData.Builder(summary.working.toFloat(), 0f, maxOf(active, 1).toFloat(), description)
                .setText(text(summary.working.toString()))
                .setMonochromaticImage(image)
                .setTapAction(tap)
                .build()
            else -> null
        }
    }
}

/** The most urgent thread's title and state; tapping opens it. */
class TopThreadComplicationService : SuspendingComplicationDataSourceService() {
    override suspend fun onComplicationRequest(request: ComplicationRequest): ComplicationData? =
        build(request.complicationType, SummaryStore(this).load().top.firstOrNull())

    override fun getPreviewData(type: ComplicationType): ComplicationData? =
        build(type, SummaryThread("env", "thread", "Fix the login crash", ThreadStatus.Approval.name))

    private fun build(type: ComplicationType, thread: SummaryThread?): ComplicationData? {
        val image = MonochromaticImage.Builder(Icon.createWithResource(this, R.drawable.ic_wearcode_mono)).build()
        val description = text(getString(R.string.complication_top_label))
        val status = thread?.let { runCatching { ThreadStatus.valueOf(it.status) }.getOrNull() }
        val statusText = status?.let { getString(statusLabel(it)) } ?: getString(R.string.no_threads)
        val tap = if (thread != null) Launch.pending(this, 21, environmentId = thread.environmentId, threadId = thread.threadId) else Launch.pending(this, 20)
        return when (type) {
            ComplicationType.LONG_TEXT -> LongTextComplicationData.Builder(text(thread?.title?.ifBlank { "—" } ?: statusText), description)
                .setTitle(text(if (thread != null) statusText else getString(R.string.app_name)))
                .setMonochromaticImage(image)
                .setTapAction(tap)
                .build()
            ComplicationType.SHORT_TEXT -> ShortTextComplicationData.Builder(text(if (thread == null) "0" else if (status?.needsAttention == true) "!" else "…"), description)
                .setTitle(text(statusText.take(7)))
                .setMonochromaticImage(image)
                .setTapAction(tap)
                .build()
            else -> null
        }
    }

    private fun statusLabel(status: ThreadStatus) = when (status) {
        ThreadStatus.Approval -> R.string.status_approval
        ThreadStatus.Input -> R.string.status_input
        ThreadStatus.GuestRequest -> R.string.status_guest
        ThreadStatus.BlockedOnThread -> R.string.status_blocked
        ThreadStatus.Working -> R.string.status_working
        ThreadStatus.Waiting -> R.string.status_waiting
        ThreadStatus.Limited -> R.string.status_limited
        ThreadStatus.Failed -> R.string.status_failed
        ThreadStatus.Ready -> R.string.status_ready
    }
}

/** A watch-face shortcut straight into starting a thread. */
class NewThreadComplicationService : SuspendingComplicationDataSourceService() {
    override suspend fun onComplicationRequest(request: ComplicationRequest): ComplicationData? = build(request.complicationType)

    override fun getPreviewData(type: ComplicationType): ComplicationData? = build(type)

    private fun build(type: ComplicationType): ComplicationData? {
        val image = MonochromaticImage.Builder(Icon.createWithResource(this, R.drawable.ic_add)).build()
        val description = text(getString(R.string.new_task))
        val tap = Launch.pending(this, 31, route = MainActivity.ROUTE_NEW_THREAD)
        return when (type) {
            ComplicationType.MONOCHROMATIC_IMAGE -> MonochromaticImageComplicationData.Builder(image, description).setTapAction(tap).build()
            ComplicationType.SHORT_TEXT -> ShortTextComplicationData.Builder(text(getString(R.string.complication_new_short)), description)
                .setMonochromaticImage(image)
                .setTapAction(tap)
                .build()
            else -> null
        }
    }
}
