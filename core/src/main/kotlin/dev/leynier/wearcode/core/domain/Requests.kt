package dev.leynier.wearcode.core.domain

import dev.leynier.wearcode.core.arr
import dev.leynier.wearcode.core.bool
import dev.leynier.wearcode.core.obj
import dev.leynier.wearcode.core.objects
import dev.leynier.wearcode.core.str
import kotlinx.serialization.json.JsonObject

data class ApprovalOption(val decision: String, val label: String?, val warning: String?)

data class QuestionOption(val label: String, val description: String, val value: String?) {
    /** `pendingUserInput.ts` answers with the option's value, falling back to its label. */
    val answer: String get() = value ?: label
}

data class Question(
    val id: String,
    val header: String,
    val question: String,
    val options: List<QuestionOption>,
    val multiSelect: Boolean,
    val allowCustomAnswer: Boolean,
    val required: Boolean,
)

sealed interface PendingRequest {
    val threadId: String
    val requestId: String
    val canRespond: Boolean

    data class Approval(
        override val threadId: String,
        override val requestId: String,
        val requestKind: String,
        val prompt: String?,
        val reason: String?,
        /** Null means the provider listed none; the UI falls back to the mobile defaults. */
        val options: List<ApprovalOption>?,
        override val canRespond: Boolean,
    ) : PendingRequest

    data class UserInput(
        override val threadId: String,
        override val requestId: String,
        val questions: List<Question>,
        override val canRespond: Boolean,
    ) : PendingRequest

    /** A kind the watch cannot answer (for example an auth refresh); shown with "open on phone". */
    data class Other(override val threadId: String, override val requestId: String, val kind: String) : PendingRequest {
        override val canRespond: Boolean get() = false
    }
}

object Requests {
    /** Default choices when an approval lists none, as `PendingApprovalCard` on mobile. */
    val DefaultApprovalDecisions = listOf("accept", "acceptForSession", "decline")

    /**
     * Pending requests from a `subscribeThread` snapshot projection, matched to their
     * `approval_request` / `user_input_request` rows by `requestId`.
     */
    fun fromProjection(threadId: String, projection: JsonObject): List<PendingRequest> {
        val pending = projection.arr("runtimeRequests")?.objects().orEmpty().filter { it.str("status") == "pending" }
        if (pending.isEmpty()) return emptyList()
        val rows = buildMap {
            fun index(item: JsonObject?) {
                val requestId = item?.str("requestId") ?: return
                if (item.str("type") == "approval_request" || item.str("type") == "user_input_request") put(requestId, item)
            }
            projection.arr("turnItems")?.objects()?.forEach { index(it.obj("item") ?: it) }
            projection.arr("visibleTurnItems")?.objects()?.forEach { index(it.obj("item")) }
        }
        return pending.mapNotNull { request ->
            val requestId = request.str("id") ?: return@mapNotNull null
            val kind = request.str("kind") ?: "unknown"
            val live = request.obj("responseCapability")?.str("type") != "not_resumable"
            val row = rows[requestId]
            when {
                kind == "user_input" && row != null -> PendingRequest.UserInput(threadId, requestId, questions(row), live)
                kind != "user_input" && kind != "auth_refresh" && kind != "dynamic_tool_call" -> PendingRequest.Approval(
                    threadId = threadId,
                    requestId = requestId,
                    requestKind = row?.str("requestKind") ?: kind,
                    prompt = row?.str("prompt"),
                    reason = row?.str("reason"),
                    options = row?.arr("options")?.objects()?.mapNotNull { option ->
                        option.str("decision")?.let { ApprovalOption(it, option.str("label"), option.str("warning")) }
                    },
                    canRespond = live,
                )
                else -> PendingRequest.Other(threadId, requestId, kind)
            }
        }
    }

    private fun questions(row: JsonObject): List<Question> = row.arr("questions")?.objects().orEmpty().mapNotNull { q ->
        val id = q.str("id") ?: return@mapNotNull null
        Question(
            id = id,
            header = q.str("header").orEmpty(),
            question = q.str("question").orEmpty(),
            options = q.arr("options")?.objects().orEmpty().mapNotNull { o ->
                o.str("label")?.let { QuestionOption(it, o.str("description").orEmpty(), o.str("value")) }
            },
            multiSelect = q.bool("multiSelect") == true,
            // Allowed unless the provider says no, as the phone and desktop read it.
            allowCustomAnswer = q.bool("allowCustomAnswer") != false,
            required = q.bool("required") != false,
        )
    }
}
