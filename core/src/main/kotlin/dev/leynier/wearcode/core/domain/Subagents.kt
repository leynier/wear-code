package dev.leynier.wearcode.core.domain

import dev.leynier.wearcode.core.arr
import dev.leynier.wearcode.core.bool
import dev.leynier.wearcode.core.obj
import dev.leynier.wearcode.core.objects
import dev.leynier.wearcode.core.str
import kotlinx.serialization.json.JsonObject

/** One subagent of a thread (`projection.subagents`), with what the watch needs to show and stop it. */
data class SubagentInfo(
    val id: String,
    val title: String,
    val status: String,
    val runId: String?,
    val childThreadId: String?,
    /** How to stop it, as the phone's `resolveSubagentStopTarget`; null when it cannot be stopped from here. */
    val stop: StopTarget?,
) {
    enum class StopTarget { AppOwnedChild, ProviderNative }

    val active: Boolean get() = status == "pending" || status == "running" || status == "waiting"
}

object Subagents {
    fun fromProjection(projection: JsonObject): List<SubagentInfo> =
        projection.arr("subagents")?.objects().orEmpty().mapNotNull { s ->
            val id = s.str("id") ?: return@mapNotNull null
            val status = s.str("status") ?: "idle"
            val active = status == "pending" || status == "running" || status == "waiting"
            val childThreadId = s.str("childThreadId")
            val runId = s.str("runId")
            val native = s.obj("nativeTaskRef")
            val stop = when {
                !active || s.obj("workflow") != null -> null
                s.str("origin") == "app_owned" && childThreadId != null -> SubagentInfo.StopTarget.AppOwnedChild
                s.str("origin") == "provider_native" && s.str("driver") == "claudeAgent" && runId != null &&
                    native?.str("strength") == "strong" && native.str("nativeId") != null -> SubagentInfo.StopTarget.ProviderNative
                else -> null
            }
            val title = s.str("title")?.takeIf { it.isNotBlank() }
                ?: s.str("prompt")?.lineSequence()?.firstOrNull { it.isNotBlank() }?.trim()?.take(80)
                ?: id
            SubagentInfo(id, title, status, runId, childThreadId, stop)
        }
}

/** `deriveThreadQueueWorkflowState`'s `canSteer`: may a reply go into the running turn? */
object Steering {
    fun supported(projection: JsonObject): Boolean {
        val turns = Handoff.session(projection)?.obj("capabilities")?.obj("turns") ?: return false
        return turns.bool("supportsActiveSteering") == true ||
            (turns.bool("supportsInterrupt") == true && turns.bool("supportsSteeringByInterruptRestart") == true)
    }
}
