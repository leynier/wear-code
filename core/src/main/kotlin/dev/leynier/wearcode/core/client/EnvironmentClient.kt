package dev.leynier.wearcode.core.client

import dev.leynier.wearcode.core.auth.AuthClient
import dev.leynier.wearcode.core.auth.AuthException
import dev.leynier.wearcode.core.auth.AuthFailure
import dev.leynier.wearcode.core.auth.DpopSigner
import dev.leynier.wearcode.core.auth.Routes
import dev.leynier.wearcode.core.auth.VoiceClient
import dev.leynier.wearcode.core.auth.VoiceDestination
import dev.leynier.wearcode.core.auth.VoiceRequest
import dev.leynier.wearcode.core.auth.StoredSession
import dev.leynier.wearcode.core.bool
import dev.leynier.wearcode.core.arr
import dev.leynier.wearcode.core.domain.Commands
import dev.leynier.wearcode.core.domain.Handoff
import dev.leynier.wearcode.core.domain.Steering
import dev.leynier.wearcode.core.domain.Subagents
import dev.leynier.wearcode.core.domain.HistoryPage
import dev.leynier.wearcode.core.domain.ModelChoice
import dev.leynier.wearcode.core.domain.TimelineEntry
import dev.leynier.wearcode.core.objects
import dev.leynier.wearcode.core.domain.PendingRequest
import dev.leynier.wearcode.core.domain.Requests
import dev.leynier.wearcode.core.domain.ServerSettingsView
import dev.leynier.wearcode.core.domain.ShellState
import dev.leynier.wearcode.core.domain.SnoozePreset
import dev.leynier.wearcode.core.domain.ThreadSnapshot
import dev.leynier.wearcode.core.domain.ThreadRow
import dev.leynier.wearcode.core.domain.Timeline
import dev.leynier.wearcode.core.obj
import dev.leynier.wearcode.core.rpc.OkHttpRpcTransport
import dev.leynier.wearcode.core.rpc.RpcSession
import dev.leynier.wearcode.core.rpc.RpcTransport
import dev.leynier.wearcode.core.rpc.SocketHttpException
import dev.leynier.wearcode.core.str
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.OkHttpClient
import kotlin.random.Random
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeSource

enum class ConnectionStatus { Stopped, Connecting, Live, Offline, AuthExpired, Incompatible }

data class EnvironmentState(
    val environmentId: String,
    val label: String,
    val status: ConnectionStatus,
    val shell: ShellState,
    val settings: ServerSettingsView,
    val lastLiveAtMs: Long?,
    val lastError: String?,
    /** The address the live connection uses. */
    val routeUrl: String? = null,
)

class NotConnectedException : Exception("Not connected")

/** Persists renewed tokens. */
fun interface SessionSaver {
    suspend fun save(session: StoredSession)
}

/** Resolves the Keystore key behind a session's `dpopKeyAlias`. */
fun interface SignerProvider {
    fun signer(alias: String): DpopSigner?
}

typealias TransportOpener = suspend (url: String) -> RpcTransport

/**
 * One environment's connection: the single owner of retries (as client-runtime's supervisor),
 * session renewal, and the config and shell subscriptions. Commands are never replayed on reconnect.
 */
class EnvironmentClient(
    initialSession: StoredSession,
    cachedShell: ShellState?,
    private val auth: AuthClient,
    private val signers: SignerProvider,
    private val saver: SessionSaver,
    private val scope: CoroutineScope,
    private val openTransport: TransportOpener,
    private val clock: () -> Long = System::currentTimeMillis,
    private val random: Random = Random.Default,
    /** Readies the network for an address before it is tried (the watch brings Wi-Fi up for LAN hosts). */
    private val prepareRoute: suspend (String) -> Unit = {},
) {
    constructor(
        session: StoredSession,
        cachedShell: ShellState?,
        http: OkHttpClient,
        signers: SignerProvider,
        saver: SessionSaver,
        scope: CoroutineScope,
        prepareRoute: suspend (String) -> Unit = {},
    ) : this(session, cachedShell, AuthClient(http), signers, saver, scope, { url -> OkHttpRpcTransport.open(http, url) }, prepareRoute = prepareRoute)

    @Volatile var session: StoredSession = initialSession
        private set

    private val _state = MutableStateFlow(
        EnvironmentState(
            environmentId = initialSession.environmentId,
            label = initialSession.label,
            status = ConnectionStatus.Stopped,
            shell = cachedShell ?: ShellState(),
            settings = ServerSettingsView.Default,
            lastLiveAtMs = null,
            lastError = null,
        ),
    )
    val state: StateFlow<EnvironmentState> = _state.asStateFlow()

    private var loop: Job? = null
    @Volatile private var rpc: RpcSession? = null
    private val renewLock = Mutex()
    @Volatile private var activeUrl: String = initialSession.baseUrl

    val isRunning: Boolean get() = loop?.isActive == true

    fun start() {
        if (isRunning) return
        loop = scope.launch { runLoop() }
    }

    fun stop() {
        loop?.cancel()
        loop = null
        rpc?.close()
        rpc = null
        _state.update { it.copy(status = ConnectionStatus.Stopped) }
    }

    /** Connects if needed and waits for a synchronized shell; used by the background refresh. */
    suspend fun refreshOnce(timeoutMs: Long = 25_000): Boolean {
        val wasRunning = isRunning
        start()
        val ok = withTimeoutOrNull(timeoutMs) {
            state.first { it.status == ConnectionStatus.Live || it.status == ConnectionStatus.AuthExpired || it.status == ConnectionStatus.Incompatible }
        }?.status == ConnectionStatus.Live
        if (!wasRunning) stop()
        return ok
    }

    suspend fun dispatch(command: JsonObject): JsonElement = currentRpc().call(Commands.DISPATCH, command)

    suspend fun launchThread(input: JsonObject): JsonElement = currentRpc().call(Commands.LAUNCH, input)

    /** Any other RPC on the live session; dev tooling uses it (projects.createNew). */
    suspend fun rpcCall(method: String, payload: JsonElement): JsonElement = currentRpc().call(method, payload)

    /** Creates (or returns) the internal project for threads without a project, like "No project" in T3 Code. */
    suspend fun ensureScratchProject(): String {
        val result = currentRpc().call("projects.ensureScratch", JsonObject(emptyMap())) as? JsonObject
        return result?.str("projectId") ?: throw IllegalStateException("Server returned no scratch project")
    }

    /** One bounded snapshot of a thread, read only for its pending requests, then interrupted. */
    suspend fun pendingRequests(threadId: String): List<PendingRequest> = threadSnapshot(threadId).requests

    /**
     * One bounded snapshot (about 77 rows) of a thread for its requests and latest conversation,
     * then interrupted. The detail screen re-reads it when the shell row changes, rather than
     * applying thread events.
     */
    suspend fun threadSnapshot(threadId: String, timelineLimit: Int = 200): ThreadSnapshot {
        val payload = buildJsonObject {
            put("threadId", threadId)
            put("acceptBoundedSnapshot", true)
            put("requestCompletionMarker", true)
        }
        val snapshot = currentRpc().stream("orchestration.subscribeThread", payload)
            .first { (it as? JsonObject)?.str("kind") == "snapshot" } as JsonObject
        val projection = snapshot.obj("projection") ?: JsonObject(emptyMap())
        return ThreadSnapshot(
            Requests.fromProjection(threadId, projection),
            Timeline.fromProjection(projection, timelineLimit),
            historyCursor = snapshot.str("historyCursor"),
            hasOlder = snapshot.bool("hasMoreHistory") == true,
            modelSelection = ModelChoice.parse(projection.obj("thread")?.get("modelSelection")),
            runtimeMode = projection.obj("thread")?.str("runtimeMode"),
            canSwitchProvider = Handoff.supported(projection),
            canSteer = Steering.supported(projection),
            subagents = Subagents.fromProjection(projection),
        )
    }

    /**
     * The page of turn items just before [cursor]. Pages with nothing the watch shows (only
     * reasoning, say) are skipped so a tap always adds something, a few pages at most.
     */
    suspend fun olderHistory(threadId: String, cursor: String): HistoryPage {
        var next: String? = cursor
        var entries = emptyList<TimelineEntry>()
        var hasMore = true
        repeat(MAX_EMPTY_PAGES) {
            val from = next ?: return@repeat
            val page = auth.historyPage(onRoute(), freshSession(), threadId, from)
            entries = Timeline.fromProjectedItems(page.arr("items")?.objects().orEmpty()) + entries
            val advanced = page.str("nextCursor")?.takeIf { it != from }
            hasMore = page.bool("hasMoreHistory") == true && advanced != null
            next = advanced
            if (entries.isNotEmpty() || !hasMore) return HistoryPage(entries, next, hasMore)
        }
        return HistoryPage(entries, next, hasMore)
    }

    private val olderSettledLock = Mutex()

    /**
     * Reads the next page of settled threads the shell left out (`getOlderSettledThreads`, newest
     * settle first) into the Settled shelf. Returns false when there was nothing left to read.
     */
    suspend fun loadOlderSettled(limit: Int = OLDER_SETTLED_PAGE): Boolean = olderSettledLock.withLock {
        val shell = _state.value.shell
        val settledAt = shell.olderSettledAt ?: return@withLock false
        if (shell.olderSettledCount <= 0) return@withLock false
        val page = currentRpc().call(
            Commands.OLDER_SETTLED,
            buildJsonObject {
                putJsonObject("before") {
                    put("settledAt", settledAt)
                    shell.olderSettledAfterId?.let { put("threadId", it) }
                }
                put("limit", limit)
            },
        ) as? JsonObject ?: return@withLock false
        val rows = page.arr("threads")?.objects().orEmpty().mapNotNull { ThreadRow.parse(it, "active") }
        val left = shell.olderSettledCount - rows.count { it.id !in shell.threads }
        _state.update { it.copy(shell = it.shell.withOlderSettledPage(rows, if (rows.size < limit) 0 else left.coerceAtLeast(0))) }
        rows.isNotEmpty()
    }

    private val voice by lazy { VoiceClient(auth) }

    @Volatile private var voiceChecked: Pair<Long, VoiceDestination?>? = null

    /**
     * Where this server would transcribe a recording, or null when it has no speech setup. Every
     * text field asks before showing its mic, so the answer is kept for a while (shorter when no).
     */
    suspend fun voiceDestination(): VoiceDestination? {
        val now = System.currentTimeMillis()
        voiceChecked?.let { (at, found) -> if (now - at < if (found != null) 10 * 60_000 else 60_000) return found }
        return voice.destination(onRoute(), freshSession()).also { voiceChecked = now to it }
    }

    suspend fun transcribe(destination: VoiceDestination, pcm16: ShortArray, request: VoiceRequest? = null): String =
        voice.transcribe(onRoute(), freshSession(), destination, pcm16, request)

    suspend fun cleanupTranscript(text: String, request: VoiceRequest? = null): String = voice.cleanup(onRoute(), freshSession(), text, request)

    private fun currentRpc(): RpcSession = rpc?.takeIf { !it.closed.isCompleted } ?: throw NotConnectedException()

    private suspend fun runLoop() {
        var attempt = 0
        while (true) {
            _state.update { it.copy(status = ConnectionStatus.Connecting) }
            val startedAt = clock()
            try {
                connectOnce()
                _state.update { it.copy(status = ConnectionStatus.Offline, lastError = null) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: AuthException) {
                when (e.failure) {
                    AuthFailure.InvalidCredential, AuthFailure.WrongEnvironment -> return setTerminal(ConnectionStatus.AuthExpired, e.message)
                    AuthFailure.Incompatible -> return setTerminal(ConnectionStatus.Incompatible, e.message)
                    else -> _state.update { it.copy(status = ConnectionStatus.Offline, lastError = e.message) }
                }
            } catch (e: Exception) {
                _state.update { it.copy(status = ConnectionStatus.Offline, lastError = e.message ?: e::class.simpleName) }
            }
            rpc = null
            if (clock() - startedAt > STABLE_MS) attempt = 0
            delay(backoff(attempt++))
        }
    }

    private fun setTerminal(status: ConnectionStatus, message: String?) {
        rpc = null
        _state.update { it.copy(status = status, lastError = message) }
    }

    /**
     * Tries every route at once and keeps the best one that answers as this environment: a nearby
     * address when it answers, otherwise the first remote one after a short grace period.
     */
    private suspend fun selectRoute(): String = coroutineScope {
        val routes = session.routes
        if (routes.size == 1) {
            prepareRoute(routes[0])
            return@coroutineScope routes[0]
        }
        val results = Channel<Pair<Int, Boolean>>(routes.size)
        val probes = routes.mapIndexed { index, url ->
            launch {
                val ok = runCatching {
                    prepareRoute(url)
                    auth.probe(url) == session.environmentId
                }.getOrDefault(false)
                results.send(index to ok)
            }
        }
        var best: Int? = null
        var pending = routes.size
        var graceEnd: TimeSource.Monotonic.ValueTimeMark? = null
        while (pending > 0 && best != 0) {
            val result = if (graceEnd == null) {
                results.receive()
            } else {
                val left = -graceEnd.elapsedNow()
                if (!left.isPositive()) break
                withTimeoutOrNull(left) { results.receive() } ?: break
            }
            pending--
            if (result.second && (best == null || result.first < best)) {
                best = result.first
                if (graceEnd == null) graceEnd = TimeSource.Monotonic.markNow() + ROUTE_GRACE
            }
        }
        probes.forEach { it.cancel() }
        routes.getOrNull(best ?: -1) ?: throw AuthException(AuthFailure.Network, "No address answered")
    }

    private fun onRoute(): StoredSession = session.copy(baseUrl = activeUrl)

    private suspend fun connectOnce() {
        activeUrl = selectRoute()
        val signer = freshSession()
        val ticket = try {
            auth.webSocketTicket(onRoute(), signer)
        } catch (e: AuthException) {
            if (e.failure != AuthFailure.InvalidCredential) throw e
            // A token the server just expired: renew once, then give up.
            auth.webSocketTicket(onRoute(), renew(force = true))
        }
        val (url, _) = auth.webSocketUrl(onRoute(), ticket, signer)
        val transport = try {
            openTransport(url)
        } catch (e: SocketHttpException) {
            throw when (e.status) {
                401, 403 -> AuthException(AuthFailure.InvalidCredential, "Socket rejected")
                426 -> AuthException(AuthFailure.Incompatible, "Socket rejected protocol")
                else -> e
            }
        }
        coroutineScope {
            val rpcSession = RpcSession(transport, this, clock = clock)
            rpcSession.start()
            rpc = rpcSession
            launch { runCatching { rpcSession.stream("subscribeServerConfig", JsonObject(emptyMap())).collect(::applyConfig) } }
            launch {
                runCatching {
                    rpcSession.stream("orchestration.subscribeShell", shellInput()).collect { item ->
                        val obj = item as? JsonObject ?: return@collect
                        _state.update { current ->
                            val shell = current.shell.apply(obj)
                            val live = obj.str("kind") == "synchronized" || (current.status == ConnectionStatus.Live)
                            current.copy(
                                shell = shell,
                                status = if (live) ConnectionStatus.Live else current.status,
                                lastLiveAtMs = if (live) clock() else current.lastLiveAtMs,
                                lastError = null,
                                routeUrl = activeUrl,
                            )
                        }
                    }
                }
            }
            launch { renewWhileLive() }
            launch { runCatching { auth.tunnelHostname(onRoute(), freshSession())?.let { learnRoutes(listOf("https://$it")) } } }
            val cause = rpcSession.closed.await()
            coroutineContext.cancelChildren()
            if (cause != null) throw (cause as? Exception ?: Exception(cause))
        }
    }

    private fun shellInput() = buildJsonObject {
        val shell = _state.value.shell
        if (shell.hasSnapshot) put("afterSequence", shell.sequence)
        put("omitIdleSubagents", true)
        put("omitOlderSettled", true)
        put("requestCompletionMarker", true)
    }

    private fun applyConfig(event: JsonElement) {
        val obj = event as? JsonObject ?: return
        val settings = when (obj.str("type")) {
            "snapshot" -> obj.obj("config")?.obj("settings")
            "settingsUpdated" -> obj.obj("payload")?.let { it.obj("settings") ?: it }
            else -> null
        }
        val capabilities = obj.obj("config")?.obj("environment")?.obj("capabilities")
        obj.obj("config")?.get("directEndpoints")?.let { it as? JsonArray }
            ?.mapNotNull { (it as? JsonObject)?.str("httpBaseUrl") }
            ?.takeIf { it.isNotEmpty() }
            ?.let { found -> scope.launch { runCatching { learnRoutes(found) } } }
        val providers = when (obj.str("type")) {
            "snapshot" -> obj.obj("config")?.get("providers") as? JsonArray
            "providerStatuses" -> obj.obj("payload")?.get("providers") as? JsonArray
            else -> null
        }
        _state.update { current ->
            val prev = current.settings
            val catalog = if (providers == null && settings == null) prev.catalog else buildJsonObject {
                (providers ?: prev.catalog?.get("providers"))?.let { put("providers", it) }
                (settings ?: prev.catalog?.get("settings"))?.let { put("settings", it) }
            }
            current.copy(
                label = obj.obj("config")?.obj("environment")?.str("label") ?: current.label,
                settings = ServerSettingsView(
                    fallbackModelSelection = settings?.get("fallbackModelSelection") ?: prev.fallbackModelSelection,
                    snoozePresets = if (settings != null) SnoozePreset.parseList(settings) else prev.snoozePresets,
                    threadStop = capabilities?.bool("threadStop") ?: prev.threadStop,
                    shellThreadFamilies = capabilities?.bool("shellThreadFamilies") ?: prev.shellThreadFamilies,
                    shellOlderSettled = capabilities?.bool("shellOlderSettled") ?: prev.shellOlderSettled,
                    scratchWorkspaceRoot = if (obj.str("type") == "snapshot") obj.obj("config")?.str("scratchWorkspaceRoot") else prev.scratchWorkspaceRoot,
                    catalog = catalog,
                    defaultRuntimeMode = settings?.str("defaultRuntimeMode") ?: prev.defaultRuntimeMode,
                ),
            )
        }
    }

    private suspend fun renewWhileLive() {
        while (true) {
            if (!session.isDpop) return
            val wait = session.expiresAtEpochMs - RENEW_AHEAD_MS - clock()
            if (wait > 0) delay(wait)
            runCatching { renew(force = true) }.onFailure { delay(30_000) }
        }
    }

    /** Returns the signer for the current session, renewing first when the token is (nearly) expired. */
    private suspend fun freshSession(): DpopSigner? {
        val current = session
        if (!current.isDpop) {
            if (current.expiresAtEpochMs <= clock()) throw AuthException(AuthFailure.InvalidCredential, "Session expired")
            return null
        }
        return if (current.expiresAtEpochMs - RENEW_AHEAD_MS <= clock()) renew(force = false) else signerFor(current)
    }

    private suspend fun renew(force: Boolean): DpopSigner = renewLock.withLock {
        val current = session
        val signer = signerFor(current)
        if (!current.isDpop) throw AuthException(AuthFailure.InvalidCredential, "Bearer sessions cannot renew")
        if (!force && current.expiresAtEpochMs - RENEW_AHEAD_MS > clock()) return signer
        val grant = auth.renew(activeUrl, current.accessToken, signer, clock())
        val renewed = current.copy(accessToken = grant.accessToken, expiresAtEpochMs = grant.expiresAtEpochMs, tokenType = grant.tokenType)
        session = renewed
        saver.save(renewed)
        signer
    }

    /** Saves addresses the environment reported for itself; each is still verified before use. */
    private suspend fun learnRoutes(found: List<String>) = renewLock.withLock {
        val current = session
        val known = current.routes.toSet()
        val added = found.map(Routes::normalize).filter { it !in known && Routes.allowed(it, current.pairedOverHttps) }.distinct()
        if (added.isEmpty()) return@withLock
        val next = current.copy(alternateUrls = (current.alternateUrls + added).distinct().takeLast(MAX_ALTERNATES))
        session = next
        saver.save(next)
    }

    private fun signerFor(session: StoredSession): DpopSigner =
        session.dpopKeyAlias?.let(signers::signer) ?: throw AuthException(AuthFailure.InvalidCredential, "DPoP key missing")

    private fun backoff(attempt: Int): Long {
        val base = minOf(MAX_BACKOFF_MS, 1_000L shl minOf(attempt, 5))
        return (base * (0.8 + random.nextDouble() * 0.4)).toLong()
    }

    companion object {
        const val RENEW_AHEAD_MS = 60_000L
        const val STABLE_MS = 30_000L
        const val MAX_BACKOFF_MS = 30_000L
        const val MAX_ALTERNATES = 6
        const val MAX_EMPTY_PAGES = 4
        const val OLDER_SETTLED_PAGE = 50
        val ROUTE_GRACE = 1_500.milliseconds
    }
}
