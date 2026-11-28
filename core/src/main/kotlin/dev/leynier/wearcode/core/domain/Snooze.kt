package dev.leynier.wearcode.core.domain

import dev.leynier.wearcode.core.arr
import dev.leynier.wearcode.core.int
import dev.leynier.wearcode.core.objects
import dev.leynier.wearcode.core.str
import kotlinx.serialization.json.JsonObject
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.temporal.TemporalAdjusters

sealed interface SnoozePreset {
    data class After(val minutes: Int) : SnoozePreset
    data class At(val day: String, val time: LocalTime) : SnoozePreset

    companion object {
        /** `DEFAULT_SNOOZE_PRESETS` in contracts/settings.ts. */
        val Defaults: List<SnoozePreset> = listOf(
            After(60), After(180), At("today", LocalTime.of(18, 0)), At("tomorrow", LocalTime.of(9, 0)), At("monday", LocalTime.of(9, 0)),
        )

        fun parseList(settings: JsonObject?): List<SnoozePreset> {
            val raw = settings?.arr("snoozePresets") ?: return Defaults
            return raw.objects().mapNotNull { preset ->
                when (preset.str("kind")) {
                    "after" -> preset.int("minutes")?.let(::After)
                    "at" -> {
                        val day = preset.str("day") ?: return@mapNotNull null
                        val time = preset.str("time")?.let { runCatching { LocalTime.parse(it) }.getOrNull() } ?: return@mapNotNull null
                        At(day, time)
                    }
                    else -> null
                }
            }.ifEmpty { Defaults }
        }
    }
}

object Snooze {
    /** When [preset] ends, or null when it already passed (e.g. "today 18:00" in the evening). */
    fun wakeAt(preset: SnoozePreset, now: ZonedDateTime): ZonedDateTime? = when (preset) {
        is SnoozePreset.After -> now.plusMinutes(preset.minutes.toLong())
        is SnoozePreset.At -> {
            val base = when (preset.day) {
                "today" -> now.toLocalDate()
                "tomorrow" -> now.toLocalDate().plusDays(1)
                else -> runCatching { DayOfWeek.valueOf(preset.day.uppercase()) }.getOrNull()
                    ?.let { now.toLocalDate().with(TemporalAdjusters.next(it)) }
            }
            base?.atTime(preset.time)?.atZone(now.zone)?.takeIf { it.isAfter(now) }
        }
    }

    fun options(presets: List<SnoozePreset>, now: Instant, zone: ZoneId): List<Pair<SnoozePreset, ZonedDateTime>> {
        val local = now.atZone(zone)
        return presets.mapNotNull { preset -> wakeAt(preset, local)?.let { preset to it } }
    }

    /** `threadRaisedHandWhileSnoozed` in client-runtime/state/threadSettled.ts. */
    fun raisedHand(item: ThreadItem): Boolean {
        val row = item.row
        val request = row.pendingRequest
        if (item.status == ThreadStatus.Approval || (request != null && !request.isUserInput)) return true
        if (request?.isUserInput == true) {
            val askedAt = parse(request.createdAt)
            val snoozedAt = parse(row.snoozedAt)
            if (snoozedAt == null || askedAt == null || askedAt.isAfter(snoozedAt)) return true
        }
        if (item.subagentRequests.isNotEmpty()) return true
        if (row.pendingGuestMessageCount > 0) return true
        if (row.runtimeStatus == "failed") {
            val snoozedAt = parse(row.snoozedAt) ?: return true
            val failedAt = parse(row.latestRunCompletedAt ?: row.updatedAt) ?: return false
            return failedAt.isAfter(snoozedAt)
        }
        return false
    }

    fun effectiveSnoozed(item: ThreadItem, now: Instant): Boolean {
        val until = parse(item.row.snoozedUntil) ?: return false
        if (!until.isAfter(now)) return false
        return !raisedHand(item)
    }

    /** `canSnooze`: a pending approval, guest message or starting turn would wake it at once. */
    fun canSnooze(item: ThreadItem): Boolean {
        val row = item.row
        if (item.status == ThreadStatus.Approval) return false
        if (row.pendingRequest != null && !row.pendingRequest.isUserInput) return false
        if (item.subagentRequests.isNotEmpty()) return false
        if (row.pendingGuestMessageCount > 0) return false
        if (row.runtimeStatus in setOf("preparing", "queued", "starting")) return false
        return true
    }

    fun parse(iso: String?): Instant? = iso?.let { runCatching { Instant.parse(it) }.getOrNull() }
}
