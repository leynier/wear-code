package dev.leynier.wearcode.complication

import android.app.PendingIntent
import android.content.Intent
import android.graphics.drawable.Icon
import androidx.wear.watchface.complications.data.ComplicationData
import androidx.wear.watchface.complications.data.ComplicationType
import androidx.wear.watchface.complications.data.MonochromaticImage
import androidx.wear.watchface.complications.data.MonochromaticImageComplicationData
import androidx.wear.watchface.complications.data.PlainComplicationText
import androidx.wear.watchface.complications.data.ShortTextComplicationData
import androidx.wear.watchface.complications.datasource.ComplicationRequest
import androidx.wear.watchface.complications.datasource.SuspendingComplicationDataSourceService
import dev.leynier.wearcode.R
import dev.leynier.wearcode.data.SummaryStore
import dev.leynier.wearcode.ui.MainActivity

/** Threads waiting for the user (approvals plus questions). */
class AttentionComplicationService : SuspendingComplicationDataSourceService() {

    override suspend fun onComplicationRequest(request: ComplicationRequest): ComplicationData? =
        build(request.complicationType, SummaryStore(this).load().needsUser)

    override fun getPreviewData(type: ComplicationType): ComplicationData? = build(type, 2)

    private fun build(type: ComplicationType, count: Int): ComplicationData? {
        val image = MonochromaticImage.Builder(Icon.createWithResource(this, R.drawable.ic_wearcode_mono)).build()
        val description = PlainComplicationText.Builder(getString(R.string.complication_label)).build()
        val tap = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        return when (type) {
            ComplicationType.SHORT_TEXT -> ShortTextComplicationData.Builder(PlainComplicationText.Builder(count.toString()).build(), description)
                .setMonochromaticImage(image)
                .setTapAction(tap)
                .build()
            ComplicationType.MONOCHROMATIC_IMAGE -> MonochromaticImageComplicationData.Builder(image, description)
                .setTapAction(tap)
                .build()
            else -> null
        }
    }
}
