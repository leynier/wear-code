package dev.leynier.wearcode.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.CircularProgressIndicator
import androidx.wear.compose.material3.EdgeButton
import androidx.wear.compose.material3.FilledTonalButton
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.ListHeader
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.OutlinedButton
import androidx.wear.compose.material3.SwitchButton
import androidx.wear.compose.material3.Text
import dev.leynier.wearcode.R
import dev.leynier.wearcode.core.auth.Voice
import dev.leynier.wearcode.core.auth.VoiceDestination
import dev.leynier.wearcode.core.auth.VoiceMode
import dev.leynier.wearcode.core.auth.VoiceRequest
import dev.leynier.wearcode.core.domain.VoiceWords
import dev.leynier.wearcode.core.client.EnvironmentClient
import dev.leynier.wearcode.core.client.EnvironmentState
import dev.leynier.wearcode.core.client.NotConnectedException
import dev.leynier.wearcode.core.domain.Commands
import dev.leynier.wearcode.core.domain.ModelCatalog
import dev.leynier.wearcode.core.domain.ModelChoice
import dev.leynier.wearcode.core.domain.NewTask
import dev.leynier.wearcode.core.domain.OptionDescriptor
import dev.leynier.wearcode.core.domain.ProviderOption
import dev.leynier.wearcode.repository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

/**
 * What the next message (a reply or a new task) runs with. [base] is what the thread already
 * has, so sending only changes what the user changed.
 */
data class ComposerSettings(
    val choice: ModelChoice?,
    val runtimeMode: String,
    val projectId: String?,
    val base: ModelChoice? = null,
    val baseRuntimeMode: String? = null,
    /** False keeps the picker to the thread's own provider instance (no handoff possible now). */
    val canSwitchProvider: Boolean = true,
    /** How a reply meets a running turn: `steer`, `queue` or `restart`; null picks the default. */
    val followUp: String? = null,
    val canSteer: Boolean = false,
) {
    /** The phone's default: steer when the provider can, else queue. */
    val effectiveFollowUp: String get() = followUp?.takeIf { canSteer || it == "queue" } ?: if (canSteer) "steer" else "queue"
    val followUpChoices: List<String> get() = if (canSteer) listOf("steer", "queue", "restart") else listOf("queue")
}

object Composer {
    val drafts = mutableStateMapOf<String, ComposerSettings>()
    fun newTaskKey(projectId: String) = "new:$projectId"
}

@Composable
private fun environmentState(environmentId: String): EnvironmentState? {
    val environments by LocalContext.current.repository.environments.collectAsStateWithLifecycle()
    return environments.firstOrNull { it.environmentId == environmentId }
}

private fun providersFor(env: EnvironmentState, draft: ComposerSettings): List<ProviderOption> =
    ModelCatalog.providers(env.settings.catalog, draft.projectId?.takeIf { it != SCRATCH_PROJECT })

/** Chip shown above the composer: model, reasoning and access. Tapping opens [ModelSettingsScreen]. */
@Composable
fun ComposerChip(nav: NavHostController, environmentId: String, key: String) {
    val env = environmentState(environmentId) ?: return
    val draft = Composer.drafts[key] ?: return
    val providers = remember(env.settings.catalog, draft.projectId) { providersFor(env, draft) }
    FilledTonalButton(
        onClick = { nav.navigate(Routes.modelSettings(environmentId, key)) },
        modifier = Modifier.fillMaxWidth(),
        label = { Text(ModelCatalog.label(draft.choice, providers), maxLines = 2) },
        secondaryLabel = { Text(modeText(draft.runtimeMode), color = Muted, maxLines = 1) },
    )
}

@Composable
fun ModelSettingsScreen(nav: NavHostController, environmentId: String, key: String) {
    val env = environmentState(environmentId)
    val draft = Composer.drafts[key]
    if (env == null || draft == null) return LoadingScreen(stringResource(R.string.loading_models))
    val providers = remember(env.settings.catalog, draft.projectId) { providersFor(env, draft) }
    val resolved = ModelCatalog.resolve(draft.choice, providers)
    val provider = resolved?.first?.takeIf { it.instanceId == draft.choice?.instanceId }
    val model = resolved?.second?.takeIf { provider != null && it.slug == draft.choice?.model }
    val modes = provider?.supportedRuntimeModes?.filter { it in NewTask.RuntimeModes }?.takeIf { it.isNotEmpty() } ?: NewTask.RuntimeModes

    ScreenList(edgeButton = { EdgeButton(onClick = { nav.popBackStack() }) { Text(stringResource(R.string.done)) } }) {
        item { ListHeader { Text(stringResource(R.string.model)) } }
        item {
            Button(
                onClick = { nav.navigate(Routes.models(environmentId, key)) },
                modifier = Modifier.fillMaxWidth(),
                label = { Text(model?.name ?: draft.choice?.model ?: stringResource(R.string.choose_model), maxLines = 2) },
                secondaryLabel = { Text(provider?.displayName ?: draft.choice?.instanceId.orEmpty(), maxLines = 1) },
            )
        }
        val choice = draft.choice
        if (model != null && choice != null) for (descriptor in model.descriptors) item(key = "opt-${descriptor.id}") {
            when (descriptor) {
                is OptionDescriptor.Select -> {
                    val value = ModelCatalog.value(choice, descriptor)?.content
                    FilledTonalButton(
                        onClick = { nav.navigate(Routes.option(environmentId, key, descriptor.id)) },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text(descriptor.label, maxLines = 1) },
                        secondaryLabel = { Text(descriptor.choices.firstOrNull { it.id == value }?.label ?: value.orEmpty(), color = Muted, maxLines = 1) },
                    )
                }
                is OptionDescriptor.Toggle -> {
                    val on = ModelCatalog.value(choice, descriptor)?.booleanOrNull == true
                    SwitchButton(
                        checked = on,
                        onCheckedChange = { checked ->
                            Composer.drafts[key] = draft.copy(choice = ModelCatalog.withOption(choice, model, descriptor.id, JsonPrimitive(checked)))
                        },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text(descriptor.label, maxLines = 2) },
                    )
                }
            }
        }
        item {
            FilledTonalButton(
                onClick = { Composer.drafts[key] = draft.copy(runtimeMode = modes[(modes.indexOf(draft.runtimeMode) + 1).mod(modes.size)]) },
                modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.access), maxLines = 1) },
                secondaryLabel = { Text(modeText(draft.runtimeMode), color = Muted, maxLines = 1) },
            )
        }
        if (!draft.canSwitchProvider) item {
            Text(stringResource(R.string.provider_locked), color = Muted, textAlign = TextAlign.Center, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
fun ModelListScreen(nav: NavHostController, environmentId: String, key: String) {
    val env = environmentState(environmentId)
    val draft = Composer.drafts[key]
    if (env == null || draft == null) return LoadingScreen(stringResource(R.string.loading_models))
    val all = remember(env.settings.catalog, draft.projectId) { providersFor(env, draft) }
    val providers = if (draft.canSwitchProvider) all else all.filter { it.instanceId == (draft.base ?: draft.choice)?.instanceId }
    ScreenList {
        item { ListHeader { Text(stringResource(R.string.choose_model)) } }
        if (providers.isEmpty()) item { Text(stringResource(R.string.no_models), color = Muted, textAlign = TextAlign.Center) }
        for (provider in providers) {
            item(key = "p-${provider.instanceId}") {
                Text(provider.displayName.uppercase(), style = MaterialTheme.typography.labelSmall, color = Muted, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(top = 6.dp))
            }
            for (model in provider.models) item(key = "m-${provider.instanceId}-${model.slug}") {
                val current = draft.choice?.instanceId == provider.instanceId && draft.choice.model == model.slug
                val pick = {
                    // Keep the options when re-picking the same model; a new model starts from its defaults.
                    if (!current) {
                        val modes = provider.supportedRuntimeModes
                        val mode = if (modes != null && modes.isNotEmpty() && draft.runtimeMode !in modes) modes.first() else draft.runtimeMode
                        Composer.drafts[key] = draft.copy(choice = ModelCatalog.pick(provider, model), runtimeMode = mode)
                    }
                    nav.popBackStack()
                    Unit
                }
                if (current) Button(onClick = pick, modifier = Modifier.fillMaxWidth(), label = { Text("✓ " + model.name, maxLines = 2) })
                else FilledTonalButton(onClick = pick, modifier = Modifier.fillMaxWidth(), label = { Text(model.name, maxLines = 2) })
            }
        }
    }
}

@Composable
fun OptionChoiceScreen(nav: NavHostController, environmentId: String, key: String, optionId: String) {
    val env = environmentState(environmentId)
    val draft = Composer.drafts[key]
    val choice = draft?.choice
    val providers = remember(env?.settings?.catalog, draft?.projectId) { if (env != null && draft != null) providersFor(env, draft) else emptyList() }
    val model = choice?.let { c -> providers.firstOrNull { it.instanceId == c.instanceId }?.model(c.model) }
    val descriptor = model?.descriptors?.firstOrNull { it.id == optionId } as? OptionDescriptor.Select
    if (draft == null || choice == null || descriptor == null) return LoadingScreen(stringResource(R.string.loading_models))
    val value = ModelCatalog.value(choice, descriptor)?.content
    ScreenList {
        item { ListHeader { Text(descriptor.label) } }
        for (option in descriptor.choices) item(key = option.id) {
            val onClick = {
                Composer.drafts[key] = draft.copy(choice = ModelCatalog.withOption(choice, model, descriptor.id, JsonPrimitive(option.id)))
                nav.popBackStack()
                Unit
            }
            if (option.id == value) Button(onClick = onClick, modifier = Modifier.fillMaxWidth(), label = { Text("✓ " + option.label) })
            else FilledTonalButton(onClick = onClick, modifier = Modifier.fillMaxWidth(), label = { Text(option.label) })
        }
    }
}

/**
 * Sends a reply with the composer's settings: the model or provider change and the access mode
 * go first as their own commands, as the phone does, then the message.
 */
suspend fun sendReply(client: EnvironmentClient, threadId: String, text: String) {
    val draft = Composer.drafts[threadId]
    val providers = ModelCatalog.providers(client.state.value.settings.catalog)
    val choice = draft?.choice?.takeIf { it != draft.base }
    if (choice != null) {
        val model = providers.firstOrNull { it.instanceId == choice.instanceId }?.model(choice.model)
        val selection = ModelCatalog.forSend(choice, model).toJson()
        val switching = draft.base != null && draft.base.instanceId != choice.instanceId
        client.dispatch(if (switching) Commands.switchProvider(threadId, selection) else Commands.setModelSelection(threadId, selection))
    }
    if (draft != null && draft.baseRuntimeMode != null && draft.runtimeMode != draft.baseRuntimeMode) {
        client.dispatch(Commands.setRuntimeMode(threadId, draft.runtimeMode))
    }
    // Only a running turn needs a choice; an idle thread just starts.
    val running = client.state.value.shell.threads[threadId]?.activeRunId != null
    client.dispatch(Commands.sendMessage(threadId, text, mode = if (running && draft != null) draft.effectiveFollowUp else if (running) "queue" else "auto"))
    Composer.drafts.remove(threadId)
}

/** Where a recording goes: a reply sent to a thread, or text handed back to a field ([VoiceFields]). */
sealed interface VoiceTarget {
    data class Reply(val threadId: String) : VoiceTarget
    data class Field(val key: String) : VoiceTarget

    fun encode() = when (this) {
        is Reply -> "reply:$threadId"
        is Field -> "field:$key"
    }

    companion object {
        fun decode(value: String): VoiceTarget = if (value.startsWith("reply:")) Reply(value.removePrefix("reply:")) else Field(value.removePrefix("field:"))
    }
}

private sealed interface VoiceStep {
    data object Checking : VoiceStep
    data object NoPermission : VoiceStep
    data object Unavailable : VoiceStep
    data object Recording : VoiceStep
    data object Transcribing : VoiceStep
    data object CleaningUp : VoiceStep
    data class Review(val text: String) : VoiceStep
    data class Failed(val reason: String) : VoiceStep
}

/** Records on the watch, then T3 Code transcribes (its local model or a cloud key) and tidies the text. */
@Composable
fun VoiceScreen(nav: NavHostController, environmentId: String, target: VoiceTarget) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var step by remember { mutableStateOf<VoiceStep>(VoiceStep.Checking) }
    var destination by remember { mutableStateOf<VoiceDestination?>(null) }
    val recorder = remember { PcmRecorder() }
    var seconds by remember { mutableIntStateOf(0) }
    var attempt by remember { mutableIntStateOf(0) }
    var feedback by remember { mutableStateOf<Feedback?>(null) }
    val runner = remember(environmentId) { ActionRunner(context, scope, environmentId) { feedback = it } }
    val sent = stringResource(R.string.sent)
    val emptyText = stringResource(R.string.voice_empty)
    DisposableEffect(Unit) { onDispose { recorder.cancel() } }
    val granted = { ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) attempt++ else step = VoiceStep.NoPermission
    }

    LaunchedEffect(attempt) {
        if (!granted()) {
            permission.launch(Manifest.permission.RECORD_AUDIO)
            return@LaunchedEffect
        }
        val client = context.repository.client(environmentId)
        val found = destination ?: runCatching { client?.voiceDestination() }.getOrNull()
        if (found == null) {
            step = VoiceStep.Unavailable
            return@LaunchedEffect
        }
        destination = found
        seconds = 0
        step = VoiceStep.Recording
        recorder.start(scope)
        while (isActive && step == VoiceStep.Recording && recorder.recording) {
            delay(1_000)
            seconds++
        }
    }

    /** What this recording is for; a reply knows its own words, a field left its request behind. */
    fun request(): VoiceRequest = when (target) {
        is VoiceTarget.Field -> VoiceFields.requests[target.key] ?: VoiceRequest(VoiceMode.Reply)
        is VoiceTarget.Reply -> {
            val shell = context.repository.environments.value.firstOrNull { it.environmentId == environmentId }?.shell
            VoiceRequest(VoiceMode.Reply, shell?.let { VoiceWords.of(it, it.threads[target.threadId]?.projectId) }.orEmpty())
        }
    }

    fun stopAndTranscribe() {
        val target0 = destination ?: return
        step = VoiceStep.Transcribing
        scope.launch {
            val pcm = recorder.stop()
            try {
                val client = context.repository.client(environmentId) ?: throw NotConnectedException()
                step = VoiceStep.Transcribing
                val request = request()
                val raw = client.transcribe(target0, pcm, request).trim()
                if (raw.isEmpty()) {
                    step = VoiceStep.Failed(emptyText)
                    return@launch
                }
                step = VoiceStep.CleaningUp
                step = VoiceStep.Review(Voice.finish(client.cleanupTranscript(raw, request), request.mode))
            } catch (e: Exception) {
                step = VoiceStep.Failed(e.message ?: e::class.simpleName.orEmpty())
            }
        }
    }

    when (step) {
        VoiceStep.Checking -> return LoadingScreen(stringResource(R.string.loading_voice))
        VoiceStep.Transcribing -> return LoadingScreen(stringResource(R.string.transcribing))
        VoiceStep.CleaningUp -> return LoadingScreen(stringResource(R.string.cleaning_up))
        else -> Unit
    }
    ScreenList {
        item { ListHeader { Text(stringResource(R.string.record_audio)) } }
        when (val current = step) {
            VoiceStep.Checking, VoiceStep.Transcribing, VoiceStep.CleaningUp -> Unit
            VoiceStep.NoPermission -> {
                item { Text(stringResource(R.string.mic_denied), textAlign = TextAlign.Center) }
                item { FilledTonalButton(onClick = { attempt++ }, modifier = Modifier.fillMaxWidth(), label = { Centered(stringResource(R.string.retry)) }) }
            }
            VoiceStep.Unavailable -> item { Text(stringResource(R.string.voice_unavailable), textAlign = TextAlign.Center, style = MaterialTheme.typography.bodySmall) }
            VoiceStep.Recording -> {
                item { Text("%d:%02d".format(seconds / 60, seconds % 60), style = MaterialTheme.typography.displaySmall, color = ErrorColor) }
                item {
                    Button(
                        onClick = { stopAndTranscribe() },
                        modifier = Modifier.fillMaxWidth(),
                        icon = { Icon(painterResource(R.drawable.ic_action_stop), contentDescription = null, modifier = Modifier.size(20.dp)) },
                        label = { Centered(stringResource(R.string.stop_recording)) },
                    )
                }
            }
            is VoiceStep.Review -> {
                item { Text(current.text, textAlign = TextAlign.Start, style = MaterialTheme.typography.bodySmall, modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp)) }
                feedbackItemPublic(feedback)
                item {
                    Button(
                        onClick = {
                            when (target) {
                                is VoiceTarget.Reply -> runner.run(sent, after = { delay(800); nav.popBackStack(Routes.thread(environmentId, target.threadId), inclusive = false) }) {
                                    sendReply(it, target.threadId, current.text)
                                }
                                is VoiceTarget.Field -> {
                                    VoiceFields.results[target.key] = current.text
                                    nav.popBackStack()
                                }
                            }
                        },
                        enabled = feedback != Feedback.Sending,
                        modifier = Modifier.fillMaxWidth(),
                        label = { Centered(stringResource(if (target is VoiceTarget.Reply) R.string.send else R.string.use_text)) },
                    )
                }
                item { OutlinedButton(onClick = { attempt++ }, modifier = Modifier.fillMaxWidth(), label = { Centered(stringResource(R.string.record_again)) }) }
            }
            is VoiceStep.Failed -> {
                item { Text(stringResource(R.string.voice_failed, current.reason), color = ErrorColor, textAlign = TextAlign.Center) }
                item { FilledTonalButton(onClick = { attempt++ }, modifier = Modifier.fillMaxWidth(), label = { Centered(stringResource(R.string.record_again)) }) }
            }
        }
    }
}

private fun androidx.wear.compose.foundation.lazy.TransformingLazyColumnScope.feedbackItemPublic(feedback: Feedback?) {
    when (feedback) {
        Feedback.Sending -> item(key = "fb") { CircularProgressIndicator() }
        is Feedback.Failed -> item(key = "fb") { Text(feedback.text, color = ErrorColor, textAlign = TextAlign.Center) }
        is Feedback.Done -> item(key = "fb") { Text(feedback.text, color = WorkingColor, textAlign = TextAlign.Center) }
        null -> Unit
    }
}

/** 16 kHz mono 16-bit PCM straight from the mic: the format the server's speech routes take. */
class PcmRecorder {
    @Volatile var recording = false
        private set
    private var record: AudioRecord? = null
    private val chunks = ArrayList<ShortArray>()
    private var job: kotlinx.coroutines.Job? = null

    @SuppressLint("MissingPermission")
    fun start(scope: kotlinx.coroutines.CoroutineScope) {
        if (recording) return
        synchronized(chunks) { chunks.clear() }
        val rate = dev.leynier.wearcode.core.auth.Voice.SAMPLE_RATE
        val min = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val audio = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, rate))
        record = audio
        audio.startRecording()
        recording = true
        val limit = rate * dev.leynier.wearcode.core.auth.Voice.MAX_SECONDS
        job = scope.launch(Dispatchers.IO) {
            // The loop owns the mic: it releases it however recording ends (stop, limit, or the screen closing).
            try {
                val buffer = ShortArray(rate / 10)
                var total = 0
                while (recording && isActive && total < limit) {
                    val read = audio.read(buffer, 0, buffer.size)
                    if (read > 0) {
                        synchronized(chunks) { chunks += buffer.copyOf(read) }
                        total += read
                    }
                }
            } finally {
                recording = false
                runCatching { audio.stop() }
                audio.release()
            }
        }
    }

    fun cancel() {
        recording = false
    }

    /** Waits for the reading loop to end before releasing the mic, so no read hits a released recorder. */
    suspend fun stop(): ShortArray {
        recording = false
        job?.join()
        job = null
        record = null
        return synchronized(chunks) {
            val out = ShortArray(chunks.sumOf { it.size })
            var at = 0
            for (chunk in chunks) {
                chunk.copyInto(out, at)
                at += chunk.size
            }
            out
        }
    }
}
