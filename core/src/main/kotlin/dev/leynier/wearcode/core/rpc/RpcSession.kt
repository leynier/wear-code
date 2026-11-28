package dev.leynier.wearcode.core.rpc

import dev.leynier.wearcode.core.T3Json
import dev.leynier.wearcode.core.arr
import dev.leynier.wearcode.core.obj
import dev.leynier.wearcode.core.str
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/** A text-frame socket. The OkHttp implementation lives in [OkHttpRpcTransport]. */
interface RpcTransport {
    /** Frames from the server; closes normally on a clean close and with the cause otherwise. */
    val incoming: Channel<String>
    fun send(text: String): Boolean
    fun close()
}

class RpcFailure(val tag: String?, message: String, val error: JsonObject? = null) : Exception(message)
class RpcClosed(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * Minimal Effect RPC client over JSON frames (`RpcSerialization.layerJson`): requests, streamed
 * chunks that must each be acked, exits, interrupts and keepalive.
 */
class RpcSession(
    private val transport: RpcTransport,
    private val scope: CoroutineScope,
    private val pingIntervalMs: Long = 5_000,
    private val idleTimeoutMs: Long = 15_000,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private sealed interface Pending {
        class Call(val result: CompletableDeferred<JsonElement>) : Pending
        class Stream(val chunks: Channel<JsonElement>) : Pending
    }

    private val ids = AtomicLong(0)
    private val pending = ConcurrentHashMap<String, Pending>()
    private var lastFrameAt = clock()
    val closed = CompletableDeferred<Throwable?>()
    private var jobs: List<Job> = emptyList()

    fun start() {
        jobs = listOf(scope.launch { readLoop() }, scope.launch { keepAlive() })
    }

    suspend fun call(tag: String, payload: JsonElement): JsonElement {
        val id = nextId()
        val result = CompletableDeferred<JsonElement>()
        pending[id] = Pending.Call(result)
        if (!transport.send(request(id, tag, payload))) {
            pending.remove(id)
            throw RpcClosed("Socket closed")
        }
        return result.await()
    }

    /** Each emitted value is one stream item; cancelling the collector interrupts the stream. */
    fun stream(tag: String, payload: JsonElement): Flow<JsonElement> = channelFlow {
        val id = nextId()
        val chunks = Channel<JsonElement>(Channel.UNLIMITED)
        pending[id] = Pending.Stream(chunks)
        try {
            if (!transport.send(request(id, tag, payload))) throw RpcClosed("Socket closed")
            for (value in chunks) send(value)
        } finally {
            if (pending.remove(id) != null) {
                transport.send(buildJsonObject {
                    put("_tag", "Interrupt")
                    put("requestId", id)
                    put("interruptors", JsonArray(emptyList()))
                }.toString())
            }
        }
    }

    fun close(cause: Throwable? = null) {
        transport.close()
        finish(cause ?: RpcClosed("Closed"))
    }

    private fun nextId() = ids.incrementAndGet().toString()

    private fun request(id: String, tag: String, payload: JsonElement) = buildJsonObject {
        put("_tag", "Request")
        put("id", id)
        put("tag", tag)
        put("payload", payload)
        put("headers", JsonArray(emptyList()))
    }.toString()

    private suspend fun readLoop() {
        try {
            for (frame in transport.incoming) {
                lastFrameAt = clock()
                handle(T3Json.parseToJsonElement(frame) as? JsonObject ?: continue)
            }
            finish(RpcClosed("Socket closed"))
        } catch (e: Throwable) {
            finish(e)
        }
    }

    private fun handle(message: JsonObject) {
        val requestId = message["requestId"]?.let { (it as? JsonPrimitive)?.content }
        when (message.str("_tag")) {
            "Chunk" -> {
                val entry = requestId?.let(pending::get) as? Pending.Stream ?: return
                transport.send(buildJsonObject { put("_tag", "Ack"); put("requestId", requestId) }.toString())
                message.arr("values")?.forEach { entry.chunks.trySend(it) }
            }
            "Exit" -> {
                val entry = requestId?.let(pending::remove) ?: return
                val exit = message.obj("exit")
                val failure = if (exit?.str("_tag") == "Success") null else failureOf(exit)
                when (entry) {
                    is Pending.Call -> if (failure == null) entry.result.complete(exit?.get("value") ?: JsonObject(emptyMap())) else entry.result.completeExceptionally(failure)
                    is Pending.Stream -> entry.chunks.close(failure)
                }
            }
            "Defect" -> finish(RpcFailure("Defect", message["defect"].toString()))
            else -> Unit // Pong and anything newer only count as liveness.
        }
    }

    private fun failureOf(exit: JsonObject?): RpcFailure {
        val cause = exit?.arr("cause")?.firstOrNull() as? JsonObject
        val error = cause?.obj("error")
        val tag = error?.str("_tag") ?: cause?.str("_tag")
        val text = error?.str("message") ?: error?.str("reason") ?: error?.str("code") ?: tag ?: "RPC failure"
        return RpcFailure(tag, text, error)
    }

    private suspend fun keepAlive() {
        while (scope.isActive && !closed.isCompleted) {
            delay(pingIntervalMs)
            if (clock() - lastFrameAt > idleTimeoutMs) {
                close(RpcClosed("No frames for ${idleTimeoutMs / 1000} s"))
                return
            }
            transport.send("""{"_tag":"Ping"}""")
        }
    }

    private fun finish(cause: Throwable) {
        if (!closed.complete(cause)) return
        for ((_, entry) in pending) when (entry) {
            is Pending.Call -> entry.result.completeExceptionally(cause)
            is Pending.Stream -> entry.chunks.close(cause)
        }
        pending.clear()
        jobs.forEach { it.cancel() }
    }
}
