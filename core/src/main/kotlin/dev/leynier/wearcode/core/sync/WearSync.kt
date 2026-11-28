package dev.leynier.wearcode.core.sync

import dev.leynier.wearcode.core.T3Json
import kotlinx.serialization.Serializable

/**
 * Phone ↔ watch pairing over the Wearable Data Layer. Only apps with the same applicationId and
 * signing key can talk, so the phone companion and the watch app share both. The phone only relays
 * the pairing link: the watch redeems the one-time code itself, so its DPoP key never leaves it.
 */
object WearSync {
    /** Declared by the watch app (`android_wear_capabilities`) so the phone can find watches that have it. */
    const val CAPABILITY = "wearcode_pairing"
    const val PATH_PAIR = "/wearcode/pair"
    const val PATH_PAIR_RESULT = "/wearcode/pair-result"

    fun encode(request: PairRequest): ByteArray = T3Json.encodeToString(PairRequest.serializer(), request).encodeToByteArray()
    fun decodeRequest(bytes: ByteArray): PairRequest = T3Json.decodeFromString(PairRequest.serializer(), bytes.decodeToString())
    fun encode(result: PairResult): ByteArray = T3Json.encodeToString(PairResult.serializer(), result).encodeToByteArray()
    fun decodeResult(bytes: ByteArray): PairResult = T3Json.decodeFromString(PairResult.serializer(), bytes.decodeToString())
}

/** A pairing link (or address) and an optional separately typed code. */
@Serializable
data class PairRequest(val requestId: String, val link: String, val code: String? = null)

@Serializable
data class PairResult(
    val requestId: String,
    val ok: Boolean,
    /** The environment's label when [ok]. */
    val label: String? = null,
    /** An [dev.leynier.wearcode.core.auth.AuthFailure] name, or `InvalidAddress` / `MissingCode`, when not [ok]. */
    val error: String? = null,
    val message: String? = null,
)
