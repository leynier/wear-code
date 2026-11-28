package dev.leynier.wearcode.widget

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.wear.protolayout.ActionBuilders
import androidx.wear.protolayout.ModifiersBuilders
import dev.leynier.wearcode.ui.MainActivity

/** How tiles and complications open the app: a thread, the new-thread flow, or a voice reply. */
object Launch {
    fun intent(context: Context, route: String? = null, environmentId: String? = null, threadId: String? = null): Intent =
        Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            route?.let { putExtra(MainActivity.EXTRA_ROUTE, it) }
            environmentId?.let { putExtra(MainActivity.EXTRA_ENVIRONMENT, it) }
            threadId?.let { putExtra(MainActivity.EXTRA_THREAD, it) }
        }

    /** Distinct request codes keep one complication's extras from overwriting another's. */
    fun pending(context: Context, requestCode: Int, route: String? = null, environmentId: String? = null, threadId: String? = null): PendingIntent =
        PendingIntent.getActivity(
            context,
            requestCode,
            intent(context, route, environmentId, threadId),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

    fun clickable(context: Context, id: String, route: String? = null, environmentId: String? = null, threadId: String? = null): ModifiersBuilders.Clickable {
        val activity = ActionBuilders.AndroidActivity.Builder()
            .setPackageName(context.packageName)
            .setClassName(MainActivity::class.java.name)
        fun extra(key: String, value: String?) {
            if (value != null) activity.addKeyToExtraMapping(key, ActionBuilders.AndroidStringExtra.Builder().setValue(value).build())
        }
        extra(MainActivity.EXTRA_ROUTE, route)
        extra(MainActivity.EXTRA_ENVIRONMENT, environmentId)
        extra(MainActivity.EXTRA_THREAD, threadId)
        return ModifiersBuilders.Clickable.Builder()
            .setId(id)
            .setOnClick(ActionBuilders.LaunchAction.Builder().setAndroidActivity(activity.build()).build())
            .build()
    }
}
