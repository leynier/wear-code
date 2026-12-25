package dev.leynier.wearcode.data

import dev.leynier.wearcode.core.auth.StoredSession
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.security.ProviderException
import javax.crypto.AEADBadTagException

class SessionStoreTest {
    private var file: ByteArray? = null
    private var readFailure: Exception? = null

    /** A new instance is a new app process. */
    private fun store() = SessionStore(
        read = { file },
        write = { file = it },
        decrypt = { data -> readFailure?.let { throw it } ?: data.reversedArray() },
        encrypt = { it.reversedArray() },
    )

    private fun session(id: String, token: String = "token") = StoredSession(
        environmentId = id,
        label = id,
        baseUrl = "https://$id.example.test",
        pairedOverHttps = true,
        tokenType = "Bearer",
        accessToken = token,
        expiresAtEpochMs = 0,
    )

    @Test
    fun `starts empty without a file`() = runBlocking {
        assertEquals(emptyList<StoredSession>(), store().load())
    }

    @Test
    fun `a failed read keeps the other servers`() = runBlocking {
        store().run { upsert(session("home")); upsert(session("work")) }
        val before = file
        val store = store()

        readFailure = ProviderException("Keystore busy")
        assertEquals(emptyList<StoredSession>(), store.load())
        assertThrows(ProviderException::class.java) { runBlocking { store.upsert(session("new")) } }
        assertArrayEquals(before, file)

        readFailure = null
        store.upsert(session("new"))
        assertEquals(listOf("home", "work", "new"), store().load().map { it.environmentId })
    }

    @Test
    fun `a renewal does not read the file again`() = runBlocking {
        store().run { upsert(session("home")); upsert(session("work")) }
        val store = store()
        store.load()

        readFailure = ProviderException("Keystore busy")
        store.upsert(session("work", token = "renewed"))

        readFailure = null
        assertEquals(listOf("home" to "token", "work" to "renewed"), store().load().map { it.environmentId to it.accessToken })
    }

    @Test
    fun `data that can never be read again does not block pairing`() = runBlocking {
        store().upsert(session("home"))

        readFailure = AEADBadTagException()
        store().upsert(session("new"))

        readFailure = null
        assertEquals(listOf("new"), store().load().map { it.environmentId })
    }
}
