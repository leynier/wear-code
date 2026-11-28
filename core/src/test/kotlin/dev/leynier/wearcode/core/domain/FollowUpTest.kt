package dev.leynier.wearcode.core.domain

import dev.leynier.wearcode.core.T3Json
import dev.leynier.wearcode.core.obj
import dev.leynier.wearcode.core.str
import kotlinx.serialization.json.JsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FollowUpTest {
    private fun json(text: String) = T3Json.parseToJsonElement(text) as JsonObject

    @Test fun replyModesMatchThePhone() {
        val queue = Commands.sendMessage("t", "hi", mode = "queue")
        assertEquals("queue_after_active", queue.obj("dispatchMode")?.str("type"))
        assertNull(queue["deliveryIntent"])
        val steer = Commands.sendMessage("t", "hi", mode = "steer")
        assertEquals("start_immediately", steer.obj("dispatchMode")?.str("type"))
        assertEquals("steer", steer.str("deliveryIntent"))
        assertEquals("auto", Commands.sendMessage("t", "hi").str("deliveryIntent"))
    }

    @Test fun steeringFollowsTheSessionCapabilities() {
        fun projection(turns: String) = json(
            """{"thread":{"id":"t","activeProviderThreadId":"pt"},"runs":[{"status":"running","providerThreadId":"pt"}],
            "providerThreads":[{"id":"pt","appThreadId":"t","providerSessionId":"s"}],
            "providerSessions":[{"id":"s","status":"ready","capabilities":{"turns":$turns}}]}""",
        )
        assertTrue(Steering.supported(projection("""{"supportsActiveSteering":true}""")))
        assertTrue(Steering.supported(projection("""{"supportsInterrupt":true,"supportsSteeringByInterruptRestart":true}""")))
        assertFalse(Steering.supported(projection("""{"supportsInterrupt":true}""")))
    }

    @Test fun subagentsKnowHowToStop() {
        val agents = Subagents.fromProjection(
            json(
                """{"subagents":[
                {"id":"a","status":"running","origin":"app_owned","childThreadId":"c","runId":"r","prompt":"Review the diff\nmore"},
                {"id":"b","status":"running","origin":"provider_native","driver":"claudeAgent","runId":"r","nativeTaskRef":{"strength":"strong","nativeId":"n"},"title":"Search"},
                {"id":"c","status":"completed","origin":"app_owned","childThreadId":"d","runId":"r"}]}""",
            ),
        )
        assertEquals(listOf(SubagentInfo.StopTarget.AppOwnedChild, SubagentInfo.StopTarget.ProviderNative, null), agents.map { it.stop })
        assertEquals("Review the diff", agents[0].title)
        assertEquals(listOf(true, true, false), agents.map { it.active })
    }
}
