package dev.leynier.wearcode.core.auth

import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RoutesTest {
    private fun session(baseUrl: String, vararg alternates: String) = StoredSession(
        environmentId = "env",
        label = "Home",
        baseUrl = baseUrl,
        pairedOverHttps = baseUrl.startsWith("https://"),
        tokenType = "DPoP",
        accessToken = "t",
        expiresAtEpochMs = 0,
        alternateUrls = alternates.toList(),
    )

    @Test fun lanPairingAddsTunnelAfterLan() {
        val routes = session("http://192.168.1.50:3773", "https://prod-1.t3coderelay.com").routes
        assertEquals(listOf("http://192.168.1.50:3773", "https://prod-1.t3coderelay.com"), routes)
    }

    @Test fun nearbyAddressesComeFirst() {
        val routes = session("https://prod-1.t3coderelay.com", "https://other.example").routes
        assertEquals("https://prod-1.t3coderelay.com", routes.first())
        val mixed = session("http://10.0.0.2:3773", "https://prod-1.t3coderelay.com", "http://192.168.1.50:3773").routes
        assertEquals(listOf("http://10.0.0.2:3773", "http://192.168.1.50:3773", "https://prod-1.t3coderelay.com"), mixed)
    }

    @Test fun httpsSessionsNeverDowngrade() {
        val routes = session("https://prod-1.t3coderelay.com", "http://192.168.1.50:3773").routes
        assertEquals(listOf("https://prod-1.t3coderelay.com"), routes)
    }

    @Test fun loopbackIsNeverLearned() {
        assertFalse(Routes.allowed("http://127.0.0.1:3773", pairedOverHttps = false))
        assertTrue(Routes.allowed("http://192.168.1.50:3773", pairedOverHttps = false))
    }

    @Test fun classifiesHosts() {
        assertTrue(Routes.isConnect("https://prod-0123456789abcdef.t3coderelay.com"))
        assertTrue(Routes.isPrivate("http://100.64.0.20:3773"))
        assertFalse(Routes.isPrivate("https://prod-1.t3coderelay.com"))
    }

    @Test fun probeReadsEnvironmentId(): Unit = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse.Builder().body("""{"environmentId":"env-1"}""").build())
            server.start()
            val auth = AuthClient(OkHttpClient())
            assertEquals("env-1", auth.probe(server.url("/").toString().trimEnd('/')))
        }
    }

    @Test fun probeGivesUpOnSilentHost(): Unit = runBlocking {
        // TEST-NET-1 never answers, so this checks the timeout rather than a refusal.
        assertNull(AuthClient(OkHttpClient()).probe("http://192.0.2.1:3773", timeoutMs = 500))
    }
}
