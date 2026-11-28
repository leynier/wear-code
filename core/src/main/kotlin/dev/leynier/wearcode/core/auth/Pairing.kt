package dev.leynier.wearcode.core.auth

import java.util.UUID

/** Creates (or recreates) the DPoP key for an environment under [alias]. */
fun interface DpopKeyFactory {
    fun create(alias: String): DpopSigner
}

class PairingService(
    private val auth: AuthClient,
    private val keys: DpopKeyFactory,
) {
    /**
     * Checks the environment before spending the one-time code, then exchanges it with a DPoP key
     * when the server can renew sessions (30-day renewable) and as bearer otherwise.
     */
    suspend fun pair(target: PairingTarget, expectedEnvironmentId: String? = null): StoredSession {
        val descriptor = try {
            auth.descriptor(target.baseUrl)
        } catch (e: HttpStatusException) {
            throw AuthException(AuthFailure.Server, "Not a T3 Code server", e)
        }
        if (descriptor.protocolVersion != ORCHESTRATION_PROTOCOL_VERSION) {
            throw AuthException(AuthFailure.Incompatible, "Protocol ${descriptor.protocolVersion}")
        }
        if (expectedEnvironmentId != null && expectedEnvironmentId != descriptor.environmentId) {
            throw AuthException(AuthFailure.WrongEnvironment, "Different environment")
        }
        val alias = if (descriptor.capability("accessTokenRenewal")) "wearcode-dpop-${UUID.randomUUID()}" else null
        val signer = alias?.let(keys::create)
        val grant = try {
            auth.exchange(target.baseUrl, PairingInput.normalizeCode(target.credential).takeIf(PairingInput::looksLikeCode) ?: target.credential, signer)
        } catch (e: HttpStatusException) {
            throw AuthException(AuthFailure.Server, "Pairing route missing", e)
        }
        return StoredSession(
            environmentId = descriptor.environmentId,
            label = descriptor.label,
            baseUrl = target.baseUrl,
            pairedOverHttps = target.baseUrl.startsWith("https://"),
            tokenType = grant.tokenType,
            accessToken = grant.accessToken,
            expiresAtEpochMs = grant.expiresAtEpochMs,
            dpopKeyAlias = if (grant.tokenType.equals("DPoP", true)) alias else null,
        )
    }
}
