package dev.leynier.wearcode.core.domain

import dev.leynier.wearcode.core.arr
import dev.leynier.wearcode.core.bool
import dev.leynier.wearcode.core.int
import dev.leynier.wearcode.core.long
import dev.leynier.wearcode.core.obj
import dev.leynier.wearcode.core.objects
import dev.leynier.wearcode.core.str
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

enum class ActivityKind { Command, FileChange, Search, Web, Todo, Plan, Tool }

/** One line of what happened in a thread, as the watch shows it. */
sealed interface TimelineEntry {
    val id: String

    data class UserMessage(override val id: String, val text: String) : TimelineEntry
    data class AgentMessage(override val id: String, val text: String, val streaming: Boolean) : TimelineEntry
    data class Activity(
        override val id: String,
        val kind: ActivityKind,
        val summary: String,
        val running: Boolean,
        val failed: Boolean,
    ) : TimelineEntry
}

/** A message, or a run of consecutive tool calls shown as one row (T3 Code's "Hide all" tool calls). */
sealed interface TimelineBlock {
    val key: String

    data class Message(val entry: TimelineEntry) : TimelineBlock {
        override val key: String get() = entry.id
    }

    data class Tools(val entries: List<TimelineEntry.Activity>) : TimelineBlock {
        override val key: String get() = "tools-" + entries.first().id
        val running: Boolean get() = entries.any { it.running }
        val failedCount: Int get() = entries.count { it.failed }
    }
}

/** What the detail screen reads from one bounded `subscribeThread` snapshot. */
data class ThreadSnapshot(
    val requests: List<PendingRequest>,
    val timeline: List<TimelineEntry>,
    /** Opaque cursor for `GET /api/orchestration/threads/:id/history`; null when the window holds everything. */
    val historyCursor: String? = null,
    val hasOlder: Boolean = false,
    /** The thread's model as the server holds it, which the shell row may lag. */
    val modelSelection: ModelChoice? = null,
    val runtimeMode: String? = null,
    /** Whether a reply may move the thread to another provider instance (`provider.switch`). */
    val canSwitchProvider: Boolean = false,
    /** A reply can steer or restart the running turn; otherwise it can only queue. */
    val canSteer: Boolean = false,
    val subagents: List<SubagentInfo> = emptyList(),
)

/** One older page: entries oldest first, and where the next (older) page starts. */
data class HistoryPage(val entries: List<TimelineEntry>, val nextCursor: String?, val hasMore: Boolean)

object Timeline {
    /**
     * The last [limit] conversation entries, oldest first, from the projection's visible items
     * (the same transcript order the apps show). Reasoning and request rows are left out: requests
     * have their own cards.
     */
    fun fromProjection(projection: JsonObject, limit: Int = 12): List<TimelineEntry> {
        val visible = projection.arr("visibleTurnItems")?.objects().orEmpty()
        val items = if (visible.isNotEmpty()) {
            visible.sortedBy { it.long("position") ?: 0 }.mapNotNull { it.obj("item") }
        } else {
            projection.arr("turnItems")?.objects().orEmpty().map { it.obj("item") ?: it }.sortedBy { it.long("ordinal") ?: 0 }
        }
        return items.mapNotNull(::entry).takeLast(limit)
    }

    /** Entries from a history page's projected items (`{position, item}`), oldest first. */
    fun fromProjectedItems(items: List<JsonObject>): List<TimelineEntry> =
        items.sortedBy { it.long("position") ?: 0 }.mapNotNull { it.obj("item") }.mapNotNull(::entry)

    /** Older entries go first; an entry the newer list also holds keeps its newer copy. */
    fun merge(older: List<TimelineEntry>, newer: List<TimelineEntry>): List<TimelineEntry> {
        val held = newer.mapTo(HashSet()) { it.id }
        return older.filter { it.id !in held }.distinctBy { it.id } + newer
    }

    /** Groups consecutive tool calls; messages stay single blocks. Keeps the entries' order. */
    fun blocks(entries: List<TimelineEntry>): List<TimelineBlock> {
        val result = mutableListOf<TimelineBlock>()
        val tools = mutableListOf<TimelineEntry.Activity>()
        fun flush() {
            if (tools.isNotEmpty()) result += TimelineBlock.Tools(tools.toList())
            tools.clear()
        }
        for (entry in entries) {
            if (entry is TimelineEntry.Activity) tools += entry else {
                flush()
                result += TimelineBlock.Message(entry)
            }
        }
        flush()
        return result
    }

    private val CD_PREFIX = Regex("""^\s*cd\s+("[^"]*"|'[^']*'|\S+)\s*(&&|;)\s*""")

    /** The command's first meaningful line, without the `cd <dir> &&` agents prepend to everything. */
    fun commandSummary(input: String): String {
        var command = input.trim()
        while (true) {
            val match = CD_PREFIX.find(command) ?: break
            command = command.substring(match.range.last + 1)
        }
        return command.lineSequence().firstOrNull { it.isNotBlank() }?.trim()?.replace(Regex("\\s+"), " ").orEmpty()
    }

    private fun entry(item: JsonObject): TimelineEntry? {
        val id = item.str("id") ?: return null
        val running = item.str("status") == "running" || item.str("status") == "in_progress"
        val failed = item.str("status") == "failed"
        val title = item.str("title")?.takeIf { it.isNotBlank() }
        return when (item.str("type")) {
            "user_message" -> item.str("text")?.takeIf { it.isNotBlank() }?.let { TimelineEntry.UserMessage(id, it) }
            "assistant_message" -> item.str("text")?.takeIf { it.isNotBlank() }?.let {
                TimelineEntry.AgentMessage(id, it, item.bool("streaming") == true)
            }
            "command_execution" -> {
                val command = item.str("input")?.let(::commandSummary)?.takeIf { it.isNotEmpty() } ?: title ?: return null
                val exit = item.int("exitCode")
                TimelineEntry.Activity(id, ActivityKind.Command, command, running, failed || item.bool("outputIndicatesFailure") == true || (exit != null && exit != 0))
            }
            "file_change" -> {
                val name = item.str("fileName") ?: return null
                val adds = item.int("additions")
                val dels = item.int("deletions")
                val counts = listOfNotNull(adds?.let { "+$it" }, dels?.let { "−$it" }).joinToString(" ")
                TimelineEntry.Activity(id, ActivityKind.FileChange, listOf(name.substringAfterLast('/'), counts).filter { it.isNotEmpty() }.joinToString(" "), running, failed)
            }
            "file_search" -> TimelineEntry.Activity(id, ActivityKind.Search, item.str("pattern") ?: title ?: return null, running, failed)
            "web_search" -> {
                val query = (item.arr("patterns")?.firstOrNull() as? JsonPrimitive)?.content ?: title ?: return null
                TimelineEntry.Activity(id, ActivityKind.Web, query, running, failed)
            }
            "todo_list" -> {
                val steps = item.arr("steps")?.objects().orEmpty()
                if (steps.isEmpty()) return null
                val done = steps.count { it.str("status") == "completed" }
                val current = steps.firstOrNull { it.str("status") == "running" }?.str("step") ?: steps.firstOrNull { it.str("status") == "pending" }?.str("step")
                TimelineEntry.Activity(id, ActivityKind.Todo, "$done/${steps.size}" + (current?.let { " · $it" } ?: ""), running, failed)
            }
            "proposed_plan" -> TimelineEntry.Activity(id, ActivityKind.Plan, title ?: item.str("markdown")?.lineSequence()?.firstOrNull { it.isNotBlank() }?.trimStart('#', ' ') ?: return null, running, failed)
            "dynamic_tool" -> TimelineEntry.Activity(id, ActivityKind.Tool, title ?: item.str("toolName") ?: item.str("name") ?: return null, running, failed)
            else -> null
        }
    }
}
