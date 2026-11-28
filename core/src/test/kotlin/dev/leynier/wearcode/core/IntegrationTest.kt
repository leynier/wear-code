package dev.leynier.wearcode.core

import dev.leynier.wearcode.core.auth.AuthClient
import dev.leynier.wearcode.core.auth.DpopKeyFactory
import dev.leynier.wearcode.core.auth.DpopProof
import dev.leynier.wearcode.core.auth.DpopSigner
import dev.leynier.wearcode.core.auth.PairingService
import dev.leynier.wearcode.core.auth.PairingTarget
import dev.leynier.wearcode.core.client.ConnectionStatus
import dev.leynier.wearcode.core.client.EnvironmentClient
import dev.leynier.wearcode.core.domain.Commands
import dev.leynier.wearcode.core.domain.NewTask
import dev.leynier.wearcode.core.domain.PendingRequest
import dev.leynier.wearcode.core.domain.ThreadList
import dev.leynier.wearcode.core.domain.ThreadRow
import dev.leynier.wearcode.core.domain.ThreadStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import org.junit.Assume.assumeTrue
import java.io.File
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Runs only against a live T3 Code dev server:
 * `WEARCODE_IT_URL=http://127.0.0.1:14045 WEARCODE_IT_CODES=/path/to/codes ./gradlew :core:test --tests '*IntegrationTest*'`
 * where the codes file holds fresh pairing codes, one per line (`t3 pair`). Uses the Replay
 * provider's `approval` and `question` scenarios, so it never calls a paid model.
 */
class IntegrationTest {
    private val baseUrl = System.getenv("WEARCODE_IT_URL")
    private val codes = System.getenv("WEARCODE_IT_CODES")?.let { File(it).readLines().map(String::trim).filter(String::isNotEmpty) }.orEmpty()

    private class MemoryKeys : DpopKeyFactory {
        val keys = ConcurrentHashMap<String, DpopSigner>()
        override fun create(alias: String): DpopSigner = JcaSigner().also { keys[alias] = it }
    }

    private class JcaSigner : DpopSigner {
        private val pair = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
        private val point = (pair.public as ECPublicKey).w
        override val publicX = DpopProof.toFixed(point.affineX.toByteArray())
        override val publicY = DpopProof.toFixed(point.affineY.toByteArray())
        override fun signDer(data: ByteArray): ByteArray = Signature.getInstance("SHA256withECDSA").run { initSign(pair.private); update(data); sign() }
    }

    @Test
    fun endToEndAgainstDevServer(): Unit = runBlocking {
        assumeTrue("WEARCODE_IT_URL and WEARCODE_IT_CODES not set", baseUrl != null && codes.isNotEmpty())
        val http = OkHttpClient()
        val keys = MemoryKeys()
        val auth = AuthClient(http)

        // F1: pairing with DPoP, then renewal in place.
        val session = PairingService(auth, keys).pair(PairingTarget(baseUrl!!, codes.first()))
        assertEquals("DPoP", session.tokenType, "server advertises accessTokenRenewal, so the watch should get DPoP")
        val signer = keys.keys[session.dpopKeyAlias]!!
        val renewed = auth.renew(session.baseUrl, session.accessToken, signer)
        assertTrue(renewed.accessToken.isNotEmpty())
        val live = session.copy(accessToken = renewed.accessToken, expiresAtEpochMs = renewed.expiresAtEpochMs)

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val client = EnvironmentClient(live, null, http, { keys.keys[it] }, { }, scope)
        try {
            client.start()
            // F2/F14: socket, config and shell over the real protocol.
            val state = withTimeout(30_000) { client.state.first { it.status == ConnectionStatus.Live } }
            assertTrue(state.shell.hasSnapshot)
            println("IT shell: ${state.shell.threads.size} threads, ${state.shell.projects.size} projects, threadStop=${state.settings.threadStop}")
            val project = NewTask.recentProjects(state.shell).firstOrNull()
            assertNotNull(project, "dev server needs at least one project")

            // F10: launch a thread on the Replay provider's approval scenario.
            val approvalThread = launch(client, project.id, "approval")
            val approvalRow = awaitRow(client, approvalThread) { it.pendingRequest?.isApproval == true }
            assertEquals(ThreadStatus.Approval, ThreadList.status(approvalRow))

            // F3/F4: read the request from a bounded thread snapshot and approve it.
            val approval = client.pendingRequests(approvalThread).filterIsInstance<PendingRequest.Approval>().single()
            println("IT approval: kind=${approval.requestKind} options=${approval.options?.map { it.decision }} prompt=${approval.prompt?.take(60)}")
            client.dispatch(Commands.respondApproval(approvalThread, approval.requestId, "accept"))
            awaitRow(client, approvalThread) { it.pendingRequest == null }

            // F5: question scenario, answered with its first option.
            val questionThread = launch(client, project.id, "question")
            awaitRow(client, questionThread) { it.pendingRequest?.isUserInput == true }
            val question = client.pendingRequests(questionThread).filterIsInstance<PendingRequest.UserInput>().single()
            println("IT question: ${question.questions.map { it.question.take(40) + " " + it.options.map { o -> o.answer } }}")
            val answers = question.questions.associate { q -> q.id to listOf(q.options.firstOrNull()?.answer ?: "yes") }
            client.dispatch(Commands.answerQuestions(questionThread, question.requestId, answers, question.questions.filter { it.multiSelect }.map { it.id }.toSet()))
            awaitRow(client, questionThread) { it.pendingRequest == null }

            // F6: follow-up message.
            client.dispatch(Commands.sendMessage(questionThread, "gracias"))

            // F8: snooze and undo; F9: archive and undo.
            client.dispatch(Commands.snooze(approvalThread, Instant.now().plusSeconds(3600)))
            awaitRow(client, approvalThread) { it.snoozedUntil != null }
            client.dispatch(Commands.unsnooze(approvalThread))
            awaitRow(client, approvalThread) { it.snoozedUntil == null }
            client.dispatch(Commands.archive(approvalThread))
            // The active shell drops archived rows (or moves them to the archive location).
            withTimeout(60_000) { client.state.first { s -> s.shell.threads[approvalThread].let { it == null || it.archivedAt != null || it.location == "archive" } } }
            client.dispatch(Commands.unarchive(approvalThread))
            awaitRow(client, approvalThread) { it.archivedAt == null && it.location == "active" }

            // Clean up the test threads on the isolated dev server.
            client.dispatch(Commands.archive(approvalThread))
            client.dispatch(Commands.archive(questionThread))
        } finally {
            client.stop()
            scope.cancel()
        }
    }

    private suspend fun launch(client: EnvironmentClient, projectId: String, scenario: String): String {
        val project = client.state.value.shell.projects.getValue(projectId)
        val model = buildJsonObject {
            put("instanceId", "devReplay")
            put("model", scenario)
        }
        val plan = NewTask.plan(project, "IT $scenario", model, "approval-required", worktree = false)
        client.launchThread(Commands.launchThread(plan))
        return plan.threadId
    }

    private suspend fun awaitRow(client: EnvironmentClient, threadId: String, predicate: (ThreadRow) -> Boolean): ThreadRow =
        withTimeout(60_000) {
            client.state.first { state -> state.shell.threads[threadId]?.let(predicate) == true }.shell.threads.getValue(threadId)
        }
}
