package dev.leynier.wearcode.core.auth

import dev.leynier.wearcode.core.T3Json
import dev.leynier.wearcode.core.bool
import dev.leynier.wearcode.core.str
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Where the server transcribes: its own local model, or a cloud provider whose key it holds. */
sealed interface VoiceDestination {
    data object Local : VoiceDestination
    data class Cloud(val provider: String) : VoiceDestination
}

/**
 * Server-side dictation (`/api/voice/…`), as the phone app uses it: 16 kHz mono audio goes up in
 * one request after recording, and an optional cleanup pass runs the server's text model.
 */
object Voice {
    const val SAMPLE_RATE = 16_000
    const val MAX_SECONDS = 300

    /** Options the phone always sends (`DEFAULT_SPEECH_TRANSCRIPTION_OPTIONS`). */
    val DefaultOptions: JsonObject = buildJsonObject {
        put("speechLanguage", "auto")
        put("speechTranslateToEnglish", false)
        putJsonArray("speechCustomWords") {}
        put("speechRemoveFillerWords", true)
        put("speechSilenceFiltering", true)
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

    fun cleanupRequest(transcript: String): JsonObject = buildJsonObject {
        put("transcript", transcript)
        putJsonObject("draft") {
            put("text", "")
            putJsonObject("selection") { put("start", 0); put("end", 0) }
        }
        putJsonObject("options") {
            putJsonArray("speechCustomWords") {}
            putJsonObject("speechPostProcessingPrompt") { put("mode", "default"); put("customInstructions", "") }
        }
    }
}

class VoiceClient(private val auth: AuthClient) {
    suspend fun destination(session: StoredSession, signer: DpopSigner?): VoiceDestination? {
        val status = runCatching { auth.getJson(session, signer, "/api/voice/status") }.getOrNull()
        val keys = runCatching { auth.getJson(session, signer, "/api/voice/cloud/keys") }.getOrNull()
        return Voice.pick(status, keys)
    }

    suspend fun transcribe(session: StoredSession, signer: DpopSigner?, destination: VoiceDestination, pcm16: ShortArray): String {
        val path = when (destination) {
            VoiceDestination.Local -> "/api/voice/transcribe"
            is VoiceDestination.Cloud -> "/api/voice/cloud/${destination.provider}/transcribe"
        }
        val body = Voice.body(pcm16).toRequestBody("application/octet-stream".toMediaType())
        return auth.postJson(session, signer, path, body, timeoutSeconds = 150).str("text").orEmpty()
    }

    /** The server's text model fixes punctuation and misheard words; the raw transcript is kept on failure. */
    suspend fun cleanup(session: StoredSession, signer: DpopSigner?, transcript: String): String {
        val json = T3Json.encodeToString(JsonObject.serializer(), Voice.cleanupRequest(transcript))
        val body = json.toRequestBody("application/json".toMediaType())
        return runCatching { auth.postJson(session, signer, "/api/voice/post-process", body, timeoutSeconds = 90).str("text") }
            .getOrNull()?.takeIf { it.isNotBlank() } ?: transcript
    }
}
