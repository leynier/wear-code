package dev.leynier.wearcode.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.pluralStringResource
import androidx.wear.compose.material3.CompactButton
import dev.leynier.wearcode.core.domain.Snooze
import dev.leynier.wearcode.core.domain.ThreadSection
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.wear.compose.material3.ButtonDefaults
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.IconButton
import androidx.wear.compose.material3.MaterialTheme
import dev.leynier.wearcode.core.domain.ThreadItem
import dev.leynier.wearcode.core.domain.ThreadStatus
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.wear.compose.foundation.pager.HorizontalPager
import androidx.wear.compose.foundation.pager.rememberPagerState
import androidx.wear.compose.material3.HorizontalPagerScaffold
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.CircularProgressIndicator
import androidx.wear.compose.material3.EdgeButton
import androidx.wear.compose.material3.FilledTonalButton
import androidx.wear.compose.material3.ListHeader
import androidx.wear.compose.material3.OutlinedButton
import androidx.wear.compose.material3.Text
import dev.leynier.wearcode.R
import dev.leynier.wearcode.core.auth.AuthException
import dev.leynier.wearcode.core.auth.AuthFailure
import dev.leynier.wearcode.core.auth.PairingInput
import dev.leynier.wearcode.core.auth.PairingParseResult
import dev.leynier.wearcode.core.auth.Routes as NetRoutes
import dev.leynier.wearcode.core.client.ConnectionStatus
import dev.leynier.wearcode.core.client.EnvironmentState
import dev.leynier.wearcode.core.domain.ThreadList
import dev.leynier.wearcode.repository
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.Instant

@Composable
fun HomeScreen(nav: NavHostController) {
    val repo = LocalContext.current.repository
    val ready by repo.ready.collectAsStateWithLifecycle()
    val environments by repo.environments.collectAsStateWithLifecycle()
    var now by remember { mutableStateOf(Instant.now()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(60_000)
            now = Instant.now()
        }
    }

    if (!ready) {
        ScreenList { item { CircularProgressIndicator() } }
        return
    }
    if (environments.isEmpty()) {
        ScreenList(edgeButton = { EdgeButton(onClick = { nav.navigate(Routes.add()) }) { Text(stringResource(R.string.add_server)) } }) {
            item { ListHeader { Text(stringResource(R.string.welcome_title)) } }
            item { Text(stringResource(R.string.welcome_body), textAlign = TextAlign.Center) }
            item { Text(stringResource(R.string.pair_from_phone), color = Muted, textAlign = TextAlign.Center) }
        }
        return
    }

    // Pages swipe sideways like the desktop shelves: Active (pinned first, then everything else that is
    // neither working nor shelved), Working, Snoozed and Settled. Empty pages are left out.
    val sectioned = environments.map { env -> env to ThreadList.sections(env.shell, now) }
    val pages = buildList {
        add(HomePage.Active)
        if (sectioned.any { it.second[ThreadSection.Working].isNotEmpty() }) add(HomePage.Working)
        if (sectioned.any { it.second[ThreadSection.Snoozed].isNotEmpty() }) add(HomePage.Snoozed)
        if (sectioned.any { it.second[ThreadSection.Settled].isNotEmpty() || it.second.olderSettledCount > 0 }) add(HomePage.Settled)
    }
    val pagerState = rememberPagerState(pageCount = { pages.size })
    HorizontalPagerScaffold(pagerState = pagerState) {
        HorizontalPager(state = pagerState) { index ->
            HomePageList(nav, pages.getOrElse(index) { HomePage.Active }, pages, environments, sectioned, now)
        }
    }
}

enum class HomePage(val sections: List<ThreadSection>) {
    Active(listOf(ThreadSection.Pinned, ThreadSection.Done)),
    Working(listOf(ThreadSection.Working)),
    Snoozed(listOf(ThreadSection.Snoozed)),
    Settled(listOf(ThreadSection.Settled)),
}

@Composable
private fun HomePageList(
    nav: NavHostController,
    page: HomePage,
    pages: List<HomePage>,
    environments: List<EnvironmentState>,
    sectioned: List<Pair<EnvironmentState, dev.leynier.wearcode.core.domain.SectionedThreads>>,
    now: Instant,
) {
    val shown = remember { mutableStateMapOf<String, Int>() }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var loadingOlder by remember { mutableStateOf(false) }
    fun loadOlder(environmentId: String) {
        if (loadingOlder) return
        loadingOlder = true
        scope.launch {
            runCatching { context.repository.client(environmentId)?.loadOlderSettled() }
            loadingOlder = false
        }
    }
    // The shell leaves older settled threads out; the Settled page reads them in, a page at a time.
    if (page == HomePage.Settled) {
        val pending = sectioned.filter { (env, s) -> s.olderSettledCount > 0 && env.shell.olderSettledAfterId == null && env.status == ConnectionStatus.Live }
            .map { it.first.environmentId }
        LaunchedEffect(pending) { pending.forEach { loadOlder(it) } }
    }
    ScreenList(
        edgeButton = { EdgeButton(onClick = { nav.navigate(Routes.NEW_TASK) }) { Text(stringResource(R.string.new_task)) } },
        // The first page jumps back to the top when data arrives or a thread starts waiting for the user.
        scrollToTopKey = if (page == HomePage.Active) sectioned.map { (env, sections) ->
            env.shell.hasSnapshot to sections[ThreadSection.Done].filter { it.status.needsAttention }.map { it.id }
        } else null,
    ) {
        // The page title is the header: connection dot, shelf name and count, arrows to the sides, settings.
        val count = sectioned.sumOf { (_, s) -> page.sections.sumOf { s[it].size } + if (page == HomePage.Settled) s.olderSettledCount else 0 }
        item(key = "page-title") { PageTitle(page, count, pages, connectionColor(environments)) { nav.navigate(Routes.SERVERS) } }
        for ((env, sections) in sectioned) {
            val rows = page.sections.flatMap { section -> sections[section].map { section to it } }
            val older = if (page == HomePage.Settled) sections.olderSettledCount else 0
            if (page == HomePage.Active || rows.isNotEmpty() || older > 0) {
                item(key = "h-${env.environmentId}") { EnvironmentHeader(env, showName = environments.size > 1, onClick = { nav.navigate(Routes.SERVERS) }) }
            }
            if (rows.isEmpty() && page == HomePage.Active) {
                item(key = "e-${env.environmentId}") {
                    Text(
                        stringResource(if (env.shell.hasSnapshot) R.string.no_threads else R.string.waiting_for_data),
                        color = Muted,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
                    )
                }
                continue
            }
            val limit = shown[env.environmentId] ?: PAGE
            val visible = rows.take(limit)
            items(visible.size, key = { "${env.environmentId}/${visible[it].second.id}" }) { index ->
                val (section, item) = visible[index]
                ThreadRowButton(
                    item,
                    section,
                    onLongClick = { nav.navigate(Routes.menu(env.environmentId, item.id)) },
                ) { nav.navigate(Routes.thread(env.environmentId, item.id)) }
            }
            // One "more" control: rows already here first, then the next page from the server.
            val hidden = rows.size - limit
            if (hidden > 0 || older > 0) {
                item(key = "m-${env.environmentId}") {
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                        CompactButton(
                            onClick = {
                                shown[env.environmentId] = limit + PAGE
                                if (hidden < PAGE && older > 0) loadOlder(env.environmentId)
                            },
                            enabled = !loadingOlder,
                            colors = ButtonDefaults.filledTonalButtonColors(),
                            label = {
                                Text(
                                    if (loadingOlder) stringResource(R.string.loading_older)
                                    else stringResource(R.string.show_more, if (hidden > 0) minOf(PAGE, hidden) else minOf(PAGE, older)),
                                )
                            },
                        )
                    }
                }
            }
        }
    }
}

private const val PAGE = 15

/**
 * The home header: the shelf's name between arrows that point at the neighbouring pages, with the
 * connection dot and settings at the sides. The pager's dots at the bottom give the position.
 */
@Composable
private fun PageTitle(page: HomePage, count: Int, pages: List<HomePage>, connection: Color, onSettings: () -> Unit) {
    val index = pages.indexOf(page)
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
            StatusDot(connection)
            Spacer(Modifier.width(8.dp))
            Text("‹", color = if (index > 0) Accent else Color.Transparent, style = MaterialTheme.typography.titleSmall)
            Spacer(Modifier.width(6.dp))
            Text(pageText(page), style = MaterialTheme.typography.titleSmall, maxLines = 1)
            Spacer(Modifier.width(5.dp))
            Text(count.toString(), style = MaterialTheme.typography.labelMedium, color = Muted)
            Spacer(Modifier.width(6.dp))
            Text("›", color = if (index < pages.lastIndex) Accent else Color.Transparent, style = MaterialTheme.typography.titleSmall)
            IconButton(onClick = onSettings, modifier = Modifier.size(32.dp)) {
                Icon(painterResource(R.drawable.ic_settings), contentDescription = stringResource(R.string.settings), modifier = Modifier.size(18.dp))
            }
        }
    }
}

private fun connectionColor(environments: List<EnvironmentState>): Color = when {
    environments.any { it.status == ConnectionStatus.Live } -> WorkingColor
    environments.all { it.status == ConnectionStatus.Connecting || it.status == ConnectionStatus.Stopped } -> Muted
    else -> ErrorColor
}

@Composable
private fun pageText(page: HomePage): String = if (page == HomePage.Active) stringResource(R.string.section_done) else sectionText(page.sections.last())

@Composable
private fun sectionText(section: ThreadSection): String = stringResource(
    when (section) {
        ThreadSection.Pinned -> R.string.section_pinned
        ThreadSection.Working -> R.string.section_working
        ThreadSection.Done -> R.string.section_done
        ThreadSection.Snoozed -> R.string.section_snoozed
        ThreadSection.Settled -> R.string.section_settled
    },
)

/** Urgent rows carry an amber tint, active ones the tonal surface, done and shelved ones stay quiet. */
@Composable
private fun ThreadRowButton(item: ThreadItem, section: ThreadSection, onLongClick: () -> Unit, onClick: () -> Unit) {
    val longLabel = stringResource(R.string.thread_actions)
    val wake = item.row.snoozedUntil?.takeIf { section == ThreadSection.Snoozed }?.let { Snooze.parse(it) }
    val secondary = wake?.let { stringResource(R.string.snoozed_until, it.atZone(java.time.ZoneId.systemDefault()).format(java.time.format.DateTimeFormatter.ofPattern("EEE HH:mm", currentLocale()))) }
        ?: statusText(item.status)
    val title: @Composable RowScope.() -> Unit = { Text(item.row.title.ifBlank { "—" }, maxLines = 2) }
    val status: @Composable RowScope.() -> Unit = { Text(secondary, maxLines = 1, color = if (wake != null) Muted else statusColor(item.status)) }
    val icon: @Composable BoxScope.() -> Unit = { StatusDot(if (wake != null) Muted else statusColor(item.status)) }
    val urgent = item.status.needsAttention && section != ThreadSection.Snoozed && section != ThreadSection.Settled
    when {
        urgent -> Button(
            onClick = onClick,
            onLongClick = onLongClick,
            onLongClickLabel = longLabel,
            modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.buttonColors(containerColor = UrgentContainer, contentColor = Color.White),
            icon = icon,
            secondaryLabel = status,
            label = title,
        )
        section == ThreadSection.Pinned || section == ThreadSection.Working -> FilledTonalButton(onClick = onClick, onLongClick = onLongClick, onLongClickLabel = longLabel, modifier = Modifier.fillMaxWidth(), icon = icon, secondaryLabel = status, label = title)
        else -> OutlinedButton(onClick = onClick, onLongClick = onLongClick, onLongClickLabel = longLabel, modifier = Modifier.fillMaxWidth(), icon = icon, secondaryLabel = status, label = title)
    }
}


@Composable
private fun EnvironmentHeader(env: EnvironmentState, showName: Boolean, onClick: () -> Unit) {
    val live = env.status == ConnectionStatus.Live
    if (!showName && live) return
    val connection = connectionText(env.status)
    val age = env.lastLiveAtMs?.takeIf { !live && env.status != ConnectionStatus.Connecting }?.let { relativeTime(it) }
    val label = listOfNotNull(env.label.takeIf { showName }, connection.takeIf { !live }, age).joinToString(" · ")
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            if (showName) StatusDot(if (live) WorkingColor else if (env.status == ConnectionStatus.Connecting) Muted else ErrorColor)
            Text(label, maxLines = 1, style = MaterialTheme.typography.labelMedium, color = if (live) Color.White else Muted)
        }
        if (env.status == ConnectionStatus.AuthExpired || env.status == ConnectionStatus.Incompatible) {
            Spacer(Modifier.height(4.dp))
            FilledTonalButton(onClick = onClick, modifier = Modifier.fillMaxWidth(), label = { Centered(stringResource(R.string.pair_again)) })
        }
    }
}

@Composable
fun ServersScreen(nav: NavHostController) {
    val repo = LocalContext.current.repository
    val environments by repo.environments.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    ScreenList(edgeButton = { EdgeButton(onClick = { nav.navigate(Routes.add()) }) { Text(stringResource(R.string.add_server)) } }) {
        item { ListHeader { Text(stringResource(R.string.settings)) } }
        item { SectionLabelText(stringResource(R.string.servers)) }
        for (env in environments) {
            item(key = "t-${env.environmentId}") {
                val age = env.lastLiveAtMs?.takeIf { env.status != ConnectionStatus.Live }?.let { " · " + stringResource(R.string.data_age, relativeTime(it)) }.orEmpty()
                val live = env.status == ConnectionStatus.Live
                val via = env.routeUrl?.takeIf { live }?.let { url ->
                    " · " + when {
                        NetRoutes.isConnect(url) -> "T3 Connect"
                        NetRoutes.isPrivate(url) -> stringResource(R.string.route_local)
                        else -> NetRoutes.host(url).orEmpty()
                    }
                }.orEmpty()
                FilledTonalButton(
                    onClick = { repo.retry(env.environmentId) },
                    modifier = Modifier.fillMaxWidth(),
                    icon = { StatusDot(if (live) WorkingColor else if (env.status == ConnectionStatus.Connecting) Muted else ErrorColor) },
                    secondaryLabel = { Text(connectionText(env.status) + via + age, maxLines = 2, color = Muted) },
                    label = { Text(env.label, maxLines = 2) },
                )
            }
            item(key = "p-${env.environmentId}") {
                OutlinedButton(onClick = { nav.navigate(Routes.add(env.environmentId)) }, modifier = Modifier.fillMaxWidth(), label = { Centered(stringResource(R.string.pair_again)) })
            }
            item(key = "d-${env.environmentId}") {
                OutlinedButton(
                    onClick = { scope.launch { repo.remove(env.environmentId) } },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Centered(stringResource(R.string.remove_server), color = ErrorColor) },
                )
            }
        }
        item { Text(stringResource(R.string.remove_server_note), color = Muted, textAlign = TextAlign.Center, style = MaterialTheme.typography.bodySmall) }
        item { SectionLabelText(stringResource(R.string.display)) }
        item {
            val context = LocalContext.current
            var showAll by remember { mutableStateOf(DisplayPrefs.showAllToolCalls(context)) }
            FilledTonalButton(
                onClick = {
                    showAll = !showAll
                    DisplayPrefs.setShowAllToolCalls(context, showAll)
                },
                modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.tool_calls_setting)) },
                secondaryLabel = { Text(stringResource(if (showAll) R.string.tool_calls_show_all else R.string.tool_calls_hide_all), color = Muted) },
            )
        }
        item {
            val context = LocalContext.current
            var size by remember { mutableStateOf(DisplayPrefs.messageSize(context)) }
            FilledTonalButton(
                onClick = {
                    size = MessageSize.entries[(size.ordinal + 1) % MessageSize.entries.size]
                    DisplayPrefs.setMessageSize(context, size)
                },
                modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.message_text_size)) },
                secondaryLabel = {
                    Text(
                        stringResource(
                            when (size) {
                                MessageSize.Small -> R.string.size_small
                                MessageSize.Medium -> R.string.size_medium
                                MessageSize.Large -> R.string.size_large
                            },
                        ),
                        color = Muted,
                    )
                },
            )
        }
        item { SectionLabelText(stringResource(R.string.pair_title_watch)) }
        item { Text(stringResource(R.string.pair_from_phone), textAlign = TextAlign.Center, style = MaterialTheme.typography.bodySmall) }
        item {
            val context = LocalContext.current
            val version = remember { runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull().orEmpty() }
            Text("${stringResource(R.string.app_name)} $version", color = Muted, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(top = 8.dp))
        }
    }
}

@Composable
private fun SectionLabelText(text: String) {
    Text(text.uppercase(), style = MaterialTheme.typography.labelSmall, color = Muted, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(top = 6.dp))
}

@Composable
fun AddServerScreen(nav: NavHostController, environmentId: String?) {
    val repo = LocalContext.current.repository
    val existing = environmentId?.let { repo.client(it)?.session }
    var address by remember { mutableStateOf(existing?.baseUrl.orEmpty()) }
    var code by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val addressLabel = stringResource(R.string.server_address_hint)
    val codeLabel = stringResource(R.string.pairing_code)
    val editAddress = rememberTextInput(addressLabel) { address = it }
    val editCode = rememberTextInput(codeLabel) { code = it }
    val messages = PairMessages(
        missingCode = stringResource(R.string.pair_error_missing_code),
        address = stringResource(R.string.pair_error_address),
        code = stringResource(R.string.pair_error_code),
        scope = stringResource(R.string.pair_error_scope),
        incompatible = stringResource(R.string.pair_error_incompatible),
        network = stringResource(R.string.pair_error_network),
        approval = stringResource(R.string.pair_error_approval),
        wrongEnvironment = stringResource(R.string.pair_error_wrong_environment),
        other = stringResource(R.string.pair_error_other),
    )

    ScreenList(
        edgeButton = {
            EdgeButton(
                onClick = {
                    if (busy) return@EdgeButton
                    when (val parsed = PairingInput.parse(address, code.ifBlank { null })) {
                        PairingParseResult.InvalidAddress -> error = messages.address
                        PairingParseResult.MissingCode -> error = messages.missingCode
                        is PairingParseResult.Ok -> {
                            busy = true
                            error = null
                            scope.launch {
                                try {
                                    repo.pair(parsed.target, environmentId)
                                    nav.popBackStack(Routes.HOME, inclusive = false)
                                } catch (e: AuthException) {
                                    error = messages.of(e)
                                } catch (e: Exception) {
                                    error = messages.other.format(e.message ?: e::class.simpleName)
                                } finally {
                                    busy = false
                                }
                            }
                        }
                    }
                },
            ) { Text(stringResource(if (busy) R.string.pairing else R.string.pair)) }
        },
    ) {
        item { ListHeader { Text(stringResource(R.string.add_server)) } }
        item { Text(stringResource(R.string.pair_from_phone), color = Muted, textAlign = TextAlign.Center) }
        item {
            Button(
                onClick = editAddress,
                modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.server_address)) },
                secondaryLabel = { Text(address.ifBlank { stringResource(R.string.not_set) }, maxLines = 2) },
            )
        }
        item {
            Button(
                onClick = editCode,
                modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.pairing_code)) },
                secondaryLabel = { Text(code.ifBlank { stringResource(R.string.not_set) }, maxLines = 1) },
            )
        }
        if (busy) item { CircularProgressIndicator() }
        error?.let { message -> item { Text(message, color = ErrorColor, textAlign = TextAlign.Center) } }
    }
}

private data class PairMessages(
    val missingCode: String,
    val address: String,
    val code: String,
    val scope: String,
    val incompatible: String,
    val network: String,
    val approval: String,
    val wrongEnvironment: String,
    val other: String,
) {
    fun of(e: AuthException): String = when (e.failure) {
        AuthFailure.InvalidCredential -> code
        AuthFailure.InvalidScope -> scope
        AuthFailure.ApprovalPending -> approval
        AuthFailure.Incompatible -> incompatible
        AuthFailure.WrongEnvironment -> wrongEnvironment
        AuthFailure.Network -> network
        AuthFailure.Server -> other.format(e.message)
    }
}
