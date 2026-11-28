package dev.leynier.wearcode.data

import android.content.Context
import android.util.AtomicFile
import dev.leynier.wearcode.core.T3Json
import dev.leynier.wearcode.core.auth.StoredSession
import dev.leynier.wearcode.core.domain.ShellState
import dev.leynier.wearcode.core.domain.Summary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import java.io.File

/** Sessions are encrypted with a Keystore AES key; nothing secret is written in clear text. */
class SessionStore(context: Context) {
    private val file = AtomicFile(File(context.noBackupFilesDir, "sessions.bin"))
    private val lock = Mutex()

    suspend fun load(): List<StoredSession> = withContext(Dispatchers.IO) {
        lock.withLock {
            runCatching {
                val plain = KeystoreKeys.decrypt(file.readFully())
                T3Json.decodeFromString(ListSerializer(StoredSession.serializer()), plain.decodeToString())
            }.getOrDefault(emptyList())
        }
    }

    suspend fun upsert(session: StoredSession) = update { list -> list.filterNot { it.environmentId == session.environmentId } + session }

    suspend fun remove(environmentId: String) = update { list -> list.filterNot { it.environmentId == environmentId } }

    private suspend fun update(transform: (List<StoredSession>) -> List<StoredSession>) = withContext(Dispatchers.IO) {
        lock.withLock {
            val current = runCatching {
                T3Json.decodeFromString(ListSerializer(StoredSession.serializer()), KeystoreKeys.decrypt(file.readFully()).decodeToString())
            }.getOrDefault(emptyList())
            val next = transform(current)
            val bytes = KeystoreKeys.encrypt(T3Json.encodeToString(ListSerializer(StoredSession.serializer()), next).encodeToByteArray())
            val out = file.startWrite()
            try {
                out.write(bytes)
                file.finishWrite(out)
            } catch (e: Exception) {
                file.failWrite(out)
                throw e
            }
        }
    }
}

/**
 * Per-environment shell cache: lets the app show data at once and resume with `afterSequence`.
 * Bump the file version whenever [ShellState] decoding changes meaning: a resumed cursor never
 * re-sends rows a bad cache lost.
 */
class ShellCache(private val context: Context) {
    private fun file(environmentId: String) = AtomicFile(File(context.noBackupFilesDir, "shell-v3-${environmentId.filter { it.isLetterOrDigit() || it == '-' }}.json"))

    suspend fun load(environmentId: String): ShellState? = withContext(Dispatchers.IO) {
        runCatching { T3Json.decodeFromString(ShellState.serializer(), file(environmentId).readFully().decodeToString()) }.getOrNull()
    }

    suspend fun save(environmentId: String, state: ShellState) = withContext(Dispatchers.IO) {
        if (!state.hasSnapshot) return@withContext
        writeAtomic(file(environmentId), T3Json.encodeToString(ShellState.serializer(), state.copy(synchronized = false)).encodeToByteArray())
    }

    suspend fun delete(environmentId: String) = withContext(Dispatchers.IO) { file(environmentId).delete() }
}

/** What the Tile and Complication read; they run in their own service and never open sockets. */
class SummaryStore(private val context: Context) {
    private val file get() = AtomicFile(File(context.noBackupFilesDir, "summary.json"))

    fun load(): Summary = runCatching { T3Json.decodeFromString(Summary.serializer(), file.readFully().decodeToString()) }.getOrDefault(Summary.Empty)

    fun save(summary: Summary) = writeAtomic(file, T3Json.encodeToString(Summary.serializer(), summary).encodeToByteArray())
}

private fun writeAtomic(file: AtomicFile, bytes: ByteArray) {
    val out = file.startWrite()
    try {
        out.write(bytes)
        file.finishWrite(out)
    } catch (e: Exception) {
        file.failWrite(out)
    }
}
