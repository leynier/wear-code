package dev.leynier.wearcode.core.domain

/** Names a speaker is likely to say about this server's work, most recent first, for dictation. */
object VoiceWords {
    /** Project titles, then branches; [projectId]'s own come first when a field belongs to one project. */
    fun of(state: ShellState, projectId: String? = null): List<String> {
        val projects = NewTask.recentProjects(state)
        val branches = state.threads.values
            .filter { it.archivedAt == null && it.deletedAt == null && !it.branch.isNullOrBlank() }
            .sortedByDescending { it.updatedAt }
        val (own, others) = branches.partition { it.projectId == projectId }
        return buildList {
            projects.firstOrNull { it.id == projectId }?.let { add(it.title) }
            own.mapTo(this) { it.branch!! }
            projects.filter { it.id != projectId }.mapTo(this) { it.title }
            others.mapTo(this) { it.branch!! }
        }
    }

    fun projects(state: ShellState): List<String> = NewTask.recentProjects(state).map { it.title }
}
