package dev.homelabtv.data

import java.util.IdentityHashMap
import java.util.TimeZone

/** Immutable, sorted, per-channel schedule prepared once off the UI thread. */
class IndexedSchedule private constructor(
    private val shows: List<GuideSlot.Show>,
    private val latestStops: LongArray,
) {
    val firstStart: Long? get() = shows.firstOrNull()?.startMillis
    val lastStop: Long? get() = latestStops.lastOrNull()

    // Prefix maximum stops also handle an unusually long show that overlaps
    // several later entries. Stable start ordering preserves buildSlots' rules.
    private fun firstEndingAfter(time: Long): Int {
        var low = 0
        var high = latestStops.size
        while (low < high) {
            val mid = (low + high) ushr 1
            if (latestStops[mid] <= time) low = mid + 1 else high = mid
        }
        return low
    }

    fun contains(time: Long): Boolean {
        val first = firstEndingAfter(time)
        return first < shows.size && shows[first].startMillis <= time
    }

    fun slots(start: Long, end: Long): List<GuideSlot> {
        if (end <= start) return emptyList()
        val result = mutableListOf<GuideSlot>()
        var cursor = start
        for (i in firstEndingAfter(start) until shows.size) {
            val show = shows[i]
            if (show.startMillis >= end) break
            val clippedStart = maxOf(show.startMillis, cursor)
            val clippedStop = minOf(show.stopMillis, end)
            if (clippedStop <= clippedStart) continue
            if (cursor < clippedStart) result.add(GuideSlot.Gap(cursor, clippedStart))
            result.add(GuideSlot.Show(show.program, clippedStart, clippedStop))
            cursor = clippedStop
            if (cursor >= end) break
        }
        if (cursor < end) result.add(GuideSlot.Gap(cursor, end))
        return result
    }

    companion object {
        fun build(programs: List<Program>, parse: (String?) -> Long?): IndexedSchedule {
            val shows = programs.mapNotNull { p ->
                val start = parse(p.start) ?: return@mapNotNull null
                val stop = parse(p.stop) ?: return@mapNotNull null
                if (stop <= start) null else GuideSlot.Show(p, start, stop)
            }.sortedBy { it.startMillis }
            var latest = Long.MIN_VALUE
            val ends = LongArray(shows.size) { i ->
                latest = maxOf(latest, shows[i].stopMillis)
                latest
            }
            return IndexedSchedule(shows, ends)
        }
    }
}

/** Merged tuner rows retain the server's original program lists (also simulcasts). */
class GuideScheduleIndex private constructor(
    private val schedules: IdentityHashMap<List<Program>, IndexedSchedule>,
    val firstStart: Long?,
    val lastStop: Long?,
    private val zone: String,
    private val hasLocalTimes: Boolean,
) {
    internal fun zoneMatches(): Boolean = !hasLocalTimes || zone == TimeZone.getDefault().id

    fun covers(now: Long, aheadMillis: Long): Boolean =
        zoneMatches() && (lastStop ?: Long.MIN_VALUE) >= now + aheadMillis &&
            schedules.values.any { it.contains(now) }

    fun slots(channel: ChannelGuide, start: Long, end: Long, timeIndex: GuideTimeIndex): List<GuideSlot> {
        val programs = channel.safePrograms
        if (programs.isEmpty()) return if (end > start) listOf(GuideSlot.Gap(start, end)) else emptyList()
        val indexed = if (zoneMatches()) schedules[programs] else null
        return indexed?.slots(start, end) ?: buildSlots(programs, start, end, timeIndex::parse)
    }

    companion object {
        val EMPTY = GuideScheduleIndex(IdentityHashMap(), null, null, "", false)

        fun build(channels: List<ChannelGuide>, timeIndex: GuideTimeIndex): GuideScheduleIndex {
            val schedules = IdentityHashMap<List<Program>, IndexedSchedule>()
            var first: Long? = null
            var last: Long? = null
            var hasLocal = false
            for (channel in channels) {
                val programs = channel.safePrograms
                if (programs.isEmpty() || schedules.containsKey(programs)) continue
                if (!hasLocal) hasLocal = programs.any {
                    it.start?.trim()?.length == 14 || it.stop?.trim()?.length == 14
                }
                val schedule = IndexedSchedule.build(programs, timeIndex::parse)
                schedules[programs] = schedule
                schedule.firstStart?.let { first = minOf(first ?: it, it) }
                schedule.lastStop?.let { last = maxOf(last ?: it, it) }
            }
            return GuideScheduleIndex(schedules, first, last, TimeZone.getDefault().id, hasLocal)
        }
    }
}
