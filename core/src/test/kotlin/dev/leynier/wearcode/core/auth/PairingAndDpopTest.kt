package dev.leynier.wearcode.core.auth

import dev.leynier.wearcode.core.T3Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import java.math.BigInteger
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class PairingInputTest {
    private fun ok(input: String, code: String? = null) =
        (PairingInput.parse(input, code) as PairingParseResult.Ok).target

    @Test fun directUrlWithFragmentToken() {
        assertEquals(PairingTarget("https://host.example", "ABCDEFGHJKLM"), ok("https://host.example/pair#token=ABCDEFGHJKLM"))
    }

    @Test fun queryTokenAndPort() {
        assertEquals(PairingTarget("http://192.168.1.5:3773", "TOKEN"), ok("http://192.168.1.5:3773/pair?token=TOKEN"))
    }

    @Test fun hostedUrlSendsTokenToHost() {
        val target = ok("https://app.t3.codes/pair?host=https%3A%2F%2Fprod-1.t3coderelay.com&label=x#token=ZZZ")
        assertEquals("https://prod-1.t3coderelay.com", target.baseUrl)
        assertEquals("ZZZ", target.credential)
    }

    @Test fun deepLinkWrapsPairingUrl() {
        assertEquals(PairingTarget("https://h.example", "QQ"), ok("t3code-preview://pair?pairingUrl=https%3A%2F%2Fh.example%2Fpair%23token%3DQQ"))
    }

    @Test fun bareHostGetsHttpsAndIpGetsHttp() {
        assertEquals("https://prod-0123.t3coderelay.com", ok("prod-0123.t3coderelay.com", "abcd efgh jkmn").baseUrl)
        assertEquals("http://100.64.0.20:3773", ok("100.64.0.20:3773", "x").baseUrl)
        assertEquals("ABCDEFGHJKMN", ok("h.example", "abcd-efgh-jkmn").credential)
    }

    @Test fun missingCodeAndInvalidAddress() {
        assertEquals(PairingParseResult.MissingCode, PairingInput.parse("h.example"))
        assertEquals(PairingParseResult.InvalidAddress, PairingInput.parse("  "))
    }

    @Test fun codeAlphabet() {
        assertTrue(PairingInput.looksLikeCode("23456789abcd"))
        assertFalse(PairingInput.looksLikeCode("0123456789AB"))
    }
}

class DpopTest {
    private class JcaSigner : DpopSigner {
        val pair = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
        private val point = (pair.public as ECPublicKey).w
        override val publicX = DpopProof.toFixed(point.affineX.toByteArray())
        override val publicY = DpopProof.toFixed(point.affineY.toByteArray())
        override fun signDer(data: ByteArray): ByteArray =
            Signature.getInstance("SHA256withECDSA").run { initSign(pair.private); update(data); sign() }
    }

    private fun decode(part: String) = T3Json.parseToJsonElement(String(Base64.getUrlDecoder().decode(part))) as JsonObject

    @Test fun proofHasExpectedClaimsAndVerifies() {
        val signer = JcaSigner()
        val proof = DpopProof.create(signer, "post", "https://h.example/oauth/token?x=1#y", accessToken = "tok", nowEpochSeconds = 1_700_000_000, jti = "j1")
        val (h, p, s) = proof.split('.')
        val header = decode(h)
        val payload = decode(p)
        assertEquals("dpop+jwt", header["typ"]!!.jsonPrimitive.content)
        assertEquals("ES256", header["alg"]!!.jsonPrimitive.content)
        assertFalse((header["jwk"] as JsonObject).containsKey("d"))
        assertEquals("POST", payload["htm"]!!.jsonPrimitive.content)
        assertEquals("https://h.example/oauth/token", payload["htu"]!!.jsonPrimitive.content)
        assertEquals(1_700_000_000, payload["iat"]!!.jsonPrimitive.long)
        assertEquals(DpopProof.accessTokenHash("tok"), payload["ath"]!!.jsonPrimitive.content)

        val raw = Base64.getUrlDecoder().decode(s)
        assertEquals(64, raw.size)
        val der = rawToDer(raw)
        val ok = Signature.getInstance("SHA256withECDSA").run {
            initVerify(signer.pair.public); update("$h.$p".toByteArray()); verify(der)
        }
        assertTrue(ok)
    }

    @Test fun freshJtiPerProof() {
        val signer = JcaSigner()
        assertNotEquals(DpopProof.create(signer, "GET", "https://h/ws"), DpopProof.create(signer, "GET", "https://h/ws"))
    }

    @Test fun derToRawPadsShortAndStripsSignBytes() {
        val r = ByteArray(31) { 1 }
        val s = byteArrayOf(0) + ByteArray(32) { 0xF0.toByte() }
        val der = byteArrayOf(0x30, (2 + r.size + 2 + s.size).toByte(), 0x02, r.size.toByte()) + r + byteArrayOf(0x02, s.size.toByte()) + s
        val raw = DpopProof.derToRaw(der)
        assertEquals(64, raw.size)
        assertEquals(0, raw[0].toInt())
        assertEquals(0xF0.toByte(), raw[32])
    }

    private fun rawToDer(raw: ByteArray): ByteArray {
        fun int(bytes: ByteArray): ByteArray {
            val v = BigInteger(1, bytes).toByteArray()
            return byteArrayOf(0x02, v.size.toByte()) + v
        }
        val body = int(raw.copyOfRange(0, 32)) + int(raw.copyOfRange(32, 64))
        return byteArrayOf(0x30, body.size.toByte()) + body
    }
}
