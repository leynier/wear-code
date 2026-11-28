package dev.leynier.wearcode.core

import dev.leynier.wearcode.core.auth.AuthClient
import dev.leynier.wearcode.core.auth.StoredSession
import dev.leynier.wearcode.core.client.ConnectionStatus
import dev.leynier.wearcode.core.client.EnvironmentClient
import dev.leynier.wearcode.core.domain.Commands
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import org.junit.Assume.assumeTrue
import java.io.File
import kotlin.test.Test

/** Dev-server helper: stops and archives every listed thread so a demo starts clean. Never run against a real server. */
class DemoResetTest {
    @Test
    fun archiveEverything(): Unit = runBlocking {
        val url = System.getenv("WEARCODE_IT_URL")
        val code = System.getenv("WEARCODE_RESET_CODE")?.let { File(it).readText().trim() }
        assumeTrue(url != null && !code.isNullOrEmpty())
        val http = OkHttpClient()
        val grant = AuthClient(http).exchange(url!!, code!!, null)
        val session = StoredSession("x", "x", url, false, grant.tokenType, grant.accessToken, grant.expiresAtEpochMs)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val client = EnvironmentClient(session, null, http, { null }, { }, scope)
        client.start()
        val state = withTimeout(30_000) { client.state.first { it.status == ConnectionStatus.Live } }
        for (row in state.shell.threads.values.filter { it.isListed && it.archivedAt == null }) {
            Commands.stop(row, state.settings.threadStop)?.let { runCatching { client.dispatch(it) } }
            runCatching { client.dispatch(Commands.archive(row.id)) }
        }
        println("RESET archived ${state.shell.threads.size}")
        client.stop()
        scope.cancel()
    }
}
