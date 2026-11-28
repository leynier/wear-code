package dev.leynier.wearcode.core.domain

import kotlinx.serialization.Serializable
import java.net.URLEncoder

/** What the Tile and Complication render; persisted so they work without a live connection. */
@Serializable
data class Summary(
    val needsUser: Int,
    val working: Int,
    val top: List<SummaryThread>,
    val updatedAtEpochMs: Long,
    val environmentsOnline: Int,
    val environmentsTotal: Int,
) {
    companion object {
        val Empty = Summary(0, 0, emptyList(), 0, 0, 0)

        fun of(perEnvironment: List<Pair<String, List<ThreadItem>>>, nowMs: Long, online: Int, total: Int): Summary {
            val all = perEnvironment.flatMap { (env, items) -> items.map { env to it } }
            val top = all.filter { it.second.status.needsAttention || it.second.status == ThreadStatus.Working }
                .sortedWith(compareBy<Pair<String, ThreadItem>> { it.second.status }.thenByDescending { it.second.row.updatedAt })
                .take(4)
                .map { (env, item) -> SummaryThread(env, item.id, item.row.title, item.status.name) }
            return Summary(
                needsUser = all.count { it.second.status.needsUser },
                working = all.count { it.second.status == ThreadStatus.Working || it.second.status == ThreadStatus.BlockedOnThread },
                top = top,
                updatedAtEpochMs = nowMs,
                environmentsOnline = online,
                environmentsTotal = total,
            )
        }
    }
}

@Serializable
data class SummaryThread(val environmentId: String, val threadId: String, val title: String, val status: String)

object ThreadLinks {
    /** `hostedThreadLink` in shared/threadLinks.ts: the phone opens it in the T3 Code app via App Links. */
    fun hosted(environmentId: String, threadId: String, base: String = "https://app.t3.codes"): String =
        "$base/threads/${encode(environmentId)}/${encode(threadId)}"

    /** Only letters, digits, `-` and `_` stay literal, as encodeURIComponent plus the shared helper's extra escapes. */
    private fun encode(value: String): String =
        URLEncoder.encode(value, Charsets.UTF_8).replace("+", "%20").replace(".", "%2E").replace("*", "%2A")
}
