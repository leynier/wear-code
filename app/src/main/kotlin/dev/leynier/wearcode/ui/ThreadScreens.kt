package dev.leynier.wearcode.ui

import android.content.Context
import androidx.compose.foundation.clickable
import androidx.wear.compose.material3.CompactButton
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxSize
import androidx.wear.compose.foundation.lazy.TransformingLazyColumn
import androidx.wear.compose.foundation.lazy.rememberTransformingLazyColumnState
import androidx.wear.compose.material3.ScreenScaffold
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.wear.compose.material3.FilledIconButton
import androidx.wear.compose.material3.LocalContentColor
import androidx.wear.compose.material3.FilledTonalIconButton
import androidx.wear.compose.material3.Icon
import dev.leynier.wearcode.core.domain.Timeline
import dev.leynier.wearcode.core.domain.TimelineBlock
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.rememberUpdatedState
import androidx.wear.compose.material3.EdgeButton
import dev.leynier.wearcode.core.domain.ActivityKind
import dev.leynier.wearcode.core.domain.ThreadSnapshot
import dev.leynier.wearcode.core.domain.TimelineEntry
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.text.font.FontFamily
import androidx.wear.compose.material3.MaterialTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import androidx.wear.compose.foundation.lazy.TransformingLazyColumnScope
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.ButtonDefaults
import androidx.wear.compose.material3.CircularProgressIndicator
import androidx.wear.compose.material3.FilledTonalButton
import androidx.wear.compose.material3.ListHeader
import androidx.wear.compose.material3.OutlinedButton
import androidx.wear.compose.material3.Text
import dev.leynier.wearcode.R
import dev.leynier.wearcode.core.auth.VoiceMode
import dev.leynier.wearcode.core.auth.VoiceRequest
import dev.leynier.wearcode.core.domain.VoiceWords
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.first
import dev.leynier.wearcode.core.client.ConnectionStatus
import dev.leynier.wearcode.core.client.EnvironmentClient
import dev.leynier.wearcode.core.client.EnvironmentState
import dev.leynier.wearcode.core.client.NotConnectedException
import dev.leynier.wearcode.core.domain.Commands
import dev.leynier.wearcode.core.domain.ModelChoice
import dev.leynier.wearcode.core.domain.NewTask
import dev.leynier.wearcode.core.domain.PendingRequest
import dev.leynier.wearcode.core.domain.Requests
import dev.leynier.wearcode.core.domain.Snooze
import dev.leynier.wearcode.core.domain.ThreadItem
import dev.leynier.wearcode.core.domain.ThreadList
import dev.leynier.wearcode.core.domain.ThreadStatus
import dev.leynier.wearcode.core.rpc.RpcFailure
import dev.leynier.wearcode.data.Phone
import dev.leynier.wearcode.repository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Result of the last action, shown inline. */
sealed interface Feedback {
    data object Sending : Feedback
    data class Done(val text: String, val undo: (suspend (EnvironmentClient) -> Unit)? = null) : Feedback
    data class Failed(val text: String) : Feedback
}

/** Runs a command against the environment and reports the outcome; commands are never auto-retried. */
class ActionRunner(
    private val context: Context,
    private val scope: CoroutineScope,
    private val environmentId: String,
    private val onFeedback: (Feedback?) -> Unit,
) {
    fun run(successText: String, undo: (suspend (EnvironmentClient) -> Unit)? = null, after: suspend () -> Unit = {}, action: suspend (EnvironmentClient) -> Unit) {
        scope.launch {
            onFeedback(Feedback.Sending)
            try {
                val client = context.repository.client(environmentId) ?: throw NotConnectedException()
                action(client)
                onFeedback(Feedback.Done(successText, undo))
                after()
            } catch (e: NotConnectedException) {
                onFeedback(Feedback.Failed(context.getString(R.string.not_connected)))
            } catch (e: Exception) {
                android.util.Log.w("WearCode", "action failed", e)
                val reason = (e as? RpcFailure)?.message ?: e.message ?: e::class.simpleName.orEmpty()
                onFeedback(Feedback.Failed(context.getString(R.string.action_failed, reason)))
            }
        }
    }
}

private fun TransformingLazyColumnScope.feedbackItem(feedback: Feedback?, runner: ActionRunner, key: String = "fb", onUndone: () -> Unit) {
    when (feedback) {
        null -> Unit
        Feedback.Sending -> item(key = key) { CircularProgressIndicator() }
        is Feedback.Failed -> item(key = key) { Text(feedback.text, color = ErrorColor, textAlign = TextAlign.Center) }
        is Feedback.Done -> {
            item(key = key) { Text(feedback.text, color = WorkingColor, textAlign = TextAlign.Center) }
            feedback.undo?.let { undo ->
                item(key = "$key-undo") {
                    val label = stringResource(R.string.undo)
                    FilledTonalButton(
                        onClick = { runner.run(label, after = { onUndone() }) { undo(it) } },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Centered(label) },
                    )
                }
            }
        }
    }
}

@Composable
private fun environment(environmentId: String): EnvironmentState? {
    val environments by LocalContext.current.repository.environments.collectAsStateWithLifecycle()
    return environments.firstOrNull { it.environmentId == environmentId }
}

private fun threadItem(env: EnvironmentState, threadId: String): ThreadItem? {
    val row = env.shell.threads[threadId] ?: return null
    val subagents = ThreadList.subagentRequests(env.shell.threads)[threadId].orEmpty()
    return ThreadItem(row, ThreadList.status(row, subagents), subagents)
}

@Composable
fun ThreadScreen(nav: NavHostController, environmentId: String, threadId: String) {
    val context = LocalContext.current
    val env = environment(environmentId)
    val item = env?.let { threadItem(it, threadId) }
    val scope = rememberCoroutineScope()
    var feedback by remember { mutableStateOf<Feedback?>(null) }
    val runner = remember(environmentId) { ActionRunner(context, scope, environmentId) { feedback = it } }

    if (env == null || item == null) return LoadingScreen(stringResource(R.string.loading_thread))

    // One bounded snapshot feeds both the request cards and the conversation; it is re-read when
    // the shell row changes, at most every few seconds, instead of keeping a thread stream open.
    val live = env.status == ConnectionStatus.Live
    val latestItem by rememberUpdatedState(item)
    var snapshot by remember { mutableStateOf<ThreadSnapshot?>(null) }
    var loadError by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(threadId, live) {
        if (!live) return@LaunchedEffect
        var fetchedFor: String? = null
        while (true) {
            val current = latestItem
            if (current.row.updatedAt != fetchedFor) {
                val client = context.repository.client(environmentId) ?: break
                try {
                    val own = client.threadSnapshot(threadId)
                    val children = current.subagentRequests.map { it.childThreadId }.distinct().flatMap { client.pendingRequests(it) }
                    snapshot = own.copy(requests = own.requests + children)
                    fetchedFor = current.row.updatedAt
                    loadError = null
                } catch (e: Exception) {
                    loadError = e.message
                }
            }
            delay(3_000)
        }
    }

    val requestIds = item.requests.map { it.second.id }
    val requests = snapshot?.requests?.filter { it.requestId in requestIds }
    var actionFeedback by remember { mutableStateOf<Feedback?>(null) }
    val actionRunner = remember(environmentId) { ActionRunner(context, scope, environmentId) { actionFeedback = it } }
    val expandedTools = remember { mutableStateListOf<String>() }
    val showAllTools = remember { DisplayPrefs.showAllToolCalls(context) }
    val questionProgress = remember { mutableMapOf<String, QuestionProgress>() }
    var shownBlocks by remember { mutableStateOf(PAGE_BLOCKS) }
    val now = Instant.now()
    val snoozed = item.row.snoozedUntil?.let { Snooze.parse(it) }?.takeIf { it.isAfter(now) }
    val working = ThreadList.isWorking(item)

    val sent = stringResource(R.string.sent)
    val archivedText = stringResource(R.string.archived)
    val openedText = stringResource(R.string.opened_on_phone)
    val phoneUnavailable = stringResource(R.string.phone_unavailable)

    // Older pages come over HTTP and are kept beside the re-read window (which only ever holds the newest turns).
    var older by remember { mutableStateOf(emptyList<TimelineEntry>()) }
    var olderCursor by remember { mutableStateOf<String?>(null) }
    var olderExhausted by remember { mutableStateOf(false) }
    var loadingOlder by remember { mutableStateOf(false) }
    val olderFailed = stringResource(R.string.action_failed, "%s")
    fun loadOlder() {
        val cursor = olderCursor ?: snapshot?.historyCursor ?: return
        loadingOlder = true
        scope.launch {
            try {
                val client = context.repository.client(environmentId) ?: throw NotConnectedException()
                val page = client.olderHistory(threadId, cursor)
                older = Timeline.merge(page.entries, older)
                olderCursor = page.nextCursor
                olderExhausted = !page.hasMore
                shownBlocks += PAGE_BLOCKS
            } catch (e: Exception) {
                actionFeedback = Feedback.Failed(olderFailed.format(e.message ?: e::class.simpleName.orEmpty()))
            } finally {
                loadingOlder = false
            }
        }
    }
    val timeline = snapshot?.timeline?.let { Timeline.merge(older, it) }
    val allBlocks = remember(timeline) { timeline?.let(Timeline::blocks).orEmpty() }
    val blocks = allBlocks.takeLast(shownBlocks)
    val resumable = ThreadList.resumableRunId(item)

    // Read like a chat: oldest at the top, newest and the reply/stop actions at the bottom.
    // It opens at the bottom, stays there while new entries arrive, and keeps its place when the
    // user scrolls up; the arrow brings them back.
    val state = rememberTransformingLazyColumnState()
    var opened by remember { mutableStateOf(false) }
    var stickToBottom by remember { mutableStateOf(true) }
    LaunchedEffect(state.isScrollInProgress) {
        if (!state.isScrollInProgress && opened) stickToBottom = !state.canScrollForward
    }
    val contentKey = Triple(blocks.lastOrNull()?.key, (blocks.lastOrNull() as? TimelineBlock.Message)?.entry?.let { (it as? TimelineEntry.AgentMessage)?.text?.length }, requests?.size)
    val hasOlder = allBlocks.size > blocks.size || (!olderExhausted && snapshot?.hasOlder == true && (olderCursor ?: snapshot?.historyCursor) != null)
    // Rows above the first request card, mirroring the list below, so a pending approval or
    // question opens at its start (its command or question) rather than at its last buttons.
    fun itemsBeforeRequests(): Int {
        var n = 3 + if (hasOlder) 1 else 0
        n += when {
            timeline.isNullOrEmpty() -> 1
            else -> blocks.sumOf { block ->
                when (block) {
                    is TimelineBlock.Message -> (block.entry as? TimelineEntry.AgentMessage)?.let { 1 + MarkdownCache.parse(it.text).size } ?: 1
                    is TimelineBlock.Tools -> 1 + if (showAllTools || block.key in expandedTools) block.entries.size else 0
                }
            }
        }
        n += when (val f = feedback) {
            null -> 0
            is Feedback.Done -> if (f.undo != null) 2 else 1
            else -> 1
        }
        return n
    }
    var anchoredToRequest by remember { mutableStateOf(false) }
    LaunchedEffect(contentKey, timeline != null) {
        if (timeline == null && live) return@LaunchedEffect
        val pending = requests?.isNotEmpty() == true
        // The list replaces the loading screen in this same frame: wait for its first layout.
        snapshotFlow { state.layoutInfo.totalItemsCount }.first { it > 0 }
        if (pending && !anchoredToRequest && (!opened || stickToBottom)) {
            state.scrollToItem(itemsBeforeRequests())
            anchoredToRequest = true
            opened = true
            stickToBottom = false
        } else if (!opened || stickToBottom) {
            val last = state.layoutInfo.totalItemsCount - 1
            // Scrolling to the last item leaves it mid-screen; the extra scroll stops at the real end.
            if (last >= 0) {
                state.scrollToItem(last)
                state.scrollBy(state.layoutInfo.viewportSize.height.toFloat())
            }
            opened = true
            stickToBottom = true
        }
    }

    if (timeline == null && loadError == null && live) {
        return LoadingScreen(stringResource(if (requestIds.isNotEmpty()) R.string.loading_request else R.string.loading_thread))
    }

    ScreenScaffold(scrollState = state) { padding ->
        // The actions end the list, so they sit low on the screen and leave room for the conversation.
        val listPadding = PaddingValues(
            start = padding.calculateStartPadding(LayoutDirection.Ltr),
            top = padding.calculateTopPadding(),
            end = padding.calculateEndPadding(LayoutDirection.Ltr),
            bottom = 14.dp,
        )
        Box(Modifier.fillMaxSize()) {
            TransformingLazyColumn(state = state, contentPadding = listPadding, modifier = Modifier.fillMaxSize()) {
                item(key = "title") { ListHeader { Text(item.row.title.ifBlank { "—" }, maxLines = 3, textAlign = TextAlign.Center) } }
                item(key = "status") {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        val label = when {
                            snoozed != null -> stringResource(R.string.snoozed_until, snoozed.atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("EEE HH:mm", currentLocale())))
                            item.row.isSettled -> stringResource(R.string.section_settled)
                            else -> statusText(item.status)
                        }
                        val color = if (snoozed != null || item.row.isSettled) Muted else statusColor(item.status)
                        StatusDot(color)
                        Text(label, color = color, style = MaterialTheme.typography.labelMedium)
                    }
                }
                // The machine (paired server) the thread runs on.
                item(key = "machine") {
                    Text(
                        stringResource(R.string.on_machine, env.label),
                        color = Muted,
                        style = MaterialTheme.typography.labelSmall,
                        maxLines = 1,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                val subagents = snapshot?.subagents.orEmpty()
                // A small pill, not a full-width button: it is a secondary control above the history.
                if (hasOlder) item(key = "older") {
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                        CompactButton(
                            onClick = {
                                if (allBlocks.size > blocks.size) shownBlocks += PAGE_BLOCKS
                                else loadOlder()
                            },
                            enabled = !loadingOlder,
                            colors = ButtonDefaults.filledTonalButtonColors(),
                            label = { Text(stringResource(if (loadingOlder) R.string.loading_older else R.string.load_older), maxLines = 1) },
                        )
                    }
                }
                when {
                    timeline.isNullOrEmpty() -> item.row.latestMessage?.takeIf { it.text.isNotBlank() }?.let { message ->
                        // Offline or before the snapshot: the shell's last message is all there is.
                        item(key = "conv-fallback") { AgentBubble(message.text, streaming = false) }
                    } ?: item(key = "conv-empty") { Text(stringResource(R.string.no_messages), color = Muted, style = MaterialTheme.typography.bodySmall) }
                    else -> for (block in blocks) when (block) {
                        is TimelineBlock.Message -> messageItems(block.entry, "t-${block.key}")
                        is TimelineBlock.Tools -> {
                            val open = showAllTools || block.key in expandedTools
                            item(key = "t-${block.key}") {
                                ToolsRow(block, open) { if (block.key in expandedTools) expandedTools.remove(block.key) else expandedTools.add(block.key) }
                            }
                            if (open) for (entry in block.entries) item(key = "t-${entry.id}") { TimelineRow(entry) }
                        }
                    }
                }

                // Pending approvals and questions are the newest thing in the thread, so they sit last.
                feedbackItem(feedback, runner) { feedback = null }
                if (requestIds.isNotEmpty()) {
                    when {
                        requests == null && loadError != null -> item(key = "rq-err") { Text(loadError.orEmpty(), color = ErrorColor, textAlign = TextAlign.Center) }
                        requests == null -> item(key = "rq-load") { Text(stringResource(R.string.loading_request), color = Muted) }
                        requests.isEmpty() -> item(key = "rq-done") { Text(stringResource(R.string.already_resolved), color = Muted) }
                        else -> for (request in requests) requestItems(
                            request,
                            isSubagent = request.threadId != threadId,
                            runner = runner,
                            sentText = sent,
                            afterAnswer = { delay(1_200); nav.popBackStack() },
                            nav = nav,
                            environmentId = environmentId,
                        ) { id -> questionProgress.getOrPut(id) { QuestionProgress() } }
                    }
                }

                feedbackItem(actionFeedback, actionRunner, key = "action-fb") { actionFeedback = null }
                // Breathing room between the last message and the controls.
                item(key = "actions-gap") { Spacer(Modifier.height(4.dp)) }
                item(key = "actions") {
                    // A compact Reply pill, centred, with stop (while working) or continue (after a stop or usage limit) beside it.
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically) {
                        // With the subagents pill in the row, Reply shrinks to its icon to keep one line.
                        val replyLabel = stringResource(R.string.reply)
                        CompactButton(
                            onClick = { nav.navigate(Routes.message(environmentId, threadId)) },
                            icon = { Icon(painterResource(R.drawable.ic_action_reply), contentDescription = if (subagents.isEmpty()) null else replyLabel, modifier = Modifier.size(16.dp)) },
                            label = if (subagents.isEmpty()) ({ Text(replyLabel, maxLines = 1) }) else null,
                        )
                        // Subagents: a small pill with their count beside the reply controls.
                        if (subagents.isNotEmpty()) {
                            val active = subagents.count { it.active }
                            CompactButton(
                                onClick = { nav.navigate(Routes.agents(environmentId, threadId)) },
                                colors = ButtonDefaults.filledTonalButtonColors(),
                                icon = {
                                    Icon(
                                        painterResource(R.drawable.ic_agents),
                                        contentDescription = pluralStringResource(R.plurals.subagents_count, subagents.size, subagents.size),
                                        tint = if (active > 0) WorkingColor else LocalContentColor.current,
                                        modifier = Modifier.size(16.dp),
                                    )
                                },
                                label = { Text(if (active > 0) "$active/${subagents.size}" else subagents.size.toString(), maxLines = 1) },
                            )
                        }
                        when {
                            working -> ActionIcon(R.drawable.ic_action_stop, R.string.stop, danger = true) {
                                Commands.stop(item.row, env.settings.threadStop)?.let { command -> actionRunner.run(sent) { it.dispatch(command) } }
                            }
                            resumable != null -> ActionIcon(R.drawable.ic_action_wake, R.string.continue_run) {
                                actionRunner.run(sent) { it.dispatch(Commands.continueRun(threadId, resumable)) }
                            }
                        }
                    }
                }
            }
            if (opened && state.canScrollForward) {
                FilledTonalIconButton(
                    onClick = {
                        stickToBottom = true
                        scope.launch {
                            state.animateScrollToItem((state.layoutInfo.totalItemsCount - 1).coerceAtLeast(0))
                            state.animateScrollBy(state.layoutInfo.viewportSize.height.toFloat())
                        }
                    },
                    modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 4.dp).size(30.dp).alpha(0.9f),
                ) {
                    Icon(painterResource(R.drawable.ic_arrow_down), contentDescription = stringResource(R.string.jump_to_latest), modifier = Modifier.size(18.dp))
                }
            }
        }
    }
}

/** Blocks (a message, or a run of tool calls) shown per "load earlier" step. */
private const val PAGE_BLOCKS = 12

@Composable
private fun ActionIcon(icon: Int, label: Int, enabled: Boolean = true, danger: Boolean = false, primary: Boolean = false, onClick: () -> Unit) {
    val content: @Composable () -> Unit = {
        Icon(
            painterResource(icon),
            contentDescription = stringResource(label),
            tint = if (danger && enabled) ErrorColor else LocalContentColor.current,
            modifier = Modifier.size(18.dp),
        )
    }
    // Sized to sit beside the compact Reply pill; the touch target is still enlarged to 48dp.
    if (primary) FilledIconButton(onClick = onClick, enabled = enabled, modifier = Modifier.size(36.dp)) { content() }
    else FilledTonalIconButton(onClick = onClick, enabled = enabled, modifier = Modifier.size(36.dp)) { content() }
}

/** T3 Code's "Hide all" tool calls: one row per run of tool calls, opened on tap. */
@Composable
private fun ToolsRow(block: TimelineBlock.Tools, open: Boolean, onToggle: () -> Unit) {
    val color = when {
        block.failedCount > 0 -> ErrorColor
        block.running -> WorkingColor
        else -> Muted
    }
    val parts = buildList {
        add(pluralStringResource(R.plurals.tool_calls, block.entries.size, block.entries.size))
        if (block.failedCount > 0) add(pluralStringResource(R.plurals.tool_calls_failed, block.failedCount, block.failedCount))
        if (block.running) add(stringResource(R.string.tool_calls_running))
    }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 8.dp).clip(RoundedCornerShape(14.dp)).clickable(onClick = onToggle)
            .background(CodeContainer).padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("⚙", color = color, style = MaterialTheme.typography.labelMedium)
        Spacer(Modifier.width(6.dp))
        Text(parts.joinToString(" · "), color = color, style = MaterialTheme.typography.bodySmall, maxLines = 1)
        Spacer(Modifier.width(6.dp))
        Text(if (open) "▾" else "▸", color = Muted, style = MaterialTheme.typography.labelMedium)
    }
}

@Composable
private fun DetailLabel(text: String) {
    Text(text.uppercase(), style = MaterialTheme.typography.labelSmall, color = Muted, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
}

@Composable
private fun TimelineRow(entry: TimelineEntry) {
    when (entry) {
        is TimelineEntry.UserMessage -> Column(
            Modifier.fillMaxWidth().padding(horizontal = 6.dp).background(UserBubble, RoundedCornerShape(16.dp)).padding(horizontal = 12.dp, vertical = 8.dp),
        ) {
            Text(stringResource(R.string.you), style = MaterialTheme.typography.labelSmall, color = Accent)
            MarkdownColumn(MarkdownCache.parse(entry.text))
        }
        is TimelineEntry.AgentMessage -> AgentBubble(entry.text, entry.streaming)
        is TimelineEntry.Activity -> Row(
            Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                when (entry.kind) {
                    ActivityKind.Command -> "$"
                    ActivityKind.FileChange -> "✎"
                    ActivityKind.Search -> "⌕"
                    ActivityKind.Web -> "◎"
                    ActivityKind.Todo -> "☑"
                    ActivityKind.Plan -> "▤"
                    ActivityKind.Tool -> "⚙"
                },
                color = if (entry.failed) ErrorColor else if (entry.running) WorkingColor else Muted,
                style = MaterialTheme.typography.labelMedium,
                modifier = Modifier.width(18.dp),
            )
            Text(
                entry.summary,
                fontFamily = if (entry.kind == ActivityKind.Command) FontFamily.Monospace else null,
                style = MaterialTheme.typography.bodySmall,
                color = if (entry.failed) ErrorColor else Muted,
                maxLines = 2,
            )
        }
    }
}

@Composable
private fun AgentBubble(text: String, streaming: Boolean) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 2.dp)) {
        AgentHeader(streaming)
        MarkdownColumn(MarkdownCache.parse(text))
    }
}

@Composable
private fun AgentHeader(streaming: Boolean) {
    Text(
        stringResource(R.string.agent) + if (streaming) " …" else "",
        style = MaterialTheme.typography.labelSmall,
        color = WorkingColor,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp).padding(top = 4.dp),
    )
}

/** An agent answer is one item per Markdown block; other entries are a single row. */
private fun TransformingLazyColumnScope.messageItems(entry: TimelineEntry, key: String) {
    if (entry is TimelineEntry.AgentMessage) {
        item(key = "$key-h") { AgentHeader(entry.streaming) }
        markdownItems(key, MarkdownCache.parse(entry.text))
    } else {
        item(key = key) { TimelineRow(entry) }
    }
}

private fun TransformingLazyColumnScope.requestItems(
    request: PendingRequest,
    isSubagent: Boolean,
    runner: ActionRunner,
    sentText: String,
    afterAnswer: suspend () -> Unit,
    nav: NavHostController,
    environmentId: String,
    progressFor: (String) -> QuestionProgress,
) {
    val key = request.requestId
    if (isSubagent) item(key = "sub-$key") { Text(stringResource(R.string.subagent_request), color = Muted) }
    when (request) {
        is PendingRequest.Approval -> {
            item(key = "kind-$key") { Text(approvalKindText(request.requestKind), color = Accent) }
            (request.prompt ?: request.reason)?.let { prompt ->
                item(key = "prompt-$key") {
                    val command = request.requestKind == "command"
                    val box = Modifier.fillMaxWidth().padding(horizontal = 6.dp).background(CodeContainer, RoundedCornerShape(12.dp)).padding(10.dp)
                    if (command) Text(prompt.take(600), textAlign = TextAlign.Start, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall, modifier = box)
                    else MarkdownColumn(MarkdownCache.parse(prompt), box)
                }
            }
            val options = request.options?.map { it.decision to (it.label to it.warning) }
                ?: Requests.DefaultApprovalDecisions.map { it to (null to null) }
            options.firstNotNullOfOrNull { it.second.second }?.let { warning ->
                item(key = "warn-$key") { Text(warning, color = ErrorColor) }
            }
            for ((decision, labels) in options) {
                item(key = "opt-$key-$decision") {
                    val label = labels.first ?: decisionText(decision)
                    val onClick = { runner.run(sentText, after = afterAnswer) { it.dispatch(Commands.respondApproval(request.threadId, request.requestId, decision)) } }
                    when {
                        decision == "decline" || decision == "cancel" ->
                            OutlinedButton(onClick = onClick, enabled = request.canRespond, modifier = Modifier.fillMaxWidth(), label = { Centered(label, color = ErrorColor) })
                        decision == "accept" ->
                            Button(onClick = onClick, enabled = request.canRespond, modifier = Modifier.fillMaxWidth(), label = { Centered(label) })
                        else ->
                            FilledTonalButton(onClick = onClick, enabled = request.canRespond, modifier = Modifier.fillMaxWidth(), label = { Centered(label) })
                    }
                }
            }
        }
        is PendingRequest.UserInput -> questionItems(request, progressFor(request.requestId), runner, sentText, afterAnswer, nav, environmentId)
        is PendingRequest.Other -> item(key = "other-$key") { Text(stringResource(R.string.request_other), color = Muted, textAlign = TextAlign.Center) }
    }
    // Some requests want a bigger screen (screenshots, long diffs); the request stays pending on the server.
    item(key = "phone-$key") { OpenOnPhonePill(environmentId, request.threadId) }
}

@Composable
private fun OpenOnPhonePill(environmentId: String, threadId: String) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var result by remember { mutableStateOf<Boolean?>(null) }
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        CompactButton(
            onClick = {
                scope.launch {
                    result = Phone.openThread(context, environmentId, threadId)
                    delay(3_000)
                    result = null
                }
            },
            colors = ButtonDefaults.filledTonalButtonColors(),
            icon = { Icon(painterResource(R.drawable.ic_action_phone), contentDescription = null, modifier = Modifier.size(16.dp)) },
            label = {
                Text(
                    stringResource(when (result) { true -> R.string.opened_on_phone; false -> R.string.phone_unavailable; null -> R.string.open_on_phone }),
                    color = if (result == false) ErrorColor else androidx.compose.ui.graphics.Color.Unspecified,
                    maxLines = 1,
                )
            },
        )
    }
}

/** Where the user is in a multi-question request; survives recomposition of the lazy list. */
class QuestionProgress {
    var index by mutableStateOf(0)
    val answers = mutableStateMapOf<String, List<String>>()
}

/** One question at a time, one list item per control (rotary-scrollable); answers are sent together, as the phone does. */
private fun TransformingLazyColumnScope.questionItems(
    request: PendingRequest.UserInput,
    progress: QuestionProgress,
    runner: ActionRunner,
    sentText: String,
    afterAnswer: suspend () -> Unit,
    nav: NavHostController,
    environmentId: String,
) {
    val questions = request.questions
    if (questions.isEmpty()) return
    val key = request.requestId
    val question = questions[progress.index.coerceIn(questions.indices)]

    fun submit() {
        val multi = questions.filter { it.multiSelect }.map { it.id }.toSet()
        runner.run(sentText, after = afterAnswer) { it.dispatch(Commands.answerQuestions(request.threadId, request.requestId, progress.answers.toMap(), multi)) }
    }
    fun answer(values: List<String>) {
        progress.answers[question.id] = values
        if (progress.index < questions.lastIndex) progress.index++ else submit()
    }

    if (questions.size > 1) item(key = "qn-$key-${progress.index}") {
        Text(stringResource(R.string.question_title, progress.index + 1, questions.size), color = Muted)
    }
    if (question.header.isNotBlank()) item(key = "qh-$key-${question.id}") { Text(question.header, color = Accent) }
    item(key = "qq-$key-${question.id}") { Text(question.question, textAlign = TextAlign.Center) }
    for (option in question.options) {
        item(key = "qo-$key-${question.id}-${option.answer}") {
            val selected = progress.answers[question.id].orEmpty()
            val isSelected = option.answer in selected
            Button(
                onClick = {
                    if (question.multiSelect) progress.answers[question.id] = if (isSelected) selected - option.answer else selected + option.answer
                    else answer(listOf(option.answer))
                },
                enabled = request.canRespond,
                modifier = Modifier.fillMaxWidth(),
                label = { Text((if (isSelected) "✓ " else "") + option.label, maxLines = 2) },
                secondaryLabel = option.description.takeIf { it.isNotBlank() && it != option.label }?.let { { Text(it, maxLines = 2) } },
            )
        }
    }
    if (question.multiSelect) item(key = "qm-$key-${question.id}") {
        val selected = progress.answers[question.id].orEmpty()
        FilledTonalButton(
            onClick = { answer(selected) },
            enabled = request.canRespond && (selected.isNotEmpty() || !question.required),
            modifier = Modifier.fillMaxWidth(),
            label = { Centered(stringResource(if (progress.index < questions.lastIndex) R.string.next else R.string.send)) },
        )
    }
    if (question.allowCustomAnswer || question.options.isEmpty()) item(key = "qv-$key-${question.id}") {
        // The question goes along as context, so the cleanup reads the answer against it.
        val entry = rememberTextEntry(nav, environmentId, "answer:$key:${question.id}", question.question, { VoiceRequest(VoiceMode.Answer, context = question.question) }) { answer(listOf(it)) }
        TextEntryRow(entry, enabled = request.canRespond) {
            FilledTonalButton(onClick = entry.system, enabled = request.canRespond, modifier = Modifier.weight(1f), label = { Centered(stringResource(R.string.dictate)) })
        }
    }
    item(key = "qd-$key") {
        OutlinedButton(
            onClick = { runner.run(sentText) { it.dispatch(Commands.dismissQuestion(request.threadId, request.requestId)) } },
            enabled = request.canRespond,
            modifier = Modifier.fillMaxWidth(),
            label = { Centered(stringResource(R.string.dismiss_question)) },
        )
    }
}

@Composable
fun MessageScreen(nav: NavHostController, environmentId: String, threadId: String) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var feedback by remember { mutableStateOf<Feedback?>(null) }
    val runner = remember(environmentId) { ActionRunner(context, scope, environmentId) { feedback = it } }
    val env = environment(environmentId)
    val row = env?.shell?.threads?.get(threadId)

    // The chip starts from the shell row at once; the thread's own snapshot then says whether a
    // provider handoff is possible and gives the exact current model.
    LaunchedEffect(threadId, row != null) {
        if (row == null) return@LaunchedEffect
        if (threadId !in Composer.drafts) {
            val base = ModelChoice.parse(row.modelSelection)
            val mode = row.runtimeMode ?: NewTask.DEFAULT_RUNTIME_MODE
            Composer.drafts[threadId] = ComposerSettings(base, mode, row.projectId, base = base, baseRuntimeMode = mode, canSwitchProvider = false)
        }
        val snapshot = runCatching { context.repository.client(environmentId)?.threadSnapshot(threadId, timelineLimit = 1) }.getOrNull() ?: return@LaunchedEffect
        val draft = Composer.drafts[threadId] ?: return@LaunchedEffect
        val base = snapshot.modelSelection ?: draft.base
        val untouched = draft.choice == draft.base
        Composer.drafts[threadId] = draft.copy(
            choice = if (untouched) base else draft.choice,
            base = base,
            baseRuntimeMode = snapshot.runtimeMode ?: draft.baseRuntimeMode,
            runtimeMode = if (draft.runtimeMode == draft.baseRuntimeMode) snapshot.runtimeMode ?: draft.runtimeMode else draft.runtimeMode,
            canSwitchProvider = snapshot.canSwitchProvider,
            canSteer = snapshot.canSteer,
        )
    }

    val sent = stringResource(R.string.sent)
    fun send(text: String) = runner.run(sent, after = { delay(1_000); nav.popBackStack() }) { sendReply(it, threadId, text) }
    val dictate = rememberTextInput(stringResource(R.string.reply)) { send(it) }
    val serverVoice = rememberServerVoice(environmentId)
    val quick = listOf(stringResource(R.string.quick_continue), stringResource(R.string.quick_yes), stringResource(R.string.quick_stop))

    ScreenList {
        item { ListHeader { Text(stringResource(R.string.reply)) } }
        feedbackItem(feedback, runner) { feedback = null }
        item(key = "chip") { ComposerChip(nav, environmentId, threadId) }
        // While the agent works, choose how the reply lands: steer it now, queue it, or restart the turn.
        val draft = Composer.drafts[threadId]
        if (row?.activeRunId != null && draft != null) item(key = "follow-up") {
            val choices = draft.followUpChoices
            FilledTonalButton(
                onClick = {
                    val next = choices[(choices.indexOf(draft.effectiveFollowUp) + 1).mod(choices.size)]
                    Composer.drafts[threadId] = draft.copy(followUp = next)
                },
                modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.follow_up_label), maxLines = 1) },
                secondaryLabel = { Text(followUpText(draft.effectiveFollowUp), color = Muted, maxLines = 1) },
            )
        }
        if (serverVoice) item(key = "voice") {
            Button(
                onClick = { nav.navigate(Routes.voice(environmentId, VoiceTarget.Reply(threadId))) },
                modifier = Modifier.fillMaxWidth(),
                icon = { Icon(painterResource(R.drawable.ic_mic), contentDescription = null, modifier = Modifier.size(20.dp)) },
                label = { Centered(stringResource(R.string.record_audio)) },
            )
        }
        item(key = "dictate") { FilledTonalButton(onClick = dictate, modifier = Modifier.fillMaxWidth(), label = { Centered(stringResource(R.string.dictate)) }) }
        for (text in quick) item(key = "q-$text") { OutlinedButton(onClick = { send(text) }, modifier = Modifier.fillMaxWidth(), label = { Text(text) }) }
    }
}

@Composable
fun SnoozeScreen(nav: NavHostController, environmentId: String, threadId: String) {
    val context = LocalContext.current
    val env = environment(environmentId)
    val scope = rememberCoroutineScope()
    var feedback by remember { mutableStateOf<Feedback?>(null) }
    val runner = remember(environmentId) { ActionRunner(context, scope, environmentId) { feedback = it } }
    val zone = ZoneId.systemDefault()
    val options = remember(env?.settings) { Snooze.options(env?.settings?.snoozePresets.orEmpty(), Instant.now(), zone) }

    ScreenList {
        item { ListHeader { Text(stringResource(R.string.snooze)) } }
        feedbackItem(feedback, runner) { feedback = null }
        item(key = "custom") {
            FilledTonalButton(
                onClick = { nav.navigate(Routes.customSnooze(environmentId, threadId)) },
                modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.snooze_custom)) },
            )
        }
        for ((preset, wakeAt) in options) {
            item {
                val doneText = stringResource(R.string.snoozed_until, wakeAt.format(DateTimeFormatter.ofPattern("EEE HH:mm", currentLocale())))
                Button(
                    onClick = {
                        runner.run(
                            doneText,
                            undo = { it.dispatch(Commands.unsnooze(threadId)) },
                            after = {
                                delay(5_000)
                                if (feedback is Feedback.Done) nav.popBackStack(Routes.HOME, inclusive = false)
                            },
                        ) { it.dispatch(Commands.snooze(threadId, wakeAt.toInstant())) }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(snoozeText(preset, wakeAt)) },
                )
            }
        }
    }
}

/** Long-press menu from the list: triage and manage a thread without opening it. */
@Composable
fun ThreadMenuScreen(nav: NavHostController, environmentId: String, threadId: String) {
    val context = LocalContext.current
    val env = environment(environmentId)
    val item = env?.let { threadItem(it, threadId) }
    val scope = rememberCoroutineScope()
    var feedback by remember { mutableStateOf<Feedback?>(null) }
    var confirming by remember { mutableStateOf<String?>(null) }
    val runner = remember(environmentId) { ActionRunner(context, scope, environmentId) { feedback = it } }
    val renameLabel = stringResource(R.string.menu_rename)
    val doneText = stringResource(R.string.moved_to_done)
    val settledText = stringResource(R.string.settled_done)
    val sent = stringResource(R.string.sent)
    val renamedText = stringResource(R.string.renamed)
    val regeneratingText = stringResource(R.string.title_regenerating)
    val archivedText = stringResource(R.string.archived)
    val deletedText = stringResource(R.string.deleted)
    val openedText = stringResource(R.string.opened_on_phone)
    val phoneUnavailable = stringResource(R.string.phone_unavailable)
    val rename = rememberTextEntry(nav, environmentId, "rename:$threadId", renameLabel, {
        VoiceRequest(VoiceMode.Title, env?.shell?.let { VoiceWords.of(it, it.threads[threadId]?.projectId) }.orEmpty())
    }) { title ->
        runner.run(renamedText) { it.dispatch(Commands.rename(threadId, title)) }
    }
    if (env == null || item == null) {
        // Archived or deleted from here: the row left the list.
        if (feedback == null) return LoadingScreen(stringResource(R.string.loading_thread))
        ScreenList { feedbackItem(feedback, runner) { feedback = null } }
        return
    }
    val snoozed = item.row.snoozedUntil?.let { Snooze.parse(it) }?.takeIf { it.isAfter(Instant.now()) }
    val working = ThreadList.isWorking(item)
    val backAfter: suspend () -> Unit = {
        delay(2_000)
        if (feedback is Feedback.Done) nav.popBackStack()
    }
    val homeAfter: suspend () -> Unit = {
        delay(1_500)
        nav.popBackStack(Routes.HOME, inclusive = false)
    }

    ScreenList {
        item(key = "title") { ListHeader { Text(item.row.title.ifBlank { "—" }, maxLines = 2, textAlign = TextAlign.Center) } }
        feedbackItem(feedback, runner) { feedback = null }

        val pending = confirming
        if (pending != null) {
            item(key = "confirm-q") {
                Text(stringResource(if (pending == "delete") R.string.confirm_delete else R.string.confirm_archive), textAlign = TextAlign.Center)
            }
            item(key = "confirm-yes") {
                Button(
                    onClick = {
                        confirming = null
                        if (pending == "delete") runner.run(deletedText, after = homeAfter) { it.dispatch(Commands.delete(threadId)) }
                        else runner.run(archivedText, undo = { it.dispatch(Commands.unarchive(threadId)) }, after = { delay(5_000); if (feedback is Feedback.Done) nav.popBackStack(Routes.HOME, inclusive = false) }) { it.dispatch(Commands.archive(threadId)) }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = ErrorColor, contentColor = androidx.compose.ui.graphics.Color.Black),
                    modifier = Modifier.fillMaxWidth(),
                    label = { Centered(stringResource(if (pending == "delete") R.string.delete else R.string.archive)) },
                )
            }
            item(key = "confirm-no") {
                OutlinedButton(onClick = { confirming = null }, modifier = Modifier.fillMaxWidth(), label = { Centered(stringResource(R.string.cancel)) })
            }
            return@ScreenList
        }

        // Labels and order of T3 Code desktop's thread menu (apps/web/src/components/threadActionMenu.logic.ts);
        // "Open on phone" is the watch's own and sits where the desktop has copy and project settings.
        item(key = "pin") {
            val pinned = item.row.pinnedAt != null
            MenuButton(R.drawable.ic_action_pin, stringResource(if (pinned) R.string.menu_unpin else R.string.menu_pin)) {
                runner.run(sent, after = backAfter) { it.dispatch(if (pinned) Commands.unpin(threadId) else Commands.pin(threadId)) }
            }
        }
        item(key = "settle") {
            if (item.row.isSettled) {
                MenuButton(R.drawable.ic_action_unsettle, stringResource(R.string.menu_unsettle)) {
                    runner.run(doneText, after = backAfter) { it.dispatch(Commands.unsettle(threadId)) }
                }
            } else {
                MenuButton(R.drawable.ic_action_settle, stringResource(R.string.menu_settle), enabled = !working && !item.status.needsUser) {
                    runner.run(settledText, undo = { it.dispatch(Commands.unsettle(threadId)) }, after = backAfter) { it.dispatch(Commands.settle(threadId)) }
                }
            }
        }
        item(key = "snooze") {
            if (snoozed != null) {
                MenuButton(R.drawable.ic_action_wake, stringResource(R.string.menu_wake)) {
                    runner.run(doneText, after = backAfter) { it.dispatch(Commands.unsnooze(threadId)) }
                }
            } else {
                MenuButton(R.drawable.ic_action_snooze, stringResource(R.string.menu_snooze), enabled = Snooze.canSnooze(item)) {
                    nav.navigate(Routes.snooze(environmentId, threadId)) { popUpTo(Routes.menu(environmentId, threadId)) { inclusive = true } }
                }
            }
        }
        item(key = "rename") {
            TextEntryRow(rename) { MenuButton(R.drawable.ic_action_rename, renameLabel, modifier = Modifier.weight(1f), onClick = rename.system) }
        }
        item(key = "regenerate") {
            val regenerating = item.row.titleRegenerating
            MenuButton(R.drawable.ic_action_regenerate, stringResource(if (regenerating) R.string.menu_regenerating else R.string.menu_regenerate), enabled = !regenerating) {
                runner.run(regeneratingText) { it.dispatch(Commands.regenerateTitle(threadId)) }
            }
        }
        item(key = "phone") {
            MenuButton(R.drawable.ic_action_phone, stringResource(R.string.open_on_phone)) {
                scope.launch {
                    val ok = Phone.openThread(context, environmentId, threadId)
                    feedback = if (ok) Feedback.Done(openedText) else Feedback.Failed(phoneUnavailable)
                    if (ok) backAfter()
                }
            }
        }
        item(key = "archive") { MenuButton(R.drawable.ic_action_archive, stringResource(R.string.menu_archive)) { confirming = "archive" } }
        item(key = "delete") { MenuButton(R.drawable.ic_action_delete, stringResource(R.string.menu_delete), danger = true) { confirming = "delete" } }
    }
}

@Composable
private fun MenuButton(icon: Int, label: String, modifier: Modifier = Modifier, enabled: Boolean = true, danger: Boolean = false, onClick: () -> Unit) {
    FilledTonalButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.fillMaxWidth(),
        icon = { Icon(painterResource(icon), contentDescription = null, tint = if (danger) ErrorColor else LocalContentColor.current, modifier = Modifier.size(20.dp)) },
        label = { Text(label, maxLines = 2, color = if (danger) ErrorColor else LocalContentColor.current) },
    )
}

@Composable
fun followUpText(mode: String): String = stringResource(
    when (mode) {
        "steer" -> R.string.follow_up_steer
        "restart" -> R.string.follow_up_restart
        else -> R.string.follow_up_queue
    },
)
