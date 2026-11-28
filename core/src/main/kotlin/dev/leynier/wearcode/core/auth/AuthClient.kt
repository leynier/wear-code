package dev.leynier.wearcode.core.auth

import dev.leynier.wearcode.core.T3Json
import dev.leynier.wearcode.core.bool
import dev.leynier.wearcode.core.int
import dev.leynier.wearcode.core.long
import dev.leynier.wearcode.core.obj
import dev.leynier.wearcode.core.str
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.FormBody
import okhttp3.Response
import kotlin.coroutines.resume
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

const val ORCHESTRATION_PROTOCOL_VERSION = 2
const val CLIENT_LABEL = "Wear Code"
/** `relay:read` lets the watch learn the T3 Connect address; the server drops scopes a link does not grant. */
val WATCH_SCOPES = listOf("orchestration:read", "orchestration:operate", "relay:read")

data class EnvironmentDescriptor(
    val environmentId: String,
    val label: String,
    val protocolVersion: Int,
    val capabilities: JsonObject,
) {
    fun capability(name: String): Boolean = capabilities.bool(name) == true
}

/** Everything needed to reach one environment again. Persisted encrypted on the watch. */
@Serializable
data class StoredSession(
    val environmentId: String,
    val label: String,
    val baseUrl: String,
    val pairedOverHttps: Boolean,
    val tokenType: String,
    val accessToken: String,
    val expiresAtEpochMs: Long,
    val dpopKeyAlias: String? = null,
    /** Other addresses the environment answered on (T3 Connect, LAN, tailnet), learned while connected. */
    val alternateUrls: List<String> = emptyList(),
) {
    val isDpop: Boolean get() = tokenType.equals("DPoP", ignoreCase = true)

    /** Every address worth trying, the paired one included, nearby ones first. */
    val routes: List<String>
        get() = Routes.ordered((listOf(baseUrl) + alternateUrls.filter { Routes.allowed(it, pairedOverHttps) }).distinct())
}

enum class AuthFailure {
    /** Code expired, already used, mistyped, or a token the server no longer accepts. */
    InvalidCredential,
    /** The pairing link does not carry the scopes the watch needs. */
    InvalidScope,
    /** T3 Connect device approval is pending on the host. */
    ApprovalPending,
    /** The server speaks another orchestration protocol. */
    Incompatible,
    /** The server answered as a different environment than the one paired. */
    WrongEnvironment,
    Network,
    Server,
}

class AuthException(val failure: AuthFailure, message: String, cause: Throwable? = null) : Exception(message, cause)

class AuthClient(private val http: OkHttpClient) {

    suspend fun descriptor(baseUrl: String): EnvironmentDescriptor = withContext(Dispatchers.IO) {
        val body = execute(Request.Builder().url("$baseUrl/.well-known/t3/environment").get().build())
        EnvironmentDescriptor(
            environmentId = body.str("environmentId") ?: throw AuthException(AuthFailure.Server, "Descriptor without environmentId"),
            label = body.str("label") ?: baseUrl,
            protocolVersion = body.int("orchestrationProtocolVersion") ?: 1,
            capabilities = body.obj("capabilities") ?: JsonObject(emptyMap()),
        )
    }

    /** The environment ID answering at [baseUrl], or null when it does not answer in time. Cancelling stops the call. */
    suspend fun probe(baseUrl: String, timeoutMs: Long = 6_000): String? {
        val call = http.newBuilder().callTimeout(timeoutMs, TimeUnit.MILLISECONDS).build()
            .newCall(Request.Builder().url("$baseUrl/.well-known/t3/environment").get().build())
        return suspendCancellableCoroutine { continuation ->
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) = continuation.resume(null)
                override fun onResponse(call: Call, response: Response) {
                    val id = response.use {
                        if (!it.isSuccessful) null
                        else runCatching { (T3Json.parseToJsonElement(it.body.string()) as? JsonObject)?.str("environmentId") }.getOrNull()
                    }
                    continuation.resume(id)
                }
            })
        }
    }

    /** The T3 Connect hostname, when the environment is linked and the session may read relay state. */
    suspend fun tunnelHostname(session: StoredSession, signer: DpopSigner?): String? = withContext(Dispatchers.IO) {
        val url = "${session.baseUrl}/api/connect/link-state"
        val request = Request.Builder().url(url).get()
        authorize(request, session, signer, "GET", url)
        runCatching { execute(request.build()) }.getOrNull()?.takeIf { it.bool("linked") == true && it.bool("linkRevoked") != true }?.str("tunnelHostname")
    }

    suspend fun getJson(session: StoredSession, signer: DpopSigner?, path: String): JsonObject = withContext(Dispatchers.IO) {
        val url = "${session.baseUrl}$path"
        val request = Request.Builder().url(url).get()
        authorize(request, session, signer, "GET", url)
        execute(request.build())
    }

    suspend fun postJson(session: StoredSession, signer: DpopSigner?, path: String, body: RequestBody, timeoutSeconds: Long = 30): JsonObject = withContext(Dispatchers.IO) {
        val url = "${session.baseUrl}$path"
        val request = Request.Builder().url(url).post(body)
        authorize(request, session, signer, "POST", url)
        execute(request.build(), http.newBuilder().callTimeout(timeoutSeconds, TimeUnit.SECONDS).build())
    }

    /** One page of older turn items (`threadHistoryPage`), oldest first. */
    suspend fun historyPage(session: StoredSession, signer: DpopSigner?, threadId: String, cursor: String): JsonObject = withContext(Dispatchers.IO) {
        val url = "${session.baseUrl}/api/orchestration/threads/" + java.net.URLEncoder.encode(threadId, Charsets.UTF_8) +
            "/history?cursor=" + java.net.URLEncoder.encode(cursor, Charsets.UTF_8)
        val request = Request.Builder().url(url).get().header("x-t3-orchestration-protocol", ORCHESTRATION_PROTOCOL_VERSION.toString())
        authorize(request, session, signer, "GET", url)
        execute(request.build())
    }

    suspend fun exchange(
        baseUrl: String,
        credential: String,
        signer: DpopSigner?,
        nowMs: Long = System.currentTimeMillis(),
    ): TokenGrant = withContext(Dispatchers.IO) {
        val url = "$baseUrl/oauth/token"
        val form = FormBody.Builder()
            .add("grant_type", "urn:ietf:params:oauth:grant-type:token-exchange")
            .add("subject_token", credential)
            .add("subject_token_type", "urn:t3:params:oauth:token-type:environment-bootstrap")
            .add("requested_token_type", "urn:ietf:params:oauth:token-type:access_token")
            .add("scope", WATCH_SCOPES.joinToString(" "))
            .add("client_label", CLIENT_LABEL)
            .add("client_device_type", "unknown")
            .add("client_os", "Android")
            .build()
        val request = Request.Builder().url(url).post(form)
        if (signer != null) request.header("DPoP", DpopProof.create(signer, "POST", url))
        grantFrom(execute(request.build()), nowMs)
    }

    /** Renews a DPoP session in place; bearer sessions cannot renew. */
    suspend fun renew(
        baseUrl: String,
        accessToken: String,
        signer: DpopSigner,
        nowMs: Long = System.currentTimeMillis(),
    ): TokenGrant = withContext(Dispatchers.IO) {
        val url = "$baseUrl/oauth/token"
        val form = FormBody.Builder()
            .add("grant_type", "urn:ietf:params:oauth:grant-type:token-exchange")
            .add("subject_token", accessToken)
            .add("subject_token_type", "urn:ietf:params:oauth:token-type:access_token")
            .add("requested_token_type", "urn:ietf:params:oauth:token-type:access_token")
            .build()
        val request = Request.Builder().url(url).post(form).header("DPoP", DpopProof.create(signer, "POST", url))
        grantFrom(execute(request.build()), nowMs)
    }

    suspend fun webSocketTicket(session: StoredSession, signer: DpopSigner?): String = withContext(Dispatchers.IO) {
        suspend fun attempt(path: String): String {
            val url = "${session.baseUrl}$path"
            val request = Request.Builder().url(url).post(ByteArray(0).toRequestBody())
            authorize(request, session, signer, "POST", url)
            return execute(request.build()).str("ticket") ?: throw AuthException(AuthFailure.Server, "Ticket response without ticket")
        }
        try {
            attempt("/api/auth/websocket-ticket/rpc")
        } catch (e: HttpStatusException) {
            // Older servers only have the generic ticket route.
            if (e.status == 404) attempt("/api/auth/websocket-ticket") else throw e
        }
    }

    fun webSocketUrl(session: StoredSession, ticket: String, signer: DpopSigner?): Pair<String, String?> {
        val httpUrl = "${session.baseUrl}/ws"
        val wsBase = httpUrl.replaceFirst("http", "ws")
        val query = buildString {
            append("?wsTicket=").append(java.net.URLEncoder.encode(ticket, Charsets.UTF_8))
            append("&orchestrationProtocol=").append(ORCHESTRATION_PROTOCOL_VERSION)
            append("&clientSurface=mobile&clientOs=Android&clientDeviceType=unknown")
        }
        val dpop = if (session.isDpop && signer != null) DpopProof.create(signer, "GET", httpUrl, accessToken = ticket) else null
        val full = if (dpop != null) "$wsBase$query&dpop=${java.net.URLEncoder.encode(dpop, Charsets.UTF_8)}" else "$wsBase$query"
        return full to dpop
    }

    private fun authorize(request: Request.Builder, session: StoredSession, signer: DpopSigner?, method: String, url: String) {
        if (session.isDpop) {
            val key = signer ?: throw AuthException(AuthFailure.InvalidCredential, "DPoP key missing")
            request.header("Authorization", "DPoP ${session.accessToken}")
            request.header("DPoP", DpopProof.create(key, method, url, accessToken = session.accessToken))
        } else {
            request.header("Authorization", "Bearer ${session.accessToken}")
        }
    }

    private fun grantFrom(body: JsonObject, nowMs: Long): TokenGrant {
        val token = body.str("access_token") ?: throw AuthException(AuthFailure.Server, "Token response without access_token")
        val expiresIn = body.long("expires_in") ?: 3600
        return TokenGrant(token, body.str("token_type") ?: "Bearer", nowMs + expiresIn * 1000, body.str("scope").orEmpty())
    }

    private fun execute(request: Request, client: OkHttpClient = http): JsonObject {
        val response = try {
            client.newCall(request).execute()
        } catch (e: IOException) {
            throw AuthException(AuthFailure.Network, e.message ?: "Network error", e)
        }
        response.use {
            val text = it.body.string()
            val json = runCatching { T3Json.parseToJsonElement(text) as? JsonObject }.getOrNull() ?: JsonObject(emptyMap())
            if (it.isSuccessful) return json
            val reason = json.str("reason") ?: json.str("code") ?: json.str("error") ?: ""
            throw when {
                it.code == 404 -> HttpStatusException(404, reason)
                it.code == 426 -> AuthException(AuthFailure.Incompatible, "Server needs another protocol")
                reason == "connect_approval_pending" -> AuthException(AuthFailure.ApprovalPending, reason)
                reason.contains("scope") -> AuthException(AuthFailure.InvalidScope, reason)
                it.code == 400 || it.code == 401 || it.code == 403 -> AuthException(AuthFailure.InvalidCredential, reason.ifEmpty { "HTTP ${it.code}" })
                else -> AuthException(AuthFailure.Server, "HTTP ${it.code} $reason")
            }
        }
    }
}

data class TokenGrant(val accessToken: String, val tokenType: String, val expiresAtEpochMs: Long, val scope: String)

class HttpStatusException(val status: Int, message: String) : Exception(message)
