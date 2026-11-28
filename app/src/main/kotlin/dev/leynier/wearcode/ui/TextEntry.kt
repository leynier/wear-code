package dev.leynier.wearcode.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import androidx.wear.compose.material3.FilledIconButton
import androidx.wear.compose.material3.Icon
import dev.leynier.wearcode.R
import dev.leynier.wearcode.core.auth.VoiceRequest
import dev.leynier.wearcode.core.client.ConnectionStatus
import dev.leynier.wearcode.repository

/**
 * Hand-off between a text field and [VoiceScreen]: the field leaves what it wants recognised in
 * [requests] and finds the cleaned text in [results] when it comes back.
 */
object VoiceFields {
    val requests = mutableStateMapOf<String, VoiceRequest>()
    val results = mutableStateMapOf<String, String>()
}

/**
 * The two ways to fill a text field: [system] opens Wear's own input (dictation without the
 * server, keyboard, or the phone), [server] records for the server's transcription and cleanup.
 * [server] is null when the server is not live or has no speech setup.
 */
class TextEntry(val system: () -> Unit, val server: (() -> Unit)?)

/** True while this server is live and can transcribe; asked once per screen, cached by the client. */
@Composable
fun rememberServerVoice(environmentId: String?): Boolean {
    val context = LocalContext.current
    val environments by context.repository.environments.collectAsStateWithLifecycle()
    val live = environmentId != null && environments.firstOrNull { it.environmentId == environmentId }?.status == ConnectionStatus.Live
    var available by remember(environmentId) { mutableStateOf(false) }
    LaunchedEffect(environmentId, live) {
        if (live) available = runCatching { context.repository.client(environmentId!!)?.voiceDestination() }.getOrNull() != null
    }
    return live && available
}

/**
 * One text field. [key] names it across the trip to the voice screen; [request] is built when
 * recording starts, so it sees the current projects and context.
 */
@Composable
fun rememberTextEntry(
    nav: NavHostController,
    environmentId: String?,
    key: String,
    label: String,
    request: () -> VoiceRequest,
    onResult: (String) -> Unit,
): TextEntry {
    val callback = rememberUpdatedState(onResult)
    val build = rememberUpdatedState(request)
    val result = VoiceFields.results[key]
    LaunchedEffect(result) {
        if (result != null) {
            VoiceFields.results.remove(key)
            VoiceFields.requests.remove(key)
            callback.value(result)
        }
    }
    val system = rememberTextInput(label) { callback.value(it) }
    val server = if (rememberServerVoice(environmentId) && environmentId != null) {
        {
            VoiceFields.requests[key] = build.value()
            nav.navigate(Routes.voice(environmentId, VoiceTarget.Field(key)))
        }
    } else null
    return TextEntry(system, server)
}

/** The field's own control, with the server mic beside it when the server can transcribe. */
@Composable
fun TextEntryRow(entry: TextEntry, enabled: Boolean = true, content: @Composable RowScope.() -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        content()
        entry.server?.let { MicButton(it, enabled) }
    }
}

@Composable
fun MicButton(onClick: () -> Unit, enabled: Boolean = true) {
    FilledIconButton(onClick = onClick, enabled = enabled, modifier = Modifier.size(44.dp)) {
        Icon(painterResource(R.drawable.ic_mic), contentDescription = stringResource(R.string.record_audio), modifier = Modifier.size(22.dp))
    }
}
