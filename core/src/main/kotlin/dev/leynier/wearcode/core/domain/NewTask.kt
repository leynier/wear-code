package dev.leynier.wearcode.core.domain

import dev.leynier.wearcode.core.obj
import dev.leynier.wearcode.core.str
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import java.util.UUID
import kotlin.random.Random

object NewTask {
    val RuntimeModes = listOf("approval-required", "auto-accept-edits", "auto", "full-access")
    const val DEFAULT_RUNTIME_MODE = "full-access"

    /** Mobile's order: newest activity among a project's unarchived threads, then project `updatedAt`, then title. */
    /** Folds case and accents so "codigo" finds "Código". */
    fun matches(project: ProjectRow, query: String): Boolean {
        val q = fold(query.trim())
        return q.isEmpty() || fold(project.title).contains(q)
    }

    /** Accents, case, spaces and separators fold away, so a spoken "wear code" finds "wear-code". */
    private fun fold(text: String): String =
        java.text.Normalizer.normalize(text, java.text.Normalizer.Form.NFD).replace(Regex("[^\\p{L}\\p{N}]+"), "").lowercase()

    /** Model and mode for a thread without a project: the user's newest thread, then the server fallback. */
    fun scratchModel(state: ShellState, settings: ServerSettingsView): JsonElement? =
        newestThread(state, null)?.modelSelection ?: settings.fallbackModelSelection

    fun scratchRuntimeMode(state: ShellState): String =
        newestThread(state, null)?.runtimeMode?.takeIf { it in RuntimeModes } ?: DEFAULT_RUNTIME_MODE

    /** Recent projects, without the internal one that holds threads without a project. */
    fun recentProjects(state: ShellState, scratchWorkspaceRoot: String?): List<ProjectRow> =
        recentProjects(state).filter { scratchWorkspaceRoot == null || it.workspaceRoot != scratchWorkspaceRoot }

    fun recentProjects(state: ShellState): List<ProjectRow> {
        val latestActivity = state.threads.values
            .filter { it.archivedAt == null && it.deletedAt == null }
            .groupBy { it.projectId }
            .mapValues { (_, rows) -> rows.maxOf { it.updatedAt } }
        return state.projects.values
            .filter { it.archivedAt == null }
            .sortedWith(
                compareByDescending<ProjectRow> { latestActivity[it.id].orEmpty() }
                    .thenByDescending { it.updatedAt }
                    .thenBy { it.title.lowercase() },
            )
    }

    /**
     * The phone also reads the project's `t3.json` and the user's local defaults; the watch has
     * neither, so it uses the project default, then the model of the project's newest thread, then
     * the newest thread anywhere, then the server fallback.
     */
    fun modelFor(project: ProjectRow, state: ShellState, settings: ServerSettingsView): JsonElement? =
        project.defaultModelSelection
            ?: newestThread(state, project.id)?.modelSelection
            ?: newestThread(state, null)?.modelSelection
            ?: settings.fallbackModelSelection

    fun runtimeModeFor(project: ProjectRow, state: ShellState): String =
        newestThread(state, project.id)?.runtimeMode?.takeIf { it in RuntimeModes } ?: DEFAULT_RUNTIME_MODE

    fun usesWorktree(project: ProjectRow): Boolean = project.defaultThreadEnvMode == "worktree"

    fun plan(
        project: ProjectRow,
        text: String,
        modelSelection: JsonElement,
        runtimeMode: String,
        worktree: Boolean,
        random: Random = Random.Default,
    ) = NewTaskPlan(
        threadId = UUID.randomUUID().toString(),
        projectId = project.id,
        title = titleSeed(text),
        text = text.trim(),
        modelSelection = modelSelection,
        runtimeMode = runtimeMode,
        worktreeBranch = if (worktree) "t3/" + (1..8).joinToString("") { "0123456789abcdef"[random.nextInt(16)].toString() } else null,
    )

    /** A seed the server replaces with a generated title (`generateTitle: true`). */
    fun titleSeed(text: String): String {
        val firstLine = text.trim().lineSequence().firstOrNull { it.isNotBlank() }?.trim().orEmpty()
        return if (firstLine.length <= 60) firstLine.ifEmpty { "New task" } else firstLine.take(57).trimEnd() + "…"
    }

    /** Short model label for the confirmation screen. */
    fun modelLabel(selection: JsonElement?): String {
        val obj = selection as? JsonObject ?: return "—"
        return obj.str("model") ?: obj.obj("model")?.str("id") ?: obj.str("instanceId") ?: "—"
    }

    /** "Last used" is the thread the user last wrote to; answering a question or approving does not count. */
    private fun newestThread(state: ShellState, projectId: String?): ThreadRow? =
        state.threads.values
            .filter { it.isListed && it.modelSelection != null && (projectId == null || it.projectId == projectId) }
            .maxByOrNull { it.latestUserMessageAt ?: it.updatedAt }
}
