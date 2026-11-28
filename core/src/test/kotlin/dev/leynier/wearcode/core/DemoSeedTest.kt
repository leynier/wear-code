package dev.leynier.wearcode.core

import dev.leynier.wearcode.core.auth.AuthClient
import dev.leynier.wearcode.core.auth.StoredSession
import dev.leynier.wearcode.core.client.ConnectionStatus
import dev.leynier.wearcode.core.client.EnvironmentClient
import dev.leynier.wearcode.core.domain.Commands
import dev.leynier.wearcode.core.domain.NewTask
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import org.junit.Assume.assumeTrue
import java.io.File
import java.time.Instant
import java.time.temporal.ChronoUnit
import kotlin.test.Test

/**
 * Dev-server helper for recordings: fills an empty T3 Code dev server with made-up projects and
 * Replay threads in every state the watch shows. Never run against a real server.
 *
 * `WEARCODE_IT_URL=http://127.0.0.1:<port> WEARCODE_SEED_CODE=/path/to/code ./gradlew :core:test --tests '*DemoSeedTest*'`
 */
class DemoSeedTest {
    private data class Seed(val project: String, val text: String, val scenario: String, val after: String = "")

    private val seeds = listOf(
        Seed("infra", "Why is CI flaky on main?", "wear-report", after = "pin"),
        Seed("checkout-api", "Add rate limiting to checkout", "wear-approval"),
        Seed("web-dashboard", "Add charts to the dashboard", "wear-question"),
        Seed("mobile-app", "Fix the crash when rotating the order screen", "multi-turn"),
        Seed("checkout-api", "Upgrade Kotlin and Ktor", "bench-stream"),
        Seed("infra", "Plan the move to Postgres 18", "todo-list", after = "snooze"),
        Seed("web-dashboard", "Update the pricing page copy", "multi-turn", after = "settle"),
        Seed("mobile-app", "Write the beta release notes", "multi-turn", after = "settle"),
    )

    @Test
    fun seed(): Unit = runBlocking {
        val url = System.getenv("WEARCODE_IT_URL")
        val code = System.getenv("WEARCODE_SEED_CODE")?.let { File(it).readText().trim() }
        assumeTrue(url != null && !code.isNullOrEmpty())
        val http = OkHttpClient()
        val grant = AuthClient(http).exchange(url!!, code!!, null)
        val session = StoredSession("seed", "seed", url, false, grant.tokenType, grant.accessToken, grant.expiresAtEpochMs)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val client = EnvironmentClient(session, null, http, { null }, { }, scope)
        client.start()
        withTimeout(30_000) { client.state.first { it.status == ConnectionStatus.Live } }

        // WEARCODE_SEED_ONLY=<scenario> launches just that one again (to re-record a pending request).
        val only = System.getenv("WEARCODE_SEED_ONLY")
        val seeds = if (only == null) seeds else seeds.filter { it.scenario == only }
        val existing = client.state.value.shell.projects.values.associateBy { it.title }
        val projects = seeds.map { it.project }.distinct().associateWith { name ->
            existing[name]?.id ?: (client.rpcCall("projects.createNew", buildJsonObject { put("name", name) }) as JsonObject)["projectId"]!!.jsonPrimitive.content
        }
        withTimeout(30_000) { client.state.first { s -> projects.values.all { it in s.shell.projects } } }

        val launched = mutableListOf<Pair<Seed, String>>()
        for (seed in seeds) {
            val project = client.state.value.shell.projects.getValue(projects.getValue(seed.project))
            val model = buildJsonObject {
                put("instanceId", "devReplay")
                put("model", seed.scenario)
            }
            val plan = NewTask.plan(project, seed.text, model, "approval-required", worktree = false)
            // A seeded title, so no real text model is asked to write one.
            val launch = JsonObject(Commands.launchThread(plan) + ("generateTitle" to JsonPrimitive(false)))
            client.launchThread(launch)
            launched += seed to plan.threadId
            delay(1_500)
        }
        delay(15_000)
        for ((seed, threadId) in launched) {
            // A thread still running or waiting cannot settle yet; a demo can live without one shelf entry.
            runCatching {
                when (seed.after) {
                    "pin" -> client.dispatch(Commands.pin(threadId))
                    "snooze" -> client.dispatch(Commands.snooze(threadId, Instant.now().plus(3, ChronoUnit.HOURS)))
                    "settle" -> client.dispatch(Commands.settle(threadId))
                }
            }.onFailure { println("SEED ${seed.after} skipped for '${seed.text}': ${it.message}") }
        }
        println("SEED launched ${launched.size} threads in ${projects.size} projects")
        client.stop()
        scope.cancel()
    }
}
