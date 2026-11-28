package dev.leynier.wearcode.data

import android.content.ComponentName
import android.content.Context
import android.util.Log
import dev.leynier.wearcode.core.auth.Routes as NetRoutes
import androidx.wear.tiles.TileService
import androidx.wear.watchface.complications.datasource.ComplicationDataSourceUpdateRequester
import dev.leynier.wearcode.complication.AttentionComplicationService
import dev.leynier.wearcode.core.auth.AuthClient
import dev.leynier.wearcode.core.auth.PairingService
import dev.leynier.wearcode.core.auth.PairingTarget
import dev.leynier.wearcode.core.auth.StoredSession
import dev.leynier.wearcode.core.client.ConnectionStatus
import dev.leynier.wearcode.core.client.EnvironmentClient
import dev.leynier.wearcode.core.client.EnvironmentState
import dev.leynier.wearcode.core.domain.Summary
import dev.leynier.wearcode.core.domain.ThreadList
import dev.leynier.wearcode.tile.AgentsTileService
import dev.leynier.wearcode.widget.NeedsYouTileService
import dev.leynier.wearcode.widget.QuickActionsTileService
import dev.leynier.wearcode.widget.TopThreadComplicationService
import dev.leynier.wearcode.widget.WorkingComplicationService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.OkHttpClient
import java.time.Instant
import java.util.concurrent.TimeUnit

/** Owns every environment connection, their persistence and the Tile/Complication summary. */
@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
class Repository(
    private val context: Context,
    private val scope: CoroutineScope,
) {
    val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.SECONDS)
        .build()
    private val auth = AuthClient(http)
    private val pairing = PairingService(auth, KeystoreKeys)
    private val sessions = SessionStore(context)
    private val shells = ShellCache(context)
    private val localNetwork = LocalNetwork(context)
    val summaries = SummaryStore(context)

    private val clients = MutableStateFlow<Map<String, EnvironmentClient>>(emptyMap())
    private val lock = Mutex()
    private var foreground = false
    private var stopJob: Job? = null
    @Volatile private var loaded = false

    val environments: StateFlow<List<EnvironmentState>> = clients
        .flatMapLatest { map ->
            if (map.isEmpty()) flowOf(emptyList())
            else combine(map.values.map { it.state }) { states -> states.sortedBy { it.label.lowercase() } }
        }
        .stateIn(scope, SharingStarted.Eagerly, emptyList())

    /** Null until sessions load, so the UI can tell "no servers" from "not loaded yet". */
    val ready = MutableStateFlow(false)

    init {
        scope.launch {
            ensureLoaded()
            environments.debounce(1_000).collect { publishSummary(it) }
        }
        scope.launch {
            environments.map { list -> list.map { it.label to it.routeUrl?.let(NetRoutes::host) } }
                .distinctUntilChanged()
                .collect { Log.i(TAG, "connected via $it") }
        }
    }

    fun client(environmentId: String): EnvironmentClient? = clients.value[environmentId]

    suspend fun ensureLoaded() = lock.withLock {
        if (loaded) return@withLock
        val map = sessions.load().associate { session ->
            session.environmentId to newClient(session)
        }
        clients.value = map
        // The list is derived on another tick; without this the welcome screen flashes before it.
        environments.first { it.size == map.size }
        loaded = true
        ready.value = true
        if (foreground) map.values.forEach { it.start() }
    }

    private suspend fun newClient(session: StoredSession) = EnvironmentClient(
        session = session,
        cachedShell = shells.load(session.environmentId),
        http = http,
        signers = KeystoreKeys,
        saver = { renewed ->
            Log.i(TAG, "${renewed.label} routes: ${renewed.routes.map { NetRoutes.host(it) }}")
            sessions.upsert(renewed)
        },
        scope = scope,
        prepareRoute = { url -> if (LocalNetwork.isPrivate(url)) localNetwork.acquire(WIFI_TIMEOUT_MS) },
    )

    /** Pairs (or re-pairs) a server and starts its connection. */
    suspend fun pair(target: PairingTarget, expectedEnvironmentId: String? = null): StoredSession {
        ensureLoaded()
        if (LocalNetwork.isPrivate(target.baseUrl)) localNetwork.acquire()
        val session = try {
            pairing.pair(target, expectedEnvironmentId)
        } finally {
            if (!foreground) localNetwork.release()
        }
        val previous = clients.value[session.environmentId]
        previous?.stop()
        previous?.session?.dpopKeyAlias?.takeIf { it != session.dpopKeyAlias }?.let(KeystoreKeys::delete)
        sessions.upsert(session)
        val client = newClient(session)
        clients.value = clients.value + (session.environmentId to client)
        if (foreground) client.start()
        return session
    }

    suspend fun remove(environmentId: String) {
        val client = clients.value[environmentId] ?: return
        client.stop()
        clients.value = clients.value - environmentId
        sessions.remove(environmentId)
        shells.delete(environmentId)
        client.session.dpopKeyAlias?.let(KeystoreKeys::delete)
    }

    fun retry(environmentId: String) {
        clients.value[environmentId]?.let {
            it.stop()
            it.start()
        }
    }

    fun onForeground() {
        foreground = true
        stopJob?.cancel()
        scope.launch {
            ensureLoaded()
            clients.value.values.forEach { it.start() }
        }
    }

    /** A short grace period avoids reconnecting when the user glances away and back. */
    fun onBackground() {
        foreground = false
        stopJob?.cancel()
        stopJob = scope.launch {
            delay(10_000)
            if (foreground) return@launch
            clients.value.values.forEach { client ->
                client.stop()
                shells.save(client.state.value.environmentId, client.state.value.shell)
            }
            localNetwork.release()
        }
    }

    /** Background refresh for the Tile and Complication: connect, sync, persist, disconnect. */
    suspend fun refreshInBackground() {
        ensureLoaded()
        if (foreground) return
        clients.value.values.map { client ->
            scope.async {
                client.refreshOnce()
                shells.save(client.state.value.environmentId, client.state.value.shell)
            }
        }.awaitAll()
        if (!foreground) localNetwork.release()
        publishSummary(environments.value)
    }

    private companion object {
        /** Away from home the LAN probe fails, and the remote route wins after a short grace period anyway. */
        const val WIFI_TIMEOUT_MS = 6_000L
        const val TAG = "WearCode"
    }

    private fun publishSummary(states: List<EnvironmentState>) {
        val now = Instant.now()
        val previous = summaries.load()
        val anyData = states.any { it.shell.hasSnapshot }
        val summary = Summary.of(
            perEnvironment = states.map { it.environmentId to ThreadList.build(it.shell, now) },
            nowMs = states.mapNotNull { it.lastLiveAtMs }.maxOrNull() ?: previous.updatedAtEpochMs,
            online = states.count { it.status == ConnectionStatus.Live },
            total = states.size,
        )
        if (!anyData && states.isNotEmpty()) return
        if (summary.copy(updatedAtEpochMs = 0) == previous.copy(updatedAtEpochMs = 0) && summary.updatedAtEpochMs - previous.updatedAtEpochMs < 60_000) return
        summaries.save(summary)
        val tiles = TileService.getUpdater(context)
        listOf(AgentsTileService::class.java, NeedsYouTileService::class.java, QuickActionsTileService::class.java).forEach(tiles::requestUpdate)
        listOf(AttentionComplicationService::class.java, WorkingComplicationService::class.java, TopThreadComplicationService::class.java)
            .forEach { ComplicationDataSourceUpdateRequester.create(context, ComponentName(context, it)).requestUpdateAll() }
    }
}
