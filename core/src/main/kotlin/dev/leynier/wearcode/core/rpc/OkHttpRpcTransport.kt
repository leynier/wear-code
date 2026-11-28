package dev.leynier.wearcode.core.rpc

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener

class SocketHttpException(val status: Int) : Exception("WebSocket upgrade failed with HTTP $status")

class OkHttpRpcTransport private constructor() : RpcTransport, WebSocketListener() {
    override val incoming = Channel<String>(Channel.UNLIMITED)
    private val opened = CompletableDeferred<Unit>()
    private lateinit var socket: WebSocket

    override fun send(text: String): Boolean = socket.send(text)
    override fun close() {
        socket.close(1000, null)
        incoming.close()
    }

    override fun onOpen(webSocket: WebSocket, response: Response) {
        opened.complete(Unit)
    }

    override fun onMessage(webSocket: WebSocket, text: String) {
        incoming.trySend(text)
    }

    override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
        webSocket.close(code, null)
        incoming.close()
    }

    override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
        val error = response?.code?.takeIf { it >= 400 }?.let(::SocketHttpException) ?: t
        opened.completeExceptionally(error)
        incoming.close(error)
    }

    companion object {
        /** Suspends until the upgrade succeeds; fails with [SocketHttpException] on 401 or 426. */
        suspend fun open(http: OkHttpClient, url: String): OkHttpRpcTransport {
            val transport = OkHttpRpcTransport()
            transport.socket = http.newWebSocket(Request.Builder().url(url).build(), transport)
            transport.opened.await()
            return transport
        }
    }
}
