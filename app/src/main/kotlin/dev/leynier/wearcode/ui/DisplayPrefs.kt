package dev.leynier.wearcode.ui

import android.content.Context
import androidx.compose.runtime.staticCompositionLocalOf

/** How big text is across the app; small (the default) fits the most on a wrist. */
enum class MessageSize(val scale: Float) { Small(0.85f), Medium(0.95f), Large(1.08f) }

/** Read by the Markdown views; the thread screen provides the user's choice. */
val LocalMessageSize = staticCompositionLocalOf { MessageSize.Small }

/** Watch-only display choices. Tool calls default to T3 Code's "Hide all" (`toolCallVisibility`). */
object DisplayPrefs {
    private const val FILE = "display"
    private const val SHOW_ALL_TOOLS = "show_all_tool_calls"
    private const val MESSAGE_SIZE = "message_size"

    fun showAllToolCalls(context: Context): Boolean =
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).getBoolean(SHOW_ALL_TOOLS, false)

    fun setShowAllToolCalls(context: Context, value: Boolean) {
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putBoolean(SHOW_ALL_TOOLS, value).apply()
    }

    fun messageSize(context: Context): MessageSize =
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).getString(MESSAGE_SIZE, null)
            ?.let { runCatching { MessageSize.valueOf(it) }.getOrNull() } ?: MessageSize.Small

    fun setMessageSize(context: Context, value: MessageSize) {
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putString(MESSAGE_SIZE, value.name).apply()
        textSize.value = value
    }

    /** Observed by the theme, so a change in Settings resizes every screen at once. */
    val textSize = androidx.compose.runtime.mutableStateOf<MessageSize?>(null)

    fun currentTextSize(context: Context): MessageSize = textSize.value ?: messageSize(context).also { textSize.value = it }
}
