package dev.leynier.wearcode.core.domain

import dev.leynier.wearcode.core.bool
import dev.leynier.wearcode.core.int
import dev.leynier.wearcode.core.obj
import dev.leynier.wearcode.core.str
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject

@Serializable
data class PendingRequestSummary(val id: String, val kind: String, val createdAt: String?) {
    val isUserInput: Boolean get() = kind == "user_input"
    /** Mirrors `hasPendingApprovals` in client-runtime: neither a question nor an auth refresh. */
    val isApproval: Boolean get() = kind != "user_input" && kind != "auth_refresh"
}

@Serializable
data class LatestMessage(val role: String, val text: String, val updatedAt: String?)

/**
 * The few shell fields the watch uses (see docs/02-diseno.md §4.2). Everything else in the row,
 * such as `pullRequests`, is dropped on decode.
 */
@Serializable
data class ThreadRow(
    val id: String,
    val projectId: String,
    val title: String,
    val status: String,
    val activityRunStatus: String?,
    val activeRunId: String?,
    val latestRunStopRequested: Boolean,
    val blockedOnThreadWait: Boolean,
    val lastErrorClass: String?,
    val latestRunCompletedAt: String?,
    val latestUserMessageAt: String?,
    val pendingRequest: PendingRequestSummary?,
    val pendingGuestMessageCount: Int,
    val latestMessage: LatestMessage?,
    val archivedAt: String?,
    val deletedAt: String?,
    val snoozedUntil: String?,
    val snoozedAt: String?,
    val settledAt: String?,
    val updatedAt: String,
    val parentThreadId: String?,
    val relationshipToParent: String?,
    val sideChat: Boolean,
    val workflowStep: Boolean,
    val modelSelection: JsonElement?,
    val runtimeMode: String?,
    val location: String = "active",
    val settledOverride: String? = null,
    val pinnedAt: String? = null,
    val interactionMode: String? = null,
    val hasActionableProposedPlan: Boolean = false,
    val latestRunId: String? = null,
    /** A title regeneration the server is running (`titleRegeneration`). */
    val titleRegenerating: Boolean = false,
    val branch: String? = null,
) {
    /** The "Settled" shelf in T3 Code: settled by the user or auto-settled by the server. */
    val isSettled: Boolean get() = settledOverride == "settled"
    val runtimeStatus: String get() = activityRunStatus ?: status
    val isSubagent: Boolean get() = relationshipToParent == "subagent"
    /** `isListedThreadLineage` in contracts: subagents, side chats and workflow steps live inside another view. */
    val isListed: Boolean get() = !isSubagent && !sideChat && !workflowStep

    companion object {
        fun parse(json: JsonObject, location: String = "active"): ThreadRow? {
            val id = json.str("id") ?: return null
            val lineage = json.obj("lineage")
            val pending = json.obj("pendingRuntimeRequest")?.let { request ->
                val requestId = request.str("id") ?: return@let null
                PendingRequestSummary(requestId, request.str("kind") ?: "unknown", request.str("createdAt"))
            }
            val latest = json.obj("latestVisibleMessage")?.let {
                LatestMessage(it.str("role") ?: "assistant", it.str("text").orEmpty(), it.str("updatedAt"))
            }
            return ThreadRow(
                id = id,
                projectId = json.str("projectId").orEmpty(),
                title = json.str("title").orEmpty(),
                status = json.str("status") ?: "idle",
                activityRunStatus = json.str("activityRunStatus"),
                activeRunId = json.str("activeRunId"),
                latestRunStopRequested = json.bool("latestRunStopRequested") == true,
                blockedOnThreadWait = json.bool("blockedOnThreadWait") == true,
                lastErrorClass = json.str("lastErrorClass"),
                latestRunCompletedAt = json.str("latestRunCompletedAt"),
                latestUserMessageAt = json.str("latestUserMessageAt"),
                pendingRequest = pending,
                pendingGuestMessageCount = json.int("pendingGuestMessageCount") ?: 0,
                latestMessage = latest,
                archivedAt = json.str("archivedAt"),
                deletedAt = json.str("deletedAt"),
                snoozedUntil = json.str("snoozedUntil"),
                snoozedAt = json.str("snoozedAt"),
                settledAt = json.str("settledAt"),
                updatedAt = json.str("updatedAt").orEmpty(),
                parentThreadId = lineage?.str("parentThreadId"),
                relationshipToParent = lineage?.str("relationshipToParent"),
                sideChat = lineage?.bool("sideChat") == true,
                workflowStep = lineage?.bool("workflowStep") == true,
                modelSelection = json["modelSelection"]?.takeIf { it !is JsonNull },
                runtimeMode = json.str("runtimeMode"),
                location = location,
                settledOverride = json.str("settledOverride"),
                pinnedAt = json.str("pinnedAt"),
                interactionMode = json.str("interactionMode"),
                hasActionableProposedPlan = json.bool("hasActionableProposedPlan") == true,
                latestRunId = json.str("latestRunId"),
                titleRegenerating = json.obj("titleRegeneration") != null,
                branch = json.str("branch"),
            )
        }
    }
}

@Serializable
data class ProjectRow(
    val id: String,
    val title: String,
    val defaultModelSelection: JsonElement?,
    val defaultThreadEnvMode: String?,
    val archivedAt: String?,
    val updatedAt: String,
    val workspaceRoot: String? = null,
) {
    companion object {
        fun parse(json: JsonObject): ProjectRow? {
            val id = json.str("id") ?: return null
            return ProjectRow(
                id = id,
                title = json.str("title") ?: id,
                defaultModelSelection = json["defaultModelSelection"]?.takeIf { it !is JsonNull },
                defaultThreadEnvMode = json.str("defaultThreadEnvMode"),
                archivedAt = json.str("archivedAt"),
                updatedAt = json.str("updatedAt").orEmpty(),
                workspaceRoot = json.str("workspaceRoot"),
            )
        }
    }
}

/** The parts of `server.subscribeServerConfig` the watch needs. */
data class ServerSettingsView(
    val fallbackModelSelection: JsonElement?,
    val snoozePresets: List<SnoozePreset>,
    val threadStop: Boolean,
    val shellThreadFamilies: Boolean,
    val shellOlderSettled: Boolean,
    /** Folder for threads without a project (`projects.ensureScratch`); null when the server has none. */
    val scratchWorkspaceRoot: String? = null,
    /** `config.providers` and `config.settings`, kept raw for [ModelCatalog]. */
    val catalog: JsonObject? = null,
    val defaultRuntimeMode: String? = null,
) {
    companion object {
        val Default = ServerSettingsView(null, SnoozePreset.Defaults, threadStop = false, shellThreadFamilies = false, shellOlderSettled = false)
    }
}
