package dev.leynier.wearcode.core.domain

import dev.leynier.wearcode.core.arr
import dev.leynier.wearcode.core.long
import dev.leynier.wearcode.core.obj
import dev.leynier.wearcode.core.objects
import dev.leynier.wearcode.core.str
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

/**
 * Local projection of `orchestration.subscribeShell`. Immutable so UI and tile can share snapshots.
 * A missing row never proves a thread was deleted (shell snapshots are partial).
 */
@Serializable
data class ShellState(
    val threads: Map<String, ThreadRow> = emptyMap(),
    val projects: Map<String, ProjectRow> = emptyMap(),
    val sequence: Long? = null,
    val synchronized: Boolean = false,
    /** Settled threads the server left out of the snapshot (`omitOlderSettled`) and not yet paged in. */
    val olderSettledCount: Int = 0,
    /** Where the next `getOlderSettledThreads` page starts: the snapshot's cut, then the last row read. */
    val olderSettledAt: String? = null,
    val olderSettledAfterId: String? = null,
) {
    /**
     * Merges a page of older settled rows (newest settle first) and moves the cursor past it. The
     * server's count of what is left drives the "more" control; the rows join the Settled shelf.
     */
    fun withOlderSettledPage(rows: List<ThreadRow>, remaining: Int): ShellState {
        val last = rows.lastOrNull()
        return copy(
            threads = threads + rows.filter { it.id !in threads }.associateBy { it.id },
            olderSettledCount = remaining,
            olderSettledAt = last?.settledAt ?: olderSettledAt,
            olderSettledAfterId = last?.id ?: olderSettledAfterId,
        )
    }

    val hasSnapshot: Boolean get() = sequence != null

    fun apply(item: JsonObject): ShellState = when (item.str("kind")) {
        // A snapshot carrying `resolvedRepositoryIdentityRoots` is a project-metadata refresh with no
        // threads (ws.ts loadProjectMetadataSnapshot): merge its projects, never replace the rows.
        "snapshot" -> if (item.containsKey("resolvedRepositoryIdentityRoots") && hasSnapshot) mergeProjects(item.obj("snapshot"))
        else fromSnapshot(item.obj("snapshot") ?: JsonObject(emptyMap()))
        "synchronized" -> copy(synchronized = true)
        "snapshot-required" -> copy(sequence = null, synchronized = false)
        "thread.updated" -> {
            val location = item.str("location") ?: "active"
            val row = item.obj("thread")?.let { ThreadRow.parse(it, location) }
            if (row == null) this else withSequence(item).copy(threads = threads + (row.id to row))
        }
        "thread.removed" -> {
            val id = item.str("threadId")
            if (id == null) this else withSequence(item).copy(threads = threads - id)
        }
        "project.updated" -> {
            val row = item.obj("project")?.let(ProjectRow::parse)
            if (row == null) this else withSequence(item).copy(projects = projects + (row.id to row))
        }
        "project.removed" -> {
            val id = item.str("projectId")
            if (id == null) this else withSequence(item).copy(projects = projects - id)
        }
        else -> this
    }

    private fun withSequence(item: JsonObject): ShellState {
        val seq = item.long("sequence") ?: return this
        return copy(sequence = maxOf(sequence ?: 0, seq))
    }

    private fun mergeProjects(snapshot: JsonObject?): ShellState {
        val rows = snapshot?.arr("projects")?.objects().orEmpty().mapNotNull(ProjectRow::parse)
        return copy(projects = projects + rows.associateBy { it.id })
    }

    private fun fromSnapshot(snapshot: JsonObject): ShellState {
        val active = snapshot.arr("threads")?.objects().orEmpty().mapNotNull { ThreadRow.parse(it, "active") }
        val archived = snapshot.arr("archivedThreads")?.objects().orEmpty().mapNotNull { ThreadRow.parse(it, "archive") }
        val projectRows = snapshot.arr("projects")?.objects().orEmpty().mapNotNull(ProjectRow::parse)
        return ShellState(
            threads = (active + archived).associateBy { it.id },
            projects = projectRows.associateBy { it.id },
            sequence = snapshot.long("snapshotSequence") ?: 0,
            synchronized = synchronized,
            olderSettledCount = snapshot.obj("olderSettled")?.arr("counts")?.objects().orEmpty().sumOf { it.long("count") ?: 0L }.toInt(),
            olderSettledAt = snapshot.obj("olderSettled")?.str("before"),
        )
    }
}
