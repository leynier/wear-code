package dev.leynier.wearcode.mobile

import android.content.ClipboardManager
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.google.android.gms.wearable.Node
import dev.leynier.wearcode.core.auth.PairingInput
import dev.leynier.wearcode.core.auth.PairingParseResult
import dev.leynier.wearcode.core.sync.PairResult
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val link by lazy { WatchLink(this) }
    private val sharedText = mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        sharedText.value = textFrom(intent)
        setContent {
            MaterialTheme(colorScheme = wearCodeColors(isSystemInDarkTheme())) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    PairScreen(link, sharedText.value) { sharedText.value = null }
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        link.start()
    }

    override fun onStop() {
        link.stop()
        super.onStop()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        sharedText.value = textFrom(intent)
    }

    private fun textFrom(intent: Intent?): String? =
        intent?.takeIf { it.action == Intent.ACTION_SEND }?.getStringExtra(Intent.EXTRA_TEXT)?.trim()
}

/** Wear Code's own palette (the watch app's): a deep violet dial, lilac actions, an amber accent. */
private val Accent = Color(0xFFFFB74D)
private val Success = Color(0xFF81C995)

private fun wearCodeColors(dark: Boolean): ColorScheme = if (dark) {
    darkColorScheme(
        primary = Color(0xFFD0BCFF), onPrimary = Color(0xFF381E72),
        secondary = Accent, onSecondary = Color(0xFF2B1700),
        background = Color(0xFF16131F), onBackground = Color(0xFFF3EFFA),
        surface = Color(0xFF16131F), onSurface = Color(0xFFF3EFFA),
        surfaceContainer = Color(0xFF211D2C), surfaceContainerHigh = Color(0xFF2A2536),
        onSurfaceVariant = Color(0xFFB7AFC6), outline = Color(0xFF3A3448), outlineVariant = Color(0xFF2E2A3A),
        error = Color(0xFFF28B82), errorContainer = Color(0xFF3B1A1A), onErrorContainer = Color(0xFFFCA5A5),
    )
} else {
    lightColorScheme(
        primary = Color(0xFF5B3FA0), onPrimary = Color.White,
        secondary = Color(0xFFB26A00), onSecondary = Color.White,
        background = Color(0xFFFBF8FF), onBackground = Color(0xFF1C1828),
        surface = Color(0xFFFBF8FF), onSurface = Color(0xFF1C1828),
        surfaceContainer = Color.White, surfaceContainerHigh = Color(0xFFF2EDFA),
        onSurfaceVariant = Color(0xFF5A5368), outline = Color(0xFFE2DBEE), outlineVariant = Color(0xFFE2DBEE),
        error = Color(0xFFDC2626), errorContainer = Color(0xFFFEF2F2), onErrorContainer = Color(0xFF991B1B),
    )
}

private sealed interface Status {
    data object Idle : Status
    data object Sending : Status
    data class Paired(val label: String) : Status
    data class Failed(val message: String) : Status
}

@Composable
private fun PairScreen(link: WatchLink, shared: String?, onSharedConsumed: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var watches by remember { mutableStateOf<Watches?>(null) }
    var selected by remember { mutableStateOf<String?>(null) }
    var address by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var manual by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<Status>(Status.Idle) }
    var scanning by remember { mutableStateOf(false) }
    val errors = PairErrors.from()
    val cameraDenied = stringResource(R.string.error_camera)
    val scannerFailed = stringResource(R.string.error_scanner)

    suspend fun refresh() {
        val found = link.watches()
        watches = found
        if (selected == null || found.withApp.none { it.id == selected }) selected = found.withApp.firstOrNull()?.id
    }

    fun send(linkText: String, codeText: String?) {
        val node = watches?.withApp?.firstOrNull { it.id == selected }
        if (node == null) {
            status = Status.Failed(errors.noWatch)
            return
        }
        when (PairingInput.parse(linkText, codeText)) {
            PairingParseResult.InvalidAddress -> { status = Status.Failed(errors.address); return }
            PairingParseResult.MissingCode -> { status = Status.Failed(errors.missingCode); manual = true; return }
            is PairingParseResult.Ok -> Unit
        }
        status = Status.Sending
        scope.launch {
            status = when (val result = runCatching { link.pair(node, linkText, codeText) }.getOrElse { null }) {
                null -> Status.Failed(errors.noAnswer)
                else -> if (result.ok) Status.Paired(result.label.orEmpty()) else Status.Failed(errors.of(result))
            }
        }
    }

    fun scan() {
        status = Status.Idle
        scanning = true
    }

    LaunchedEffect(Unit) { refresh() }
    LaunchedEffect(shared, watches) {
        if (shared != null && watches != null) {
            address = shared
            onSharedConsumed()
            send(shared, null)
        }
    }

    val ready = watches?.withApp?.any { it.id == selected } == true
    if (scanning) {
        QrScanner(
            onResult = { value ->
                scanning = false
                address = value
                code = ""
                send(value, null)
            },
            onCancel = { denied ->
                scanning = false
                if (denied) status = Status.Failed(cameraDenied)
            },
            onError = { error ->
                scanning = false
                status = Status.Failed(scannerFailed.format(error.message ?: error::class.simpleName.orEmpty()))
            },
        )
        return
    }
    Column(
        Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Header()

        Panel {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                IconBadge(R.drawable.ic_watch)
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.watch_title), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    val found = watches
                    when {
                        found == null -> Text(stringResource(R.string.watch_searching), style = MaterialTheme.typography.titleMedium)
                        found.withApp.isEmpty() && found.connected.isEmpty() -> Text(stringResource(R.string.watch_none), style = MaterialTheme.typography.titleMedium)
                        found.withApp.isEmpty() -> Text(stringResource(R.string.watch_no_app, found.connected.joinToString { it.displayName }), style = MaterialTheme.typography.titleMedium)
                        found.withApp.size == 1 -> Text(found.withApp.single().displayName, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        else -> Text(stringResource(R.string.watch_choose), style = MaterialTheme.typography.titleMedium)
                    }
                }
                StatusPill(watches)
            }
            val found = watches
            if (found != null && found.withApp.size > 1) {
                Spacer(Modifier.height(8.dp))
                found.withApp.forEach { node -> WatchRow(node, node.id == selected) { selected = node.id } }
            }
            if (found != null && !ready) {
                TextButton(onClick = { watches = null; scope.launch { refresh() } }) { Text(stringResource(R.string.refresh)) }
            }
        }

        Panel {
            Text(stringResource(R.string.pair_title), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(12.dp))
            Step(1, stringResource(R.string.step_open))
            Step(2, stringResource(R.string.step_create))
            Step(3, stringResource(R.string.step_scan))
            Spacer(Modifier.height(16.dp))
            Button(
                onClick = ::scan,
                enabled = status != Status.Sending,
                modifier = Modifier.fillMaxWidth().height(56.dp),
                shape = RoundedCornerShape(14.dp),
            ) {
                Icon(painterResource(R.drawable.ic_qr), contentDescription = null, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(10.dp))
                Text(stringResource(R.string.scan_qr), style = MaterialTheme.typography.titleMedium)
            }
            TextButton(onClick = { manual = !manual }, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                Text(stringResource(if (manual) R.string.hide_manual else R.string.or_manual))
            }
            AnimatedVisibility(manual) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = address,
                        onValueChange = { address = it },
                        label = { Text(stringResource(R.string.link_label)) },
                        supportingText = { Text(stringResource(R.string.link_hint)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = code,
                        onValueChange = { code = it },
                        label = { Text(stringResource(R.string.code_label)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                        keyboardActions = KeyboardActions(onSend = { if (address.isNotBlank()) send(address, code) }),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedButton(
                            onClick = {
                                val clip = context.getSystemService(ClipboardManager::class.java)?.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()
                                if (!clip.isNullOrBlank()) address = clip.trim()
                            },
                            shape = RoundedCornerShape(12.dp),
                        ) { Text(stringResource(R.string.paste)) }
                        Button(
                            onClick = { send(address, code) },
                            enabled = status != Status.Sending && address.isNotBlank(),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.weight(1f),
                        ) { Text(stringResource(R.string.send_to_watch)) }
                    }
                }
            }
        }

        ResultCard(status, onRetry = { status = Status.Idle; scan() })

        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(horizontal = 4.dp)) {
            Icon(painterResource(R.drawable.ic_lock), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(16.dp))
            Text(stringResource(R.string.security_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun Header() {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Box(
            Modifier.size(52.dp).clip(RoundedCornerShape(14.dp)).background(Color.Black),
            contentAlignment = Alignment.Center,
        ) {
            Image(painterResource(R.drawable.ic_launcher_foreground), contentDescription = null, modifier = Modifier.size(52.dp))
        }
        Column {
            Text(stringResource(R.string.app_name), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            Text(stringResource(R.string.tagline), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun Panel(content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(18.dp), content = content)
    }
}

@Composable
private fun IconBadge(icon: Int, tint: Color = MaterialTheme.colorScheme.onSurface) {
    Box(
        Modifier.size(44.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainerHigh),
        contentAlignment = Alignment.Center,
    ) {
        Icon(painterResource(icon), contentDescription = null, tint = tint, modifier = Modifier.size(22.dp))
    }
}

@Composable
private fun StatusPill(watches: Watches?) {
    val (text, color) = when {
        watches == null -> stringResource(R.string.pill_searching) to MaterialTheme.colorScheme.onSurfaceVariant
        watches.withApp.any { it.isNearby } -> stringResource(R.string.pill_ready) to Success
        watches.withApp.isNotEmpty() -> stringResource(R.string.pill_remote) to Accent
        else -> stringResource(R.string.pill_missing) to MaterialTheme.colorScheme.error
    }
    if (watches == null) {
        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
        return
    }
    Row(
        Modifier.clip(CircleShape).background(color.copy(alpha = 0.14f)).padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(Modifier.size(7.dp).clip(CircleShape).background(color))
        Text(text, style = MaterialTheme.typography.labelMedium, color = color)
    }
}

@Composable
private fun Step(number: Int, text: String) {
    Row(Modifier.padding(vertical = 5.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Top) {
        Box(
            Modifier.size(24.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainerHigh),
            contentAlignment = Alignment.Center,
        ) {
            Text(number.toString(), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
        }
        Text(text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 2.dp))
    }
}

@Composable
private fun ResultCard(status: Status, onRetry: () -> Unit) {
    when (status) {
        Status.Idle -> Unit
        Status.Sending -> Panel {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 3.dp)
                Column {
                    Text(stringResource(R.string.sending), style = MaterialTheme.typography.titleMedium)
                    Text(stringResource(R.string.sending_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        is Status.Paired -> Surface(
            shape = RoundedCornerShape(20.dp),
            color = Success.copy(alpha = 0.12f),
            border = BorderStroke(1.dp, Success.copy(alpha = 0.4f)),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(Modifier.padding(18.dp), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(painterResource(R.drawable.ic_check), contentDescription = null, tint = Success, modifier = Modifier.size(30.dp))
                Column {
                    Text(stringResource(R.string.paired_title, status.label), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text(stringResource(R.string.paired_hint), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        is Status.Failed -> Surface(
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.errorContainer,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.4f)),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(Modifier.padding(18.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(painterResource(R.drawable.ic_error), contentDescription = null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(28.dp))
                    Text(status.message, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onErrorContainer)
                }
                TextButton(onClick = onRetry, modifier = Modifier.align(Alignment.End), colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onErrorContainer)) {
                    Text(stringResource(R.string.retry))
                }
            }
        }
    }
}

@Composable
private fun WatchRow(node: Node, selected: Boolean, onSelect: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).selectable(selected = selected, onClick = onSelect).padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = onSelect)
        Text(node.displayName, style = MaterialTheme.typography.bodyLarge)
    }
}

private data class PairErrors(
    val noWatch: String,
    val address: String,
    val missingCode: String,
    val code: String,
    val scope: String,
    val incompatible: String,
    val network: String,
    val approval: String,
    val noAnswer: String,
    val localNetwork: String,
    val other: String,
) {
    fun of(result: PairResult): String = when (result.error) {
        "InvalidAddress", "WrongEnvironment" -> address
        "MissingCode" -> missingCode
        "InvalidCredential" -> code
        "InvalidScope" -> scope
        "Incompatible" -> incompatible
        "Network" -> result.message?.let { "$network\n$it" } ?: network
        "ApprovalPending" -> approval
        "LocalNetworkPermission" -> localNetwork
        else -> other.format(result.message ?: result.error.orEmpty())
    }

    companion object {
        @Composable
        fun from() = PairErrors(
            noWatch = stringResource(R.string.error_no_watch),
            address = stringResource(R.string.error_address),
            missingCode = stringResource(R.string.error_missing_code),
            code = stringResource(R.string.error_code),
            scope = stringResource(R.string.error_scope),
            incompatible = stringResource(R.string.error_incompatible),
            network = stringResource(R.string.error_network),
            approval = stringResource(R.string.error_approval),
            noAnswer = stringResource(R.string.error_no_answer),
            localNetwork = stringResource(R.string.error_local_network),
            other = stringResource(R.string.error_other),
        )
    }
}
