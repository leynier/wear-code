package dev.leynier.wearcode.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.CircularProgressIndicator
import androidx.wear.compose.material3.DatePicker
import androidx.wear.compose.material3.FilledTonalButton
import androidx.wear.compose.material3.FilledTonalIconButton
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.ListHeader
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.Text
import androidx.wear.compose.material3.TimePicker
import dev.leynier.wearcode.R
import dev.leynier.wearcode.core.domain.Commands
import dev.leynier.wearcode.core.domain.SubagentInfo
import dev.leynier.wearcode.data.Phone
import dev.leynier.wearcode.repository
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * A tapped link: open it on the phone, or in a browser installed on the watch. Wear OS answers a
 * plain https view with its own redirect to the phone, so browsers are found by the APP_BROWSER
 * category and the link is sent to each by package.
 */
@Composable
fun LinkScreen(nav: NavHostController, url: String) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var feedback by remember { mutableStateOf<Feedback?>(null) }
    val browsers = remember {
        val pm = context.packageManager
        pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_BROWSER), 0)
            .map { it.activityInfo.packageName to it.loadLabel(pm).toString() }
            .filter { (pkg, _) -> pkg != "com.google.android.wearable.app" && pkg != context.packageName }
            .distinctBy { it.first }
    }
    val opened = stringResource(R.string.opened_on_phone)
    val unreachable = stringResource(R.string.phone_unavailable)

    ScreenList {
        item { ListHeader { Text(stringResource(R.string.open_link)) } }
        item {
            Text(
                url.removePrefix("https://").removePrefix("http://"),
                style = MaterialTheme.typography.bodySmall,
                color = Muted,
                maxLines = 3,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
            )
        }
        item {
            Button(
                onClick = {
                    scope.launch {
                        feedback = Feedback.Sending
                        feedback = if (Phone.openUrl(context, url)) Feedback.Done(opened) else Feedback.Failed(unreachable)
                        if (feedback is Feedback.Done) {
                            delay(900)
                            nav.popBackStack()
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth(),
                icon = { Icon(painterResource(R.drawable.ic_action_phone), contentDescription = null, modifier = Modifier.size(18.dp)) },
                label = { Centered(stringResource(R.string.open_on_phone)) },
            )
        }
        for ((pkg, name) in browsers) item(key = pkg) {
            FilledTonalButton(
                onClick = {
                    val view = Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE)
                        .setPackage(pkg).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    runCatching { context.startActivity(view) }
                    nav.popBackStack()
                },
                modifier = Modifier.fillMaxWidth(),
                label = { Centered(stringResource(R.string.open_in_browser, name)) },
            )
        }
        if (browsers.isEmpty()) item {
            Text(stringResource(R.string.no_watch_browser), style = MaterialTheme.typography.bodySmall, color = Muted, textAlign = TextAlign.Center)
        }
        when (val current = feedback) {
            Feedback.Sending -> item { CircularProgressIndicator() }
            is Feedback.Done -> item { Text(current.text, color = WorkingColor, textAlign = TextAlign.Center) }
            is Feedback.Failed -> item { Text(current.text, color = ErrorColor, textAlign = TextAlign.Center) }
            null -> Unit
        }
    }
}

/** A thread's subagents with their state; active ones can be stopped one by one, like the phone's agents sheet. */
@Composable
fun SubagentsScreen(nav: NavHostController, environmentId: String, threadId: String) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var agents by remember { mutableStateOf<List<SubagentInfo>?>(null) }
    var feedback by remember { mutableStateOf<Feedback?>(null) }
    val runner = remember(environmentId) { ActionRunner(context, scope, environmentId) { feedback = it } }
    val sent = stringResource(R.string.sent)
    LaunchedEffect(threadId) {
        while (true) {
            agents = runCatching { context.repository.client(environmentId)?.threadSnapshot(threadId, timelineLimit = 1)?.subagents }.getOrNull() ?: agents
            delay(3_000)
        }
    }

    if (agents == null) return LoadingScreen(stringResource(R.string.loading_subagents))
    ScreenList {
        item { ListHeader { Text(stringResource(R.string.subagents)) } }
        when (val list = agents) {
            null -> Unit
            else -> {
                if (list.isEmpty()) item { Text(stringResource(R.string.no_subagents), color = Muted, textAlign = TextAlign.Center) }
                for (agent in list.sortedByDescending { it.active }) item(key = agent.id) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        FilledTonalButton(
                            onClick = { agent.childThreadId?.let { nav.navigate(Routes.thread(environmentId, it)) } },
                            enabled = agent.childThreadId != null,
                            modifier = Modifier.weight(1f),
                            icon = { StatusDot(if (agent.active) WorkingColor else if (agent.status == "failed") ErrorColor else Muted) },
                            label = { Text(agent.title, maxLines = 2) },
                            secondaryLabel = { Text(subagentStatusText(agent.status), color = Muted, maxLines = 1) },
                        )
                        val stop = agent.stop
                        if (stop != null) {
                            FilledTonalIconButton(
                                onClick = {
                                    runner.run(sent) { client ->
                                        when (stop) {
                                            SubagentInfo.StopTarget.ProviderNative -> client.dispatch(Commands.stopSubagent(threadId, agent.runId!!, agent.id))
                                            // The parent ends the task (older servers refuse that), then the child thread stops, as the phone does.
                                            SubagentInfo.StopTarget.AppOwnedChild -> {
                                                agent.runId?.let { run -> runCatching { client.dispatch(Commands.stopSubagent(threadId, run, agent.id)) } }
                                                val childId = agent.childThreadId!!
                                                val child = client.state.value.shell.threads[childId]
                                                val command = child?.let { Commands.stop(it, client.state.value.settings.threadStop) } ?: Commands.stopThread(childId)
                                                client.dispatch(command)
                                            }
                                        }
                                    }
                                },
                                modifier = Modifier.size(36.dp),
                            ) {
                                Icon(painterResource(R.drawable.ic_action_stop), contentDescription = stringResource(R.string.stop), tint = ErrorColor, modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
            }
        }
        when (val current = feedback) {
            Feedback.Sending -> item { CircularProgressIndicator() }
            is Feedback.Done -> item { Text(current.text, color = WorkingColor, textAlign = TextAlign.Center) }
            is Feedback.Failed -> item { Text(current.text, color = ErrorColor, textAlign = TextAlign.Center) }
            null -> Unit
        }
    }
}

@Composable
private fun subagentStatusText(status: String): String = stringResource(
    when (status) {
        "pending", "running" -> R.string.status_working
        "waiting" -> R.string.status_waiting
        "failed" -> R.string.status_failed
        "cancelled", "interrupted" -> R.string.subagent_stopped
        else -> R.string.status_ready
    },
)

/** Snooze until a chosen day and time: the date first, then the time, with Wear's own pickers. */
@Composable
fun CustomSnoozeScreen(nav: NavHostController, environmentId: String, threadId: String) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var date by remember { mutableStateOf<LocalDate?>(null) }
    var feedback by remember { mutableStateOf<Feedback?>(null) }
    val runner = remember(environmentId) { ActionRunner(context, scope, environmentId) { feedback = it } }
    val zone = ZoneId.systemDefault()
    val today = LocalDate.now(zone)
    val pattern = DateTimeFormatter.ofPattern("EEE d MMM HH:mm", currentLocale())
    val snoozedText = stringResource(R.string.snoozed_until, "%s")

    when (val picked = date) {
        null -> DatePicker(
            initialDate = today,
            onDatePicked = { date = it },
            minValidDate = today,
            maxValidDate = today.plusYears(1),
        )
        else -> if (feedback == null) {
            val initial = if (picked == today) LocalTime.now(zone).plusHours(1).withMinute(0) else LocalTime.of(9, 0)
            TimePicker(
                initialTime = initial,
                onTimePicked = { time ->
                    val wakeAt = picked.atTime(time).atZone(zone)
                    runner.run(
                        snoozedText.format(wakeAt.format(pattern)),
                        undo = { it.dispatch(Commands.unsnooze(threadId)) },
                        after = {
                            delay(1_500)
                            nav.popBackStack(Routes.HOME, inclusive = false)
                        },
                    ) { it.dispatch(Commands.snooze(threadId, wakeAt.toInstant())) }
                },
            )
        } else {
            ScreenList {
                when (val current = feedback) {
                    Feedback.Sending -> item { CircularProgressIndicator() }
                    is Feedback.Done -> item { Text(current.text, color = WorkingColor, textAlign = TextAlign.Center) }
                    is Feedback.Failed -> item { Text(current.text, color = ErrorColor, textAlign = TextAlign.Center) }
                    null -> Unit
                }
            }
        }
    }
}
