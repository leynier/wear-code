package dev.leynier.wearcode.core.rpc

import dev.leynier.wearcode.core.T3Json
import dev.leynier.wearcode.core.str
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class FakeTransport : RpcTransport {
    override val incoming = Channel<String>(Channel.UNLIMITED)
    val sent = mutableListOf<JsonObject>()
    var open = true
    override fun send(text: String): Boolean {
        if (!open) return false
        sent += T3Json.parseToJsonElement(text) as JsonObject
        return true
    }
    override fun close() { open = false; incoming.close() }
    fun server(json: String) { incoming.trySend(json) }
    fun sentTags() = sent.map { it.str("_tag") }
}

class RpcSessionTest {
    @Test fun callCompletesOnExitSuccess() = runTest {
        val transport = FakeTransport()
        val session = RpcSession(transport, backgroundScope, clock = { testScheduler.currentTime })
        session.start()
        val result = async { session.call("orchestration.dispatchCommand", JsonObject(mapOf("type" to JsonPrimitive("x")))) }
        runCurrent()
        val request = transport.sent.single()
        assertEquals("Request", request.str("_tag"))
        assertEquals("orchestration.dispatchCommand", request.str("tag"))
        transport.server("""{"_tag":"Exit","requestId":"${request.str("id")}","exit":{"_tag":"Success","value":{"sequence":7}}}""")
        assertEquals(7, (result.await() as JsonObject)["sequence"]!!.jsonPrimitive.content.toInt())
    }

    @Test fun callFailsWithTaggedError() = runTest {
        val transport = FakeTransport()
        val session = RpcSession(transport, backgroundScope, clock = { testScheduler.currentTime })
        session.start()
        val result = async { runCatching { session.call("m", JsonObject(emptyMap())) } }
        runCurrent()
        val id = transport.sent.single().str("id")
        transport.server("""{"_tag":"Exit","requestId":"$id","exit":{"_tag":"Failure","cause":[{"_tag":"Fail","error":{"_tag":"EnvironmentAuthorizationError","message":"nope"}}]}}""")
        val error = result.await().exceptionOrNull() as RpcFailure
        assertEquals("EnvironmentAuthorizationError", error.tag)
    }

    @Test fun streamAcksEveryChunkAndInterruptsOnCancel() = runTest {
        val transport = FakeTransport()
        val session = RpcSession(transport, backgroundScope, clock = { testScheduler.currentTime })
        session.start()
        val items = async { session.stream("orchestration.subscribeShell", JsonObject(emptyMap())).take(3).toList() }
        runCurrent()
        val id = transport.sent.single().str("id")
        repeat(10) { i -> transport.server("""{"_tag":"Chunk","requestId":"$id","values":[{"n":$i}]}""") }
        assertEquals(3, items.await().size)
        runCurrent()
        assertTrue(transport.sentTags().count { it == "Ack" } >= 3)
        assertEquals("Interrupt", transport.sent.last().str("_tag"))
    }

    @Test fun idleSocketClosesAndFailsPending() = runTest {
        val transport = FakeTransport()
        val session = RpcSession(transport, backgroundScope, pingIntervalMs = 5_000, idleTimeoutMs = 15_000, clock = { testScheduler.currentTime })
        session.start()
        val result = async { runCatching { session.call("m", JsonObject(emptyMap())) } }
        advanceTimeBy(21_000)
        runCurrent()
        assertTrue(transport.sentTags().contains("Ping"))
        assertTrue(session.closed.isCompleted)
        assertFailsWith<RpcClosed> { result.await().getOrThrow() }
    }

    @Test fun pongKeepsSocketAlive() = runTest {
        val transport = FakeTransport()
        val session = RpcSession(transport, backgroundScope, clock = { testScheduler.currentTime })
        session.start()
        repeat(6) {
            advanceTimeBy(5_000)
            transport.server("""{"_tag":"Pong"}""")
            runCurrent()
        }
        assertTrue(!session.closed.isCompleted)
    }
}
