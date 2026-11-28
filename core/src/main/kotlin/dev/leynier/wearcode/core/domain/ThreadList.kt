package dev.leynier.wearcode.core.domain

import java.time.Instant

/** Ordered by priority, as `resolveThreadListV2Status` in the mobile app. */
enum class ThreadStatus {
    Approval, Input, GuestRequest, BlockedOnThread, Working, Waiting, Limited, Failed, Ready;

    val needsUser: Boolean get() = this == Approval || this == Input
    val needsAttention: Boolean get() = needsUser || this == GuestRequest
}

/** A pending request of a subagent, surfaced on its listed ancestor. */
data class SubagentRequest(val childThreadId: String, val request: PendingRequestSummary)

data class ThreadItem(
    val row: ThreadRow,
    val status: ThreadStatus,
    val subagentRequests: List<SubagentRequest>,
) {
    val id: String get() = row.id
    /** Every request the user could answer from this thread's view, own first. */
    val requests: List<Pair<String, PendingRequestSummary>>
        get() = listOfNotNull(row.pendingRequest?.let { row.id to it }) + subagentRequests.map { it.childThreadId to it.request }
}

/** T3 Code's home shelves, plus "needs you" pulled out of the active list for the watch. */
/** The desktop sidebar's shelves, in its order; threads waiting for the user sit in Done, as there. */
enum class ThreadSection { Pinned, Done, Working, Snoozed, Settled }

data class SectionedThreads(
    val sections: Map<ThreadSection, List<ThreadItem>>,
    /** Settled threads not in the snapshot; the watch only counts them. */
    val olderSettledCount: Int,
) {
    operator fun get(section: ThreadSection): List<ThreadItem> = sections[section].orEmpty()
}

object ThreadList {
    private val WORKING = setOf("preparing", "queued", "starting", "running", "waiting")

    fun status(row: ThreadRow, subagentRequests: List<SubagentRequest> = emptyList()): ThreadStatus {
        val runtime = row.runtimeStatus
        return when {
            row.pendingRequest?.isApproval == true || subagentRequests.any { it.request.isApproval } -> ThreadStatus.Approval
            row.pendingRequest?.isUserInput == true || subagentRequests.any { it.request.isUserInput } -> ThreadStatus.Input
            row.pendingGuestMessageCount > 0 -> ThreadStatus.GuestRequest
            runtime == "running" && row.blockedOnThreadWait -> ThreadStatus.BlockedOnThread
            runtime in WORKING -> ThreadStatus.Working
            runtime == "idle" -> ThreadStatus.Waiting
            runtime == "failed" -> if (row.lastErrorClass == "usage_limit") ThreadStatus.Limited else ThreadStatus.Failed
            else -> ThreadStatus.Ready
        }
    }

    /** Requests of live subagent rows, attached to their nearest listed ancestor. */
    fun subagentRequests(threads: Map<String, ThreadRow>): Map<String, List<SubagentRequest>> {
        val result = mutableMapOf<String, MutableList<SubagentRequest>>()
        for (row in threads.values) {
            val request = row.pendingRequest ?: continue
            if (row.isListed) continue
            val ancestor = listedAncestor(row, threads) ?: continue
            result.getOrPut(ancestor) { mutableListOf() } += SubagentRequest(row.id, request)
        }
        return result
    }

    private fun listedAncestor(row: ThreadRow, threads: Map<String, ThreadRow>): String? {
        var current = row
        repeat(32) {
            val parentId = current.parentThreadId ?: return null
            val parent = threads[parentId] ?: return null
            if (parent.isListed) return parent.id
            current = parent
        }
        return null
    }

    /**
     * `isThreadWorking` in client-runtime/state/threadInbox.ts: an active or idle run with nothing
     * pending from the user, except a plan-mode thread whose finished run left a plan to act on.
     */
    fun isWorking(item: ThreadItem): Boolean {
        val row = item.row
        if (item.status.needsUser || item.subagentRequests.isNotEmpty()) return false
        if (row.runtimeStatus !in WORKING && row.runtimeStatus != "idle") return false
        val runSettled = row.latestRunId != null && row.status !in WORKING && row.activeRunId != row.latestRunId
        return !(row.interactionMode == "plan" && row.hasActionableProposedPlan && runSettled)
    }

    /**
     * The run T3 Code's ▶ continues (`deriveResumableRunId`): the latest run stopped, or failed on a
     * usage limit. The server re-checks native resume support; nothing can continue while a request waits.
     */
    fun resumableRunId(item: ThreadItem): String? {
        val row = item.row
        if (item.requests.isNotEmpty() || row.activeRunId != null) return null
        val resumable = row.status == "interrupted" || (row.status == "failed" && row.lastErrorClass == "usage_limit")
        return row.latestRunId?.takeIf { resumable }
    }

    /** Partitions like `buildThreadListV2Items`: snoozed first, then settled, pinned, working, the rest. */
    fun sections(state: ShellState, now: Instant): SectionedThreads {
        val subagents = subagentRequests(state.threads)
        val buckets = ThreadSection.entries.associateWith { mutableListOf<ThreadItem>() }
        state.threads.values
            .filter { it.isListed && it.location == "active" && it.archivedAt == null && it.deletedAt == null }
            .forEach { row ->
                val children = subagents[row.id].orEmpty()
                val item = ThreadItem(row, status(row, children), children)
                val section = when {
                    Snooze.effectiveSnoozed(item, now) -> ThreadSection.Snoozed
                    row.isSettled -> ThreadSection.Settled
                    row.pinnedAt != null -> ThreadSection.Pinned
                    isWorking(item) -> ThreadSection.Working
                    else -> ThreadSection.Done
                }
                buckets.getValue(section) += item
            }
        val byPriority = compareBy<ThreadItem> { it.status }.thenByDescending { it.row.updatedAt }
        return SectionedThreads(
            sections = mapOf(
                ThreadSection.Pinned to buckets.getValue(ThreadSection.Pinned).sortedByDescending { it.row.pinnedAt },
                // On a wrist, what waits for the user leads its shelf.
                ThreadSection.Done to buckets.getValue(ThreadSection.Done).sortedWith(compareByDescending<ThreadItem> { it.status.needsAttention }.then(byPriority)),
                ThreadSection.Working to buckets.getValue(ThreadSection.Working).sortedByDescending { it.row.latestUserMessageAt ?: it.row.updatedAt },
                ThreadSection.Snoozed to buckets.getValue(ThreadSection.Snoozed).sortedBy { it.row.snoozedUntil },
                ThreadSection.Settled to buckets.getValue(ThreadSection.Settled).sortedByDescending { it.row.settledAt ?: it.row.updatedAt },
            ),
            olderSettledCount = state.olderSettledCount,
        )
    }

    /** Everything in the active shelves (not snoozed or settled), most urgent first; feeds the Tile. */
    fun build(state: ShellState, now: Instant): List<ThreadItem> {
        val sections = sections(state, now)
        return listOf(ThreadSection.Pinned, ThreadSection.Working, ThreadSection.Done).flatMap { sections[it] }
    }
}
