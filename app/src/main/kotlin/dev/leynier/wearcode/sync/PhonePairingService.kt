package dev.leynier.wearcode.sync

import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.Wearable
import com.google.android.gms.wearable.WearableListenerService
import dev.leynier.wearcode.WearCodeApp
import dev.leynier.wearcode.core.auth.AuthException
import dev.leynier.wearcode.core.auth.PairingInput
import dev.leynier.wearcode.core.auth.PairingParseResult
import dev.leynier.wearcode.core.sync.PairResult
import dev.leynier.wearcode.core.sync.WearSync
import dev.leynier.wearcode.data.LocalNetwork
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await

/**
 * Receives a pairing link from the Wear Code phone app and redeems it here, so the session's
 * DPoP key is created in this watch's Keystore. Replies to the sending phone with the outcome.
 */
class PhonePairingService : WearableListenerService() {
    override fun onMessageReceived(event: MessageEvent) {
        if (event.path != WearSync.PATH_PAIR) return
        val app = application as WearCodeApp
        val source = event.sourceNodeId
        val request = runCatching { WearSync.decodeRequest(event.data) }.getOrNull() ?: return
        app.scope.launch {
            val result = when (val parsed = PairingInput.parse(request.link, request.code)) {
                PairingParseResult.InvalidAddress -> PairResult(request.requestId, ok = false, error = "InvalidAddress")
                PairingParseResult.MissingCode -> PairResult(request.requestId, ok = false, error = "MissingCode")
                is PairingParseResult.Ok -> if (LocalNetwork.isPrivate(parsed.target.baseUrl) && !LocalNetwork.permissionGranted(app)) {
                    // Wear OS cannot show a permission prompt from a background service.
                    PairResult(request.requestId, ok = false, error = "LocalNetworkPermission")
                } else try {
                    val session = app.repository.pair(parsed.target)
                    PairResult(request.requestId, ok = true, label = session.label)
                } catch (e: AuthException) {
                    PairResult(request.requestId, ok = false, error = e.failure.name, message = e.message)
                } catch (e: Exception) {
                    PairResult(request.requestId, ok = false, error = "Server", message = e.message ?: e::class.simpleName)
                }
            }
            runCatching {
                Wearable.getMessageClient(app).sendMessage(source, WearSync.PATH_PAIR_RESULT, WearSync.encode(result)).await()
            }
        }
    }
}
