package dev.leynier.wearcode.work

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import dev.leynier.wearcode.repository
import kotlinx.coroutines.withTimeoutOrNull

/** Keeps the Tile and Complication roughly fresh while the app is closed. */
class RefreshWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        withTimeoutOrNull(30_000) { applicationContext.repository.refreshInBackground() }
        return Result.success()
    }
}
