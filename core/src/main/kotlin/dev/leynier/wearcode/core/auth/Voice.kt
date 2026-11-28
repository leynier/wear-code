package dev.leynier.wearcode.core.auth

import dev.leynier.wearcode.core.T3Json
import dev.leynier.wearcode.core.bool
import dev.leynier.wearcode.core.str
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.text.Normalizer

/** Where the server transcribes: its own local model, or a cloud provider whose key it holds. */
sealed interface VoiceDestination {
    data object Local : VoiceDestination
    data class Cloud(val provider: String) : VoiceDestination
}

/** What the dictated text is for; it picks how the server's text model tidies it. */
enum class VoiceMode { Reply, Task, Title, Search, Answer }

/**
 * One field's dictation: its [mode], the [words] to recognise (most recent first: names the
 * speaker is likely to say), and nearby text the cleanup reads as [context].
 */
data class VoiceRequest(val mode: VoiceMode, val words: List<String> = emptyList(), val context: String = "")

/**
 * Server-side dictation (`/api/voice/…`), as the phone app uses it: 16 kHz mono audio goes up in
 * one request after recording, and an optional cleanup pass runs the server's text model.
 */
object Voice {
    const val SAMPLE_RATE = 16_000
    const val MAX_SECONDS = 300

    /** The server's dictionary limits (`SpeechCustomWords` in T3 Code's contracts). */
    const val MAX_WORDS = 100
    const val MAX_WORD_LENGTH = 50

    /** The phone's `DEFAULT_SPEECH_TRANSCRIPTION_OPTIONS`, plus this field's words. */
    fun transcriptionOptions(request: VoiceRequest? = null): JsonObject = buildJsonObject {
        put("speechLanguage", "auto")
        put("speechTranslateToEnglish", false)
        put("speechCustomWords", customWords(request?.words.orEmpty()))
        put("speechRemoveFillerWords", true)
        put("speechSilenceFiltering", true)
    }

    val DefaultOptions: JsonObject = transcriptionOptions()

    /**
     * Dictionary entries for [words]: trimmed, 1 to 50 characters, unique the way the server
     * compares them (NFC, case-insensitive), and only the first 100, so the most recent win.
     */
    fun terms(words: List<String>): List<String> {
        val seen = HashSet<String>()
        return words.asSequence()
            .map { it.replace(Regex("\\s+"), " ").trim() }
            .filter { it.length in 1..MAX_WORD_LENGTH }
            .filter { seen.add(Normalizer.normalize(it, Normalizer.Form.NFC).lowercase()) }
            .take(MAX_WORDS)
            .toList()
    }

    fun customWords(words: List<String>): JsonArray = buildJsonArray {
        for (term in terms(words)) add(buildJsonObject { put("term", term); putJsonArray("aliases") {} })
    }

    /** Cleanup instructions for a field; null keeps the server's default cleanup prompt. */
    fun instructions(request: VoiceRequest): String? = when (request.mode) {
        VoiceMode.Reply, VoiceMode.Task, VoiceMode.Answer -> null
        VoiceMode.Title ->
            "Turn this speech-to-text transcript into a short title for a chat thread: a few words, in the language spoken. " +
                "Fix capitalization and misheard words. No final period, quotes or emoji. Return only the title."
        VoiceMode.Search -> buildString {
            append("The speaker said the name of a project to search for. Return only that project name, without punctuation, quotes or any other words.")
            val names = terms(request.words)
            if (names.isNotEmpty()) append(" When it sounds like one of these projects, use its exact spelling: ").append(names.joinToString(", ")).append('.')
        }
    }

    /**
     * The last word on the cleaned text, for fields the text model may not follow exactly: a search
     * keeps only the name, a title drops quotes and a final period.
     */
    fun finish(text: String, mode: VoiceMode): String = when (mode) {
        VoiceMode.Search -> text.replace(Regex("[.,;:!?¡¿\"'“”‘’«»]"), " ").replace(Regex("\\s+"), " ").trim()
        VoiceMode.Title -> text.trim().trim('"', '“', '”', '«', '»').trimEnd('.', '。').trim()
        else -> text.trim()
    }

    /** `u32le(options length) + options JSON + Float32LE PCM`, from 16-bit PCM samples. */
    fun body(pcm16: ShortArray, options: JsonObject = DefaultOptions): ByteArray {
        val json = T3Json.encodeToString(JsonObject.serializer(), options).encodeToByteArray()
        val samples = minOf(pcm16.size, SAMPLE_RATE * MAX_SECONDS)
        val buffer = ByteBuffer.allocate(4 + json.size + samples * 4).order(ByteOrder.LITTLE_ENDIAN)
        buffer.putInt(json.size)
        buffer.put(json)
        for (i in 0 until samples) buffer.putFloat(pcm16[i] / 32768f)
        return buffer.array()
    }

    /** The local model when it is ready, else the first cloud provider with a key; null when neither. */
    fun pick(status: JsonObject?, keys: JsonObject?): VoiceDestination? {
        val localReady = status?.bool("supported") == true && status.str("state").let { it == "ready" || it == "transcribing" }
        return when {
            localReady -> VoiceDestination.Local
            keys?.bool("openai") == true -> VoiceDestination.Cloud("openai")
            keys?.bool("xai") == true -> VoiceDestination.Cloud("xai")
            else -> null
        }
    }

    /** The `/api/voice/post-process` body; [VoiceRequest.context] is the text before the cursor. */
    fun cleanupRequest(transcript: String, request: VoiceRequest? = null): JsonObject = buildJsonObject {
        val context = request?.context.orEmpty()
        put("transcript", transcript)
        putJsonObject("draft") {
            put("text", context)
            putJsonObject("selection") { put("start", context.length); put("end", context.length) }
        }
        putJsonObject("options") {
            put("speechCustomWords", customWords(request?.words.orEmpty()))
            val custom = request?.let { instructions(it) }
            putJsonObject("speechPostProcessingPrompt") {
                put("mode", if (custom == null) "default" else "custom")
                put("customInstructions", custom.orEmpty())
            }
        }
    }
}

class VoiceClient(private val auth: AuthClient) {
    suspend fun destination(session: StoredSession, signer: DpopSigner?): VoiceDestination? {
        val status = runCatching { auth.getJson(session, signer, "/api/voice/status") }.getOrNull()
        val keys = runCatching { auth.getJson(session, signer, "/api/voice/cloud/keys") }.getOrNull()
        return Voice.pick(status, keys)
    }

    suspend fun transcribe(session: StoredSession, signer: DpopSigner?, destination: VoiceDestination, pcm16: ShortArray, request: VoiceRequest? = null): String {
        val path = when (destination) {
            VoiceDestination.Local -> "/api/voice/transcribe"
            is VoiceDestination.Cloud -> "/api/voice/cloud/${destination.provider}/transcribe"
        }
        val body = Voice.body(pcm16, Voice.transcriptionOptions(request)).toRequestBody("application/octet-stream".toMediaType())
        return auth.postJson(session, signer, path, body, timeoutSeconds = 150).str("text").orEmpty()
    }

    /** The server's text model fixes punctuation and misheard words; the raw transcript is kept on failure. */
    suspend fun cleanup(session: StoredSession, signer: DpopSigner?, transcript: String, request: VoiceRequest? = null): String {
        val json = T3Json.encodeToString(JsonObject.serializer(), Voice.cleanupRequest(transcript, request))
        val body = json.toRequestBody("application/json".toMediaType())
        return runCatching { auth.postJson(session, signer, "/api/voice/post-process", body, timeoutSeconds = 90).str("text") }
            .getOrNull()?.takeIf { it.isNotBlank() } ?: transcript
    }
}
