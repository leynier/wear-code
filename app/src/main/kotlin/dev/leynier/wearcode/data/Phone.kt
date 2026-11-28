package dev.leynier.wearcode.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.wear.remote.interactions.RemoteActivityHelper
import dev.leynier.wearcode.core.domain.ThreadLinks
import kotlinx.coroutines.guava.await
import java.util.concurrent.Executors

object Phone {
    /** Opens the thread's App Link on the paired phone: the T3 Code app if installed, else the web app. */
    suspend fun openThread(context: Context, environmentId: String, threadId: String): Boolean = runCatching {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(ThreadLinks.hosted(environmentId, threadId)))
            .addCategory(Intent.CATEGORY_BROWSABLE)
        RemoteActivityHelper(context, Executors.newSingleThreadExecutor()).startRemoteActivity(intent).await()
        true
    }.getOrDefault(false)

    /** Opens any web address in the phone's browser (or the app that claims it). */
    suspend fun openUrl(context: Context, url: String): Boolean = runCatching {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE)
        RemoteActivityHelper(context, Executors.newSingleThreadExecutor()).startRemoteActivity(intent).await()
        true
    }.getOrDefault(false)
}
