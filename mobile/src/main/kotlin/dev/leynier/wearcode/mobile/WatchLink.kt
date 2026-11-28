package dev.leynier.wearcode.mobile

import android.content.Context
import com.google.android.gms.wearable.CapabilityClient
import com.google.android.gms.wearable.MessageClient
import com.google.android.gms.wearable.Node
import com.google.android.gms.wearable.Wearable
import dev.leynier.wearcode.core.sync.PairRequest
import dev.leynier.wearcode.core.sync.PairResult
import dev.leynier.wearcode.core.sync.WearSync
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

data class Watches(val withApp: List<Node>, val connected: List<Node>)

/** Finds watches with Wear Code and hands them a pairing link over the Data Layer. */
class WatchLink(context: Context) {
    private val app = context.applicationContext
    private val pending = ConcurrentHashMap<String, CompletableDeferred<PairResult>>()
    private val listener = MessageClient.OnMessageReceivedListener { event ->
        if (event.path != WearSync.PATH_PAIR_RESULT) return@OnMessageReceivedListener
        val result = runCatching { WearSync.decodeResult(event.data) }.getOrNull() ?: return@OnMessageReceivedListener
        pending.remove(result.requestId)?.complete(result)
    }

    fun start() {
        Wearable.getMessageClient(app).addListener(listener)
    }

    fun stop() {
        Wearable.getMessageClient(app).removeListener(listener)
    }

    suspend fun watches(): Watches {
        val withApp = runCatching {
            Wearable.getCapabilityClient(app).getCapability(WearSync.CAPABILITY, CapabilityClient.FILTER_REACHABLE).await().nodes.toList()
        }.getOrDefault(emptyList())
        val connected = runCatching { Wearable.getNodeClient(app).connectedNodes.await() }.getOrDefault(emptyList())
        return Watches(withApp, connected)
    }

    /** Null when the watch did not answer in time (app closed by the system, Bluetooth dropped). */
    suspend fun pair(node: Node, link: String, code: String?): PairResult? {
        val request = PairRequest(UUID.randomUUID().toString(), link.trim(), code?.trim()?.takeIf { it.isNotEmpty() })
        val answer = CompletableDeferred<PairResult>()
        pending[request.requestId] = answer
        return try {
            Wearable.getMessageClient(app).sendMessage(node.id, WearSync.PATH_PAIR, WearSync.encode(request)).await()
            withTimeoutOrNull(60_000) { answer.await() }
        } finally {
            pending.remove(request.requestId)
        }
    }
}
