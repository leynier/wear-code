package dev.leynier.wearcode.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.wear.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.ButtonDefaults
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.CompactButton
import androidx.wear.compose.material3.FilledTonalButton
import androidx.wear.compose.material3.CircularProgressIndicator
import androidx.wear.compose.material3.EdgeButton
import androidx.wear.compose.material3.ListHeader
import androidx.wear.compose.material3.OutlinedButton
import androidx.wear.compose.material3.Text
import dev.leynier.wearcode.R
import dev.leynier.wearcode.core.auth.VoiceMode
import dev.leynier.wearcode.core.auth.VoiceRequest
import dev.leynier.wearcode.core.client.ConnectionStatus
import dev.leynier.wearcode.core.domain.VoiceWords
import dev.leynier.wearcode.core.domain.Commands
import dev.leynier.wearcode.core.domain.ModelCatalog
import dev.leynier.wearcode.core.domain.ModelChoice
import dev.leynier.wearcode.core.domain.NewTask
import dev.leynier.wearcode.core.domain.ProjectRow
import dev.leynier.wearcode.repository

/** The dictated text survives the hop from the system input to the confirmation screen. */
object NewTaskDraft {
    var text: String by mutableStateOf("")
}

/**
 * Which machine (paired T3 Code server) runs the new thread. Opening the flow goes straight to the
 * last machine used; [pick] shows the list, from the machine chip on the project screen.
 */
@Composable
fun NewTaskServerScreen(nav: NavHostController, pick: Boolean = false) {
    val context = LocalContext.current
    val environments by context.repository.environments.collectAsStateWithLifecycle()
    LaunchedEffect(environments.map { it.environmentId }) {
        if (pick || environments.isEmpty()) return@LaunchedEffect
        val last = LastMachine.get(context)?.takeIf { id -> environments.any { it.environmentId == id } }
        val target = last ?: environments.singleOrNull()?.environmentId ?: return@LaunchedEffect
        nav.navigate(Routes.projects(target)) { popUpTo(Routes.NEW_TASK) { inclusive = true } }
    }
    ScreenList {
        item { ListHeader { Text(stringResource(R.string.choose_server)) } }
        for (env in environments) {
            item(key = env.environmentId) {
                FilledTonalButton(
                    onClick = {
                        LastMachine.set(context, env.environmentId)
                        nav.navigate(Routes.projects(env.environmentId)) { popUpTo(Routes.HOME) }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    icon = { StatusDot(if (env.status == dev.leynier.wearcode.core.client.ConnectionStatus.Live) WorkingColor else Muted) },
                    label = { Text(env.label, maxLines = 2) },
                    secondaryLabel = { Text(connectionText(env.status), color = Muted) },
                )
            }
        }
        item { Text(stringResource(R.string.pair_more_machines), color = Muted, style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center) }
    }
}

/** The machine the last new thread went to, so the flow can skip the list next time. */
object LastMachine {
    private const val FILE = "new_thread"
    fun get(context: android.content.Context): String? = context.getSharedPreferences(FILE, 0).getString("machine", null)
    fun set(context: android.content.Context, id: String) = context.getSharedPreferences(FILE, 0).edit().putString("machine", id).apply()
}

@Composable
fun NewTaskProjectScreen(nav: NavHostController, environmentId: String) {
    val environments by LocalContext.current.repository.environments.collectAsStateWithLifecycle()
    val env = environments.firstOrNull { it.environmentId == environmentId }
    val scratchRoot = env?.settings?.scratchWorkspaceRoot
    var query by remember { mutableStateOf("") }
    val projects = remember(env?.shell, scratchRoot, query) {
        env?.let { NewTask.recentProjects(it.shell, scratchRoot) }.orEmpty().filter { NewTask.matches(it, query) }
    }
    val context = LocalContext.current
    fun choose(project: String) {
        LastMachine.set(context, environmentId)
        NewTaskDraft.text = ""
        nav.navigate(Routes.confirmTask(environmentId, project))
    }
    // Spoken names are matched against this server's projects, so "wear code" finds "wear-code".
    val search = rememberTextEntry(nav, environmentId, "search:$environmentId", stringResource(R.string.search_projects), {
        VoiceRequest(VoiceMode.Search, env?.let { VoiceWords.projects(it.shell) }.orEmpty())
    }) { query = it }
    // Only while the list is on its way; an offline machine keeps the list so another can be picked.
    if (env == null || (!env.shell.hasSnapshot && env.status in setOf(ConnectionStatus.Live, ConnectionStatus.Connecting))) {
        return LoadingScreen(stringResource(R.string.loading_projects))
    }
    ScreenList {
        item { ListHeader { Text(stringResource(R.string.choose_project)) } }
        // Where the thread will run; tap to pick another paired machine.
        item(key = "machine") {
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                CompactButton(
                    onClick = { nav.navigate(Routes.PICK_MACHINE) },
                    colors = ButtonDefaults.filledTonalButtonColors(),
                    label = { Text(stringResource(R.string.on_machine, env?.label.orEmpty()) + " ›", maxLines = 1) },
                )
            }
        }
        // Always first, as in T3 Code: a thread that is not tied to any repository.
        if (scratchRoot != null) {
            item(key = "scratch") {
                FilledTonalButton(
                    onClick = { choose(SCRATCH_PROJECT) },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.no_project)) },
                    secondaryLabel = { Text(stringResource(R.string.no_project_hint), color = Muted, maxLines = 1) },
                )
            }
        }
        item(key = "search") {
            TextEntryRow(search) {
                OutlinedButton(
                    onClick = search.system,
                    modifier = Modifier.weight(1f),
                    label = { Text(if (query.isBlank()) stringResource(R.string.search_projects) else "⌕ $query", maxLines = 1) },
                    secondaryLabel = if (query.isBlank()) null else ({ Text(stringResource(R.string.change_filter), color = Muted) }),
                )
            }
        }
        if (query.isNotBlank()) {
            item(key = "clear") {
                CompactButton(onClick = { query = "" }, label = { Centered(stringResource(R.string.clear_filter)) })
            }
        }
        if (!env.shell.hasSnapshot) item { Text(connectionText(env.status), color = Muted, textAlign = TextAlign.Center) }
        else if (projects.isEmpty()) {
            item { Text(stringResource(if (query.isBlank()) R.string.no_projects else R.string.no_matching_projects), color = Muted, textAlign = TextAlign.Center) }
        }
        for (project in projects.take(if (query.isBlank()) 20 else 50)) {
            item(key = project.id) {
                Button(
                    onClick = { choose(project.id) },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(project.title, maxLines = 2) },
                )
            }
        }
    }
}

/** Route value for "No project": the confirm screen asks the server for its scratch project on launch. */
const val SCRATCH_PROJECT = "__scratch__"

@Composable
fun NewTaskConfirmScreen(nav: NavHostController, environmentId: String, projectId: String) {
    val context = LocalContext.current
    val environments by context.repository.environments.collectAsStateWithLifecycle()
    val env = environments.firstOrNull { it.environmentId == environmentId }
    val scratch = projectId == SCRATCH_PROJECT
    val noProjectTitle = stringResource(R.string.no_project)
    val project = if (scratch) ProjectRow(SCRATCH_PROJECT, noProjectTitle, null, null, null, "") else env?.shell?.projects?.get(projectId)
    val scope = rememberCoroutineScope()
    var feedback by remember { mutableStateOf<Feedback?>(null) }
    val runner = remember(environmentId) { ActionRunner(context, scope, environmentId) { feedback = it } }
    // The task's words: this project and its branches first. Read before the early return, so the
    // field keeps its place in composition.
    val task = rememberTextEntry(nav, environmentId, "task:$projectId", stringResource(R.string.task_text), {
        VoiceRequest(VoiceMode.Task, env?.let { VoiceWords.of(it.shell, projectId.takeIf { id -> id != SCRATCH_PROJECT }) }.orEmpty())
    }) { NewTaskDraft.text = it }
    if (env == null || project == null) return LoadingScreen(stringResource(R.string.loading_projects))
    // The composer starts from the project's model (or the last one used) and the mode last used there.
    val key = Composer.newTaskKey(projectId)
    LaunchedEffect(key, env.settings.catalog != null) {
        val providers = ModelCatalog.providers(env.settings.catalog, projectId.takeIf { !scratch })
        val current = Composer.drafts[key]
        if (current != null && (current.choice != null || providers.isEmpty())) return@LaunchedEffect
        val raw = ModelChoice.parse(if (scratch) NewTask.scratchModel(env.shell, env.settings) else NewTask.modelFor(project, env.shell, env.settings))
        val resolved = ModelCatalog.resolve(raw, providers)
        val choice = when {
            resolved == null -> raw
            raw != null && resolved.first.instanceId == raw.instanceId && resolved.second.slug == raw.model -> raw
            else -> ModelCatalog.pick(resolved.first, resolved.second)
        }
        val mode = if (scratch) NewTask.scratchRuntimeMode(env.shell) else NewTask.runtimeModeFor(project, env.shell)
        Composer.drafts[key] = ComposerSettings(choice, current?.runtimeMode ?: mode, projectId)
    }
    val draft = Composer.drafts[key]
    var worktree by remember { mutableStateOf(!scratch && NewTask.usesWorktree(project)) }
    // Shared state, so text recorded on the voice screen shows up here.
    val text = NewTaskDraft.text
    val editText = task.system
    val sent = stringResource(R.string.sent)

    ScreenList(
        edgeButton = {
            EdgeButton(
                onClick = {
                    val choice = draft?.choice
                    if (choice == null || text.isBlank() || feedback == Feedback.Sending) return@EdgeButton
                    val providers = ModelCatalog.providers(env.settings.catalog, projectId.takeIf { !scratch })
                    val model = providers.firstOrNull { it.instanceId == choice.instanceId }?.model(choice.model)
                    val plan = NewTask.plan(project, text, ModelCatalog.forSend(choice, model).toJson(), draft.runtimeMode, worktree)
                    runner.run(sent, after = {
                        NewTaskDraft.text = ""
                        Composer.drafts.remove(key)
                        nav.navigate(Routes.thread(environmentId, plan.threadId)) { popUpTo(Routes.HOME) }
                    }) { client ->
                        val target = if (scratch) plan.copy(projectId = client.ensureScratchProject()) else plan
                        client.launchThread(Commands.launchThread(target))
                    }
                },
            ) { Text(stringResource(R.string.launch)) }
        },
    ) {
        item { ListHeader { Text(project.title, maxLines = 2) } }
        if (text.isNotBlank()) item {
            Button(onClick = editText, modifier = Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.task_text)) }, secondaryLabel = { Text(text, maxLines = 4) })
        }
        task.server?.let { record -> item {
            Button(
                onClick = record,
                modifier = Modifier.fillMaxWidth(),
                icon = { Icon(painterResource(R.drawable.ic_mic), contentDescription = null, modifier = Modifier.size(20.dp)) },
                label = { Centered(stringResource(R.string.record_audio)) },
            )
        } }
        if (text.isBlank()) item {
            FilledTonalButton(onClick = editText, modifier = Modifier.fillMaxWidth(), label = { Centered(stringResource(R.string.dictate)) })
        }
        if (draft?.choice == null) {
            item { Text(stringResource(R.string.no_model), color = ErrorColor, textAlign = TextAlign.Center) }
        } else {
            item { ComposerChip(nav, environmentId, key) }
        }
        if (!scratch) {
            item {
                OutlinedButton(
                    onClick = { worktree = !worktree },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(stringResource(if (worktree) R.string.task_workspace_worktree else R.string.task_workspace_root)) },
                )
            }
        }
        when (val current = feedback) {
            Feedback.Sending -> item { CircularProgressIndicator() }
            is Feedback.Failed -> item { Text(current.text, color = ErrorColor, textAlign = TextAlign.Center) }
            else -> Unit
        }
    }
}
