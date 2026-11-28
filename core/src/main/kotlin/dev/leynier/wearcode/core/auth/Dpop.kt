package dev.leynier.wearcode.core.auth

import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.math.BigInteger
import java.security.MessageDigest
import java.util.Base64
import java.util.UUID

/** A P-256 key that signs DPoP proofs. On the watch it lives in the Android Keystore. */
interface DpopSigner {
    /** Uncompressed affine coordinates, each exactly 32 bytes. */
    val publicX: ByteArray
    val publicY: ByteArray

    /** SHA256withECDSA over [data], in the DER encoding the JCA returns. */
    fun signDer(data: ByteArray): ByteArray
}

/** Builds proofs exactly as `packages/shared/src/dpop.ts` validates them. */
object DpopProof {
    private val b64 = Base64.getUrlEncoder().withoutPadding()

    fun create(
        signer: DpopSigner,
        method: String,
        url: String,
        accessToken: String? = null,
        nowEpochSeconds: Long = System.currentTimeMillis() / 1000,
        jti: String = UUID.randomUUID().toString(),
    ): String {
        val header = buildJsonObject {
            put("typ", "dpop+jwt")
            put("alg", "ES256")
            put("jwk", buildJsonObject {
                put("kty", "EC")
                put("crv", "P-256")
                put("x", b64.encodeToString(signer.publicX))
                put("y", b64.encodeToString(signer.publicY))
            })
        }
        val payload = buildJsonObject {
            put("htm", method.uppercase())
            put("htu", htu(url))
            put("jti", jti)
            put("iat", nowEpochSeconds)
            if (accessToken != null) put("ath", accessTokenHash(accessToken))
        }
        val signingInput = "${b64.encodeToString(header.toString().toByteArray())}.${b64.encodeToString(payload.toString().toByteArray())}"
        val signature = derToRaw(signer.signDer(signingInput.toByteArray(Charsets.US_ASCII)))
        return "$signingInput.${b64.encodeToString(signature)}"
    }

    /** The request URL without query or fragment. */
    fun htu(url: String): String = url.substringBefore('#').substringBefore('?')

    fun accessTokenHash(token: String): String =
        b64.encodeToString(MessageDigest.getInstance("SHA-256").digest(token.toByteArray(Charsets.US_ASCII)))

    /** JWS ES256 wants fixed-width `r‖s`; the JCA (and Keystore) emit an ASN.1 DER sequence. */
    fun derToRaw(der: ByteArray): ByteArray {
        require(der.size >= 8 && der[0] == 0x30.toByte()) { "Not a DER ECDSA signature" }
        var offset = 2
        if (der[1].toInt() and 0x80 != 0) offset = 2 + (der[1].toInt() and 0x7f)
        fun readInt(): ByteArray {
            require(der[offset] == 0x02.toByte()) { "Malformed DER integer" }
            val length = der[offset + 1].toInt() and 0xff
            val value = der.copyOfRange(offset + 2, offset + 2 + length)
            offset += 2 + length
            return value
        }
        val r = readInt()
        val s = readInt()
        return toFixed(r) + toFixed(s)
    }

    /** Coordinates from `BigInteger.toByteArray()` may carry a sign byte or be short. */
    fun toFixed(value: ByteArray, size: Int = 32): ByteArray {
        val unsigned = BigInteger(1, value).toByteArray().let { if (it.size > size) it.copyOfRange(it.size - size, it.size) else it }
        return ByteArray(size - unsigned.size) + unsigned
    }
}
