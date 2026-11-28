package dev.leynier.wearcode.core

import dev.leynier.wearcode.core.auth.AuthClient
import dev.leynier.wearcode.core.auth.PairingService
import dev.leynier.wearcode.core.auth.PairingTarget
import dev.leynier.wearcode.core.rpc.OkHttpRpcTransport
import dev.leynier.wearcode.core.rpc.RpcSession
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import org.junit.Assume.assumeTrue
import java.io.File
import kotlin.test.Test

/** Diagnostic: prints what `subscribeShell` returns for a dev server. Same env vars as [IntegrationTest]. */
class ShellDumpTest {
    @Test
    fun dumpShell(): Unit = runBlocking {
        val url = System.getenv("WEARCODE_IT_URL")
        val code = System.getenv("WEARCODE_DUMP_CODE")?.let { File(it).readText().trim() }
        assumeTrue(url != null && !code.isNullOrEmpty())
        val http = OkHttpClient()
        val auth = AuthClient(http)
        val session = PairingService(auth) { error("bearer only") }.let {
            // Bearer keeps the diagnostic simple.
            val grant = auth.exchange(url!!, code!!, null)
            dev.leynier.wearcode.core.auth.StoredSession("x", "x", url, false, grant.tokenType, grant.accessToken, grant.expiresAtEpochMs)
        }
        val ticket = auth.webSocketTicket(session, null)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val rpc = RpcSession(OkHttpRpcTransport.open(http, auth.webSocketUrl(session, ticket, null).first), scope)
        rpc.start()
        for (omit in listOf(true, false)) {
            val payload = buildJsonObject {
                put("omitIdleSubagents", omit)
                put("omitOlderSettled", omit)
                put("requestCompletionMarker", true)
            }
            val items = withTimeoutOrNull(10_000) { rpc.stream("orchestration.subscribeShell", payload).take(2).toList() }.orEmpty()
            for (item in items.mapNotNull { it as? JsonObject }) {
                val snapshot = item.obj("snapshot") ?: continue
                println("DUMP omit=$omit threads=${snapshot.arr("threads")?.size} archived=${snapshot.arr("archivedThreads")?.size} olderSettled=${snapshot["olderSettled"].toString().take(300)}")
                snapshot.arr("threads")?.objects()?.forEach { t ->
                    println("DUMP   ${t.str("id")?.take(14)} status=${t.str("status")} settledAt=${t.str("settledAt")} pending=${t.obj("pendingRuntimeRequest")?.str("kind")} lineage=${t.obj("lineage")}")
                }
            }
        }
        rpc.close()
        val client = dev.leynier.wearcode.core.client.EnvironmentClient(session, null, http, { null }, { }, scope)
        client.start()
        val states = mutableListOf<String>()
        val job = scope.launch {
            client.state.collect { st -> states += "status=${st.status} threads=${st.shell.threads.size} seq=${st.shell.sequence} sync=${st.shell.synchronized}" }
        }
        kotlinx.coroutines.delay(6_000)
        job.cancel()
        states.distinct().forEach { println("DUMP state $it") }
        val built = dev.leynier.wearcode.core.domain.ThreadList.build(client.state.value.shell, java.time.Instant.now())
        println("DUMP built=${built.map { it.id.take(12) + ":" + it.status }}")
        client.stop()
        scope.cancel()
    }
}
