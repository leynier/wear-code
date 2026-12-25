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
import java.io.FileNotFoundException
import javax.crypto.AEADBadTagException

/** Sessions are encrypted with a Keystore AES key; nothing secret is written in clear text. */
class SessionStore internal constructor(
    /** Returns null when nothing was saved yet. */
    private val read: () -> ByteArray?,
    private val write: (ByteArray) -> Unit,
    private val decrypt: (ByteArray) -> ByteArray,
    private val encrypt: (ByteArray) -> ByteArray,
) {
    private val lock = Mutex()

    /** What the file holds, once it was read or written. */
    private var saved: List<StoredSession>? = null

    constructor(context: Context) : this(AtomicFile(File(context.noBackupFilesDir, "sessions.bin")))

    private constructor(file: AtomicFile) : this(
        read = {
            try {
                file.readFully()
            } catch (e: FileNotFoundException) {
                // Also thrown for a file that exists but cannot be opened now.
                if (file.baseFile.exists()) throw e else null
            }
        },
        write = { bytes ->
            val out = file.startWrite()
            try {
                out.write(bytes)
                file.finishWrite(out)
            } catch (e: Exception) {
                file.failWrite(out)
                throw e
            }
        },
        decrypt = KeystoreKeys::decrypt,
        encrypt = KeystoreKeys::encrypt,
    )

    suspend fun load(): List<StoredSession> = withContext(Dispatchers.IO) {
        lock.withLock { runCatching { current() }.getOrDefault(emptyList()) }
    }

    suspend fun upsert(session: StoredSession) = update { list -> list.filterNot { it.environmentId == session.environmentId } + session }

    suspend fun remove(environmentId: String) = update { list -> list.filterNot { it.environmentId == environmentId } }

    private suspend fun update(transform: (List<StoredSession>) -> List<StoredSession>) = withContext(Dispatchers.IO) {
        lock.withLock {
            val next = transform(current())
            write(encrypt(T3Json.encodeToString(ListSerializer(StoredSession.serializer()), next).encodeToByteArray()))
            saved = next
        }
    }

    /**
     * Throws when the file cannot be read now (Keystore or I/O failure): saving over it would erase every
     * other server. Data that can never be read again counts as empty, so the watch can still be paired.
     */
    private fun current(): List<StoredSession> = saved ?: decode(read()).also { saved = it }

    private fun decode(data: ByteArray?): List<StoredSession> {
        if (data == null) return emptyList()
        return try {
            T3Json.decodeFromString(ListSerializer(StoredSession.serializer()), decrypt(data).decodeToString())
        } catch (_: AEADBadTagException) {
            emptyList() // Encrypted with a key that is gone.
        } catch (_: IllegalArgumentException) {
            emptyList() // Truncated data or invalid JSON.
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
