package dev.leynier.wearcode.core.auth

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.net.URLDecoder

/** Where to pair and with which one-time credential. */
data class PairingTarget(val baseUrl: String, val credential: String)

sealed interface PairingParseResult {
    data class Ok(val target: PairingTarget) : PairingParseResult
    data object MissingCode : PairingParseResult
    data object InvalidAddress : PairingParseResult
}

/**
 * Accepts the forms T3 Code shares (mirrors `packages/shared/src/remote.ts` and the mobile
 * pairing parser): a direct `/pair#token=` URL, a hosted `?host=` URL, a `t3code://pair?pairingUrl=`
 * deep link, or a bare host plus a separately typed code.
 */
object PairingInput {
    private val CODE_ALPHABET = Regex("^[23456789ABCDEFGHJKLMNPQRSTUVWXYZ]{12}$")

    fun parse(addressOrUrl: String, code: String? = null): PairingParseResult {
        val raw = addressOrUrl.trim()
        if (raw.isEmpty()) return PairingParseResult.InvalidAddress
        val typedCode = code?.let(::normalizeCode)?.takeIf { it.isNotEmpty() }

        deepLinkTarget(raw)?.let { return parse(it, code) }

        val url = toUrl(raw) ?: return PairingParseResult.InvalidAddress
        val hostParam = url.queryParameter("host")
        val tokenInUrl = fragmentParam(url.fragment, "token") ?: url.queryParameter("token")
        val credential = typedCode ?: tokenInUrl?.trim()?.takeIf { it.isNotEmpty() }

        val base = if (hostParam != null) {
            // Hosted pairing: the token goes to `host`, never to the hosted app's origin.
            toUrl(hostParam.trim())?.let(::origin) ?: return PairingParseResult.InvalidAddress
        } else {
            origin(url)
        }
        return if (credential == null) PairingParseResult.MissingCode
        else PairingParseResult.Ok(PairingTarget(base, credential))
    }

    fun looksLikeCode(code: String): Boolean = CODE_ALPHABET.matches(normalizeCode(code))

    fun normalizeCode(code: String): String = code.filterNot { it.isWhitespace() || it == '-' }.uppercase()

    private fun deepLinkTarget(raw: String): String? {
        val match = Regex("^t3code(?:-[a-z]+)?://pair\\?(.*)$", RegexOption.IGNORE_CASE).find(raw) ?: return null
        return match.groupValues[1].split('&')
            .map { it.split('=', limit = 2) }
            .firstOrNull { it[0] == "pairingUrl" && it.size == 2 }
            ?.let { URLDecoder.decode(it[1], Charsets.UTF_8) }
    }

    private fun toUrl(raw: String): HttpUrl? {
        val withScheme = when {
            raw.startsWith("http://", ignoreCase = true) || raw.startsWith("https://", ignoreCase = true) -> raw
            // IP literals are usually LAN or tailnet servers without TLS.
            isIpLiteral(raw.substringBefore('/').substringBefore('#').substringBefore('?')) -> "http://$raw"
            else -> "https://$raw"
        }
        return withScheme.toHttpUrlOrNull()
    }

    private fun isIpLiteral(hostPort: String): Boolean {
        if (hostPort.startsWith("[") || hostPort.count { it == ':' } > 1) return true
        return Regex("^\\d{1,3}(\\.\\d{1,3}){3}$").matches(hostPort.substringBefore(':'))
    }

    private fun origin(url: HttpUrl): String {
        val defaultPort = HttpUrl.defaultPort(url.scheme)
        val port = if (url.port == defaultPort) "" else ":${url.port}"
        val host = if (url.host.contains(':')) "[${url.host}]" else url.host
        return "${url.scheme}://$host$port"
    }

    private fun fragmentParam(fragment: String?, name: String): String? =
        fragment?.split('&')?.map { it.split('=', limit = 2) }
            ?.firstOrNull { it[0] == name && it.size == 2 }
            ?.let { URLDecoder.decode(it[1], Charsets.UTF_8) }
}
