package dev.leynier.wearcode.core.auth

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** Ways to reach one environment. Routes are untrusted hints: each answer is checked against the environment ID. */
object Routes {
    private const val CONNECT_SUFFIX = ".t3coderelay.com"

    fun normalize(url: String): String = url.trim().trimEnd('/')

    fun host(url: String): String? = url.toHttpUrlOrNull()?.host

    /** RFC 1918, CGNAT (Tailscale/NetBird 100.64/10), link-local and mDNS hosts. Loopback is excluded (adb reverse). */
    fun isPrivate(url: String): Boolean {
        val host = host(url) ?: return false
        if (host.endsWith(".local")) return true
        val parts = host.split('.').mapNotNull { it.toIntOrNull() }
        if (parts.size != 4) return host.startsWith("fd") || host.startsWith("fe80")
        val (a, b) = parts
        return a == 10 || (a == 172 && b in 16..31) || (a == 192 && b == 168) || (a == 100 && b in 64..127) || (a == 169 && b == 254)
    }

    fun isLoopback(url: String): Boolean {
        val host = host(url) ?: return false
        return host == "localhost" || host.startsWith("127.") || host == "::1" || host == "[::1]"
    }

    fun isConnect(url: String): Boolean = host(url)?.endsWith(CONNECT_SUFFIX) == true

    /** Nearby addresses first: they are faster and answer within seconds or not at all. */
    fun ordered(routes: List<String>): List<String> = routes.sortedBy { if (isPrivate(it)) 0 else 1 }

    /** A session paired over HTTPS never sends its token over plain HTTP. */
    fun allowed(url: String, pairedOverHttps: Boolean): Boolean =
        url.startsWith("https://") || (url.startsWith("http://") && !pairedOverHttps && !isLoopback(url))
}
