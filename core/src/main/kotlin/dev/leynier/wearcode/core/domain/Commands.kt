package dev.leynier.wearcode.core.domain

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import java.time.Instant
import java.util.UUID

/** `orchestration.dispatchCommand` payloads (contracts/orchestrationV2.ts OrchestrationV2Command). */
object Commands {
    const val DISPATCH = "orchestration.dispatchCommand"
    const val LAUNCH = "orchestration.launchThread"
    const val OLDER_SETTLED = "orchestration.getOlderSettledThreads"

    fun newId(): String = UUID.randomUUID().toString()

    fun respondApproval(threadId: String, requestId: String, decision: String, commandId: String = newId()) = buildJsonObject {
        put("type", "runtime-request.respond")
        put("commandId", commandId)
        put("threadId", threadId)
        put("requestId", requestId)
        put("decision", decision)
    }

    fun answerQuestions(threadId: String, requestId: String, answers: Map<String, List<String>>, multiSelect: Set<String>, commandId: String = newId()) = buildJsonObject {
        put("type", "runtime-request.respond")
        put("commandId", commandId)
        put("threadId", threadId)
        put("requestId", requestId)
        putJsonObject("answers") {
            for ((questionId, values) in answers) {
                if (questionId in multiSelect) put(questionId, JsonArray(values.map(::JsonPrimitive)))
                else put(questionId, values.firstOrNull().orEmpty())
            }
        }
    }

    fun dismissQuestion(threadId: String, requestId: String, commandId: String = newId()) = buildJsonObject {
        put("type", "thread.user-input.dismiss")
        put("commandId", commandId)
        put("threadId", threadId)
        put("requestId", requestId)
    }

    /**
     * [mode] is how a reply meets a running turn, as the phone's composer: `queue` waits for it
     * (`queue_after_active`), `steer` and `restart` go in now (`deliveryIntent`), `auto` lets the server pick.
     */
    fun sendMessage(threadId: String, text: String, commandId: String = newId(), messageId: String = newId(), modelSelection: JsonElement? = null, mode: String = "auto") = buildJsonObject {
        put("type", "message.dispatch")
        put("commandId", commandId)
        put("threadId", threadId)
        put("messageId", messageId)
        put("text", text)
        put("attachments", JsonArray(emptyList()))
        put("createdBy", "user")
        put("creationSource", "mobile")
        if (mode != "queue") put("deliveryIntent", mode)
        putJsonObject("dispatchMode") { put("type", if (mode == "queue") "queue_after_active" else "start_immediately") }
        modelSelection?.let { put("modelSelection", it) }
    }

    /** Same provider instance only: another instance needs `provider.switch` and a thread that allows a handoff. */
    fun setModelSelection(threadId: String, modelSelection: JsonElement, commandId: String = newId()) = buildJsonObject {
        put("type", "thread.model-selection.set")
        put("commandId", commandId)
        put("threadId", threadId)
        put("modelSelection", modelSelection)
    }

    /** Hands the thread to another provider instance; only when [Handoff.supported]. */
    fun switchProvider(threadId: String, modelSelection: JsonElement, commandId: String = newId()) = buildJsonObject {
        put("type", "provider.switch")
        put("commandId", commandId)
        put("threadId", threadId)
        put("modelSelection", modelSelection)
    }

    fun stopThread(threadId: String, commandId: String = newId()) = buildJsonObject {
        put("type", "thread.stop")
        put("commandId", commandId)
        put("threadId", threadId)
    }

    fun stopSubagent(threadId: String, runId: String, subagentId: String, commandId: String = newId()) = buildJsonObject {
        put("type", "subagent.stop")
        put("commandId", commandId)
        put("threadId", threadId)
        put("runId", runId)
        put("subagentId", subagentId)
    }

    fun setRuntimeMode(threadId: String, runtimeMode: String, commandId: String = newId()) = buildJsonObject {
        put("type", "thread.runtime-mode.set")
        put("commandId", commandId)
        put("threadId", threadId)
        put("runtimeMode", runtimeMode)
    }

    /** `thread.stop` when the server advertises it, else interrupt the active run and hold its queue. */
    fun stop(row: ThreadRow, threadStopSupported: Boolean, commandId: String = newId()): JsonObject? = when {
        threadStopSupported -> buildJsonObject {
            put("type", "thread.stop")
            put("commandId", commandId)
            put("threadId", row.id)
        }
        row.activeRunId != null -> buildJsonObject {
            put("type", "run.interrupt")
            put("commandId", commandId)
            put("threadId", row.id)
            put("runId", row.activeRunId)
            put("holdQueue", true)
        }
        else -> null
    }

    fun snooze(threadId: String, until: Instant, commandId: String = newId()) = buildJsonObject {
        put("type", "thread.snooze")
        put("commandId", commandId)
        put("threadId", threadId)
        put("snoozedUntil", until.toString())
    }

    fun unsnooze(threadId: String, commandId: String = newId()) = buildJsonObject {
        put("type", "thread.unsnooze")
        put("commandId", commandId)
        put("threadId", threadId)
        put("reason", "user")
    }

    fun pin(threadId: String, commandId: String = newId()) = simple("thread.pin", threadId, commandId)
    fun unpin(threadId: String, commandId: String = newId()) = simple("thread.unpin", threadId, commandId)
    fun delete(threadId: String, commandId: String = newId()) = simple("thread.delete", threadId, commandId)

    fun rename(threadId: String, title: String, commandId: String = newId()) = buildJsonObject {
        put("type", "thread.metadata.update")
        put("commandId", commandId)
        put("threadId", threadId)
        put("title", title.trim())
    }

    fun regenerateTitle(threadId: String, commandId: String = newId()) = buildJsonObject {
        put("type", "thread.metadata.update")
        put("commandId", commandId)
        put("threadId", threadId)
        put("regenerateTitle", true)
    }

    /** T3 Code's "continue" (▶) after a stopped or usage-limited run; the text is its fallback. */
    fun continueRun(threadId: String, runId: String, commandId: String = newId(), messageId: String = newId()) = buildJsonObject {
        put("type", "message.dispatch")
        put("commandId", commandId)
        put("threadId", threadId)
        put("messageId", messageId)
        put("manualContinuationOfRunId", runId)
        put("text", "Continue where you left off.")
        put("attachments", JsonArray(emptyList()))
        put("createdBy", "user")
        put("creationSource", "mobile")
        putJsonObject("dispatchMode") { put("type", "start_immediately") }
    }

    fun settle(threadId: String, commandId: String = newId()) = simple("thread.settle", threadId, commandId)

    fun unsettle(threadId: String, commandId: String = newId()) = buildJsonObject {
        put("type", "thread.unsettle")
        put("commandId", commandId)
        put("threadId", threadId)
        put("reason", "user")
    }

    fun archive(threadId: String, commandId: String = newId()) = simple("thread.archive", threadId, commandId)
    fun unarchive(threadId: String, commandId: String = newId()) = simple("thread.unarchive", threadId, commandId)

    private fun simple(type: String, threadId: String, commandId: String) = buildJsonObject {
        put("type", type)
        put("commandId", commandId)
        put("threadId", threadId)
    }

    fun launchThread(plan: NewTaskPlan, commandId: String = newId(), messageId: String = newId()) = buildJsonObject {
        put("commandId", commandId)
        put("creationSource", "mobile")
        put("threadId", plan.threadId)
        put("projectId", plan.projectId)
        put("title", plan.title)
        put("generateTitle", true)
        put("modelSelection", plan.modelSelection)
        put("runtimeMode", plan.runtimeMode)
        put("interactionMode", "default")
        putJsonObject("workspaceStrategy") {
            if (plan.worktreeBranch != null) {
                put("type", "worktree")
                put("baseRef", "HEAD")
                put("branch", plan.worktreeBranch)
            } else {
                put("type", "root")
            }
        }
        putJsonObject("initialMessage") {
            put("messageId", messageId)
            put("text", plan.text)
            put("attachments", JsonArray(emptyList()))
        }
    }
}

data class NewTaskPlan(
    val threadId: String,
    val projectId: String,
    val title: String,
    val text: String,
    val modelSelection: JsonElement,
    val runtimeMode: String,
    /** Null launches in the project root; otherwise a new worktree on this branch. */
    val worktreeBranch: String?,
)
