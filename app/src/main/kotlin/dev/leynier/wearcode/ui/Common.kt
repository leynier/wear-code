package dev.leynier.wearcode.ui

import android.app.RemoteInput
import android.text.format.DateUtils
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.wear.input.RemoteInputIntentHelper
import dev.leynier.wearcode.R
import dev.leynier.wearcode.core.client.ConnectionStatus
import dev.leynier.wearcode.core.domain.SnoozePreset
import dev.leynier.wearcode.core.domain.ThreadStatus
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

val Accent = Color(0xFFFFB74D)
val WorkingColor = Color(0xFF81C995)
val ErrorColor = Color(0xFFF28B82)
val Muted = Color(0xFFB0B0B0)
val UrgentContainer = Color(0xFF3D2A0E)
val CodeContainer = Color(0xFF1E1E22)
val UserBubble = Color(0xFF1B2433)

@Composable
fun statusText(status: ThreadStatus): String = stringResource(
    when (status) {
        ThreadStatus.Approval -> R.string.status_approval
        ThreadStatus.Input -> R.string.status_input
        ThreadStatus.GuestRequest -> R.string.status_guest
        ThreadStatus.BlockedOnThread -> R.string.status_blocked
        ThreadStatus.Working -> R.string.status_working
        ThreadStatus.Waiting -> R.string.status_waiting
        ThreadStatus.Limited -> R.string.status_limited
        ThreadStatus.Failed -> R.string.status_failed
        ThreadStatus.Ready -> R.string.status_ready
    },
)

fun statusColor(status: ThreadStatus): Color = when {
    status.needsAttention -> Accent
    status == ThreadStatus.Working || status == ThreadStatus.BlockedOnThread -> WorkingColor
    status == ThreadStatus.Failed || status == ThreadStatus.Limited -> ErrorColor
    else -> Muted
}

@Composable
fun StatusDot(color: Color) {
    Box(Modifier.size(10.dp).background(color, CircleShape))
}

@Composable
fun connectionText(status: ConnectionStatus): String = stringResource(
    when (status) {
        ConnectionStatus.Live -> R.string.conn_live
        ConnectionStatus.Connecting -> R.string.conn_connecting
        ConnectionStatus.Offline -> R.string.conn_offline
        ConnectionStatus.AuthExpired -> R.string.conn_auth
        ConnectionStatus.Incompatible -> R.string.conn_incompatible
        ConnectionStatus.Stopped -> R.string.conn_stopped
    },
)

@Composable
fun relativeTime(epochMs: Long): String =
    if (System.currentTimeMillis() - epochMs < DateUtils.MINUTE_IN_MILLIS) stringResource(R.string.just_now)
    else DateUtils.getRelativeTimeSpanString(epochMs, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString()

@Composable
fun approvalKindText(kind: String): String = stringResource(
    when (kind) {
        "command" -> R.string.approval_command
        "file-read" -> R.string.approval_file_read
        "file-change" -> R.string.approval_file_change
        "mcp-elicitation" -> R.string.approval_mcp
        else -> R.string.approval_permission
    },
)

@Composable
fun decisionText(decision: String): String = stringResource(
    when (decision) {
        "accept" -> R.string.decision_accept
        "acceptForSession" -> R.string.decision_accept_session
        "acceptAlways" -> R.string.decision_accept_always
        "decline" -> R.string.decision_decline
        else -> R.string.decision_cancel
    },
)

@Composable
fun modeText(mode: String): String = stringResource(
    when (mode) {
        "approval-required" -> R.string.mode_approval_required
        "auto-accept-edits" -> R.string.mode_auto_accept_edits
        "auto" -> R.string.mode_auto
        else -> R.string.mode_full_access
    },
)

@Composable
fun snoozeText(preset: SnoozePreset, wakeAt: ZonedDateTime): String {
    val time = wakeAt.format(DateTimeFormatter.ofPattern("HH:mm", currentLocale()))
    return when (preset) {
        is SnoozePreset.After -> {
            val span = if (preset.minutes % 60 == 0) stringResource(R.string.snooze_hours, preset.minutes / 60)
            else stringResource(R.string.snooze_minutes, preset.minutes)
            "$span · $time"
        }
        is SnoozePreset.At -> wakeAt.format(DateTimeFormatter.ofPattern("EEE HH:mm", currentLocale()))
    }
}

/** Agent messages are markdown; the watch shows plain text. */
fun plainText(markdown: String, limit: Int = 600): Pair<String, Boolean> {
    val text = markdown
        .replace(Regex("```[\\s\\S]*?```"), " … ")
        .replace(Regex("!?\\[([^\\]]*)]\\([^)]*\\)"), "$1")
        // Tables: drop the |---| rule, turn cell borders into separators.
        .replace(Regex("(?m)^\\s*\\|?\\s*:?-{2,}:?\\s*(\\|\\s*:?-{2,}:?\\s*)*\\|?\\s*$\\n?"), "")
        .replace(Regex("(?m)^\\s*\\|\\s*|\\s*\\|\\s*$"), "")
        .replace(Regex("\\s*\\|\\s*"), " · ")
        .replace(Regex("(?m)^\\s{0,3}(#{1,6}|>|[-*+]|\\d+\\.)\\s+"), "")
        .replace(Regex("[*_`~]{1,3}"), "")
        .replace(Regex("\n{3,}"), "\n\n")
        .trim()
    return if (text.length <= limit) text to false else text.take(limit).trimEnd() + "…" to true
}

private const val INPUT_KEY = "wearcode_text"

/** Opens the system input (voice, keyboard, or typing on the phone) and returns the text. */
@Composable
fun rememberTextInput(label: String, onResult: (String) -> Unit): () -> Unit {
    val callback = rememberUpdatedState(onResult)
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val text = result.data?.let { RemoteInput.getResultsFromIntent(it) }?.getCharSequence(INPUT_KEY)?.toString()?.trim()
        if (!text.isNullOrEmpty()) callback.value(text)
    }
    return {
        val intent = RemoteInputIntentHelper.createActionRemoteInputIntent()
        RemoteInputIntentHelper.putRemoteInputsExtra(intent, listOf(RemoteInput.Builder(INPUT_KEY).setLabel(label).build()))
        launcher.launch(intent)
    }
}

/** The UI locale, read so Compose recomposes when it changes. */
@Composable
fun currentLocale(): java.util.Locale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]

/**
 * Every button label in the app: centred, so one-line and wrapped labels line up the same way
 * on a round screen.
 */
@Composable
fun Centered(
    text: String,
    maxLines: Int = Int.MAX_VALUE,
    color: Color = Color.Unspecified,
    style: androidx.compose.ui.text.TextStyle = androidx.wear.compose.material3.LocalTextStyle.current,
) {
    androidx.wear.compose.material3.Text(
        text,
        maxLines = maxLines,
        color = color,
        style = style,
        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
        modifier = Modifier.fillMaxWidth(),
    )
}

/**
 * The app theme with Wear's type scale shrunk or grown by the user's text size. Buttons, rows and
 * messages all read these styles, so one setting sizes everything.
 */
@Composable
fun WearTheme(content: @Composable () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val size = DisplayPrefs.textSize.value ?: DisplayPrefs.currentTextSize(context)
    val base = androidx.wear.compose.material3.Typography()
    fun androidx.compose.ui.text.TextStyle.scaled() = copy(
        fontSize = fontSize * size.scale,
        lineHeight = if (lineHeight.isSp) lineHeight * size.scale else lineHeight,
    )
    val typography = base.copy(
        displayLarge = base.displayLarge.scaled(),
        displayMedium = base.displayMedium.scaled(),
        displaySmall = base.displaySmall.scaled(),
        titleLarge = base.titleLarge.scaled(),
        titleMedium = base.titleMedium.scaled(),
        titleSmall = base.titleSmall.scaled(),
        labelLarge = base.labelLarge.scaled(),
        labelMedium = base.labelMedium.scaled(),
        labelSmall = base.labelSmall.scaled(),
        bodyLarge = base.bodyLarge.scaled(),
        bodyMedium = base.bodyMedium.scaled(),
        bodySmall = base.bodySmall.scaled(),
        bodyExtraSmall = base.bodyExtraSmall.scaled(),
    )
    androidx.wear.compose.material3.MaterialTheme(typography = typography) {
        androidx.compose.runtime.CompositionLocalProvider(LocalMessageSize provides size, content = content)
    }
}
