package dev.homelabtv.data

import java.text.ParseException
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

data class Program(
    val title: String?,
    val start: String?,
    val stop: String?,
    val description: String?,
    val poster_url: String?,
    val backdrop_url: String?,
    /** Season/episode as text, e.g. "S2 E6" (from XMLTV episode-num) */
    val episode: String? = null,
    /** Episode name (from XMLTV sub-title) */
    val episode_title: String? = null,
    /** Airing status badge: "New", "Rerun", "Premiere", "Live", or "News" */
    val flag: String? = null,
    /** XMLTV categories; nullable for older servers and offline caches. */
    val categories: List<String>? = null,
    /** Optional content classifications and advertised media formats from XMLTV. */
    val ratings: List<String>? = null,
    val video_quality: String? = null,
    val audio_format: String? = null,
)

/** "Episode Name · S2 E6" — whatever parts exist, episode name first. */
fun Program.episodeLine(): String =
    listOfNotNull(episode_title, episode).joinToString(" · ")

data class ChannelGuide(
    val physical_channel: String?,
    val xmltv_id: String?,
    val name: String?,
    val logo_url: String?,
    val programs: List<Program>?,
    /** Set on local merged rows, not supplied by the guide server. */
    val tunerChannelId: Long? = null,
    val broadcastLabel: String? = null,
    val channelVideoFormat: String? = null,
) {
    val safePrograms: List<Program> get() = programs ?: emptyList()
    val displayName: String get() {
        val base = name ?: physical_channel ?: "?"
        return broadcastLabel?.let { "$it · $base" } ?: base
    }
}

/** XMLTV timestamps look like "20260714183000 +0000" (timezone optional). */
object XmltvTime {
    fun parse(value: String?): Long? = parseWith(value) { hasOffset ->
        SimpleDateFormat(if (hasOffset) "yyyyMMddHHmmss Z" else "yyyyMMddHHmmss", Locale.US)
    }

    // Owned by one index build on its IO worker. SimpleDateFormat must never
    // be shared concurrently. Parsing a named zone can mutate the formatter,
    // so restore the captured local zone before each parse.
    internal fun batchParser(zone: TimeZone): (String?) -> Long? {
        val local = SimpleDateFormat("yyyyMMddHHmmss", Locale.US)
        val offset = SimpleDateFormat("yyyyMMddHHmmss Z", Locale.US)
        return { value ->
            parseWith(value) { hasOffset ->
                (if (hasOffset) offset else local).apply { timeZone = zone }
            }
        }
    }

    private inline fun parseWith(
        value: String?,
        formatter: (Boolean) -> SimpleDateFormat,
    ): Long? {
        val v = value?.trim() ?: return null
        if (v.length < 14) return null
        val base = v.substring(0, 14)
        val tz = v.substring(14).trim()
        return try {
            if (tz.isNotEmpty()) formatter(true).parse("$base $tz")?.time
            else formatter(false).parse(base)?.time
        } catch (e: ParseException) {
            null
        }
    }
}

/**
 * Cache shared by every row in one timeline build. Many channels share schedule
 * boundaries. Keep it local to that build (including invalid/null results) so
 * memory stays bounded by the input and timezone changes cannot stale the cache.
 */
class XmltvTimeCache(private val parser: (String?) -> Long? = XmltvTime::parse) {
    private val values = mutableMapOf<String?, Long?>()
    val size: Int get() = values.size

    fun parse(value: String?): Long? {
        if (!values.containsKey(value)) values[value] = parser(value)
        return values[value]
    }
}

/**
 * Prepare shared timestamps on the IO dispatcher before publishing a guide.
 * The map is private and never mutated after construction, so UI reads are safe.
 */
class GuideTimeIndex private constructor(
    private val times: Map<String?, Long?>,
    private val localZone: String,
) {
    fun parse(value: String?): Long? {
        // Explicit XMLTV offsets are stable. Local timestamps need the current
        // TV timezone if the user changes that setting during app uptime.
        if (value != null && value.trim().length == 14 && TimeZone.getDefault().id != localZone) {
            return XmltvTime.parse(value)
        }
        return if (times.containsKey(value)) times[value] else XmltvTime.parse(value)
    }

    companion object {
        val EMPTY = GuideTimeIndex(emptyMap(), TimeZone.getDefault().id)

        fun build(channels: List<ChannelGuide>, parser: ((String?) -> Long?)? = null): GuideTimeIndex {
            val zone = TimeZone.getDefault()
            val parse = parser ?: XmltvTime.batchParser(zone)
            val times = mutableMapOf<String?, Long?>()
            for (channel in channels) {
                for (program in channel.safePrograms) {
                    if (!times.containsKey(program.start)) times[program.start] = parse(program.start)
                    if (!times.containsKey(program.stop)) times[program.stop] = parse(program.stop)
                }
            }
            return GuideTimeIndex(times, zone.id)
        }
    }
}

fun ChannelGuide.programAt(timeMillis: Long, parseTime: (String?) -> Long? = XmltvTime::parse): Program? =
    safePrograms.firstOrNull { p ->
        val s = parseTime(p.start) ?: return@firstOrNull false
        val e = parseTime(p.stop) ?: return@firstOrNull false
        timeMillis in s until e
    }

fun ChannelGuide.programAfter(timeMillis: Long, parseTime: (String?) -> Long? = XmltvTime::parse): Program? {
    var next: Program? = null
    var earliest = Long.MAX_VALUE
    for (program in safePrograms) {
        val start = parseTime(program.start) ?: continue
        if (start > timeMillis && start < earliest) {
            earliest = start
            next = program
        }
    }
    return next
}

/** "7-1" (TvContract style) and "7.1" (mapping UI style) are the same channel. */
fun normalizeChannelNumber(value: String?): String = value?.trim()?.replace('-', '.') ?: ""

/**
 * Lineup-aware entry completion: a typed prefix is "complete" when no known
 * number is a longer extension of it — typing more digits could never reach a
 * different existing number, so the entry can commit immediately.
 * With majors {6, 10, 13}: "6" completes instantly, "1" must wait; add a 61
 * to the lineup and "6" starts waiting too.
 */
fun numberPrefixComplete(prefix: String, numbers: Set<String>): Boolean =
    numbers.none { it.length > prefix.length && it.startsWith(prefix) }

// Channel numbers sort as (major, minor) integer pairs, NOT as decimals —
// 6.12 is the twelfth subchannel and comes after 6.6, not before.
fun channelMajor(value: String?): Int =
    normalizeChannelNumber(value).substringBefore('.').toIntOrNull() ?: Int.MAX_VALUE

fun channelMinor(value: String?): Int =
    normalizeChannelNumber(value).substringAfter('.', "").toIntOrNull() ?: 0

fun List<ChannelGuide>.forChannel(channel: PhysicalChannel?): ChannelGuide? {
    channel ?: return null
    val number = normalizeChannelNumber(channel.displayNumber)
    return firstOrNull { normalizeChannelNumber(it.physical_channel) == number }
        ?: firstOrNull { it.name?.equals(channel.displayName, ignoreCase = true) == true }
}

/**
 * The guide should show every channel the tuner scanned, whether or not the server
 * has a mapping for it: physical channels come first (with server program data
 * merged in where a mapping matches), then any server-only channels that didn't
 * match a scanned channel.
 */
fun mergeGuide(physical: List<PhysicalChannel>, guide: List<ChannelGuide>): List<ChannelGuide> {
    if (physical.isEmpty()) return guide
    val used = mutableSetOf<Int>()
    val byNumber = mutableMapOf<String, Int>()
    guide.forEachIndexed { index, row -> byNumber.putIfAbsent(normalizeChannelNumber(row.physical_channel), index) }
    val rows = mutableListOf<ChannelGuide>()
    val counts = physical.groupingBy { normalizeChannelNumber(it.displayNumber) }.eachCount()
    for (channel in physical) {
        val matchIndex = byNumber[normalizeChannelNumber(channel.displayNumber)]
            ?: guide.indexOfFirst { it.name?.equals(channel.displayName, ignoreCase = true) == true }.takeIf { it >= 0 }
        val match = matchIndex?.let { guide[it] }
        if (matchIndex != null) used.add(matchIndex)
        rows.add(
            ChannelGuide(
                physical_channel = normalizeChannelNumber(channel.displayNumber),
                xmltv_id = match?.xmltv_id,
                name = match?.name ?: channel.displayName,
                logo_url = match?.logo_url,
                programs = match?.safePrograms ?: emptyList(),
                tunerChannelId = channel.id,
                channelVideoFormat = channel.videoFormat,
                broadcastLabel = if ((counts[normalizeChannelNumber(channel.displayNumber)] ?: 0) > 1) {
                    when (channel.broadcastStandard) {
                        BroadcastStandard.ATSC_1 -> "1.0"
                        BroadcastStandard.ATSC_3 -> "3.0"
                        BroadcastStandard.UNKNOWN -> null
                    }
                } else null,
            )
        )
    }
    rows.addAll(guide.filterIndexed { index, _ -> index !in used })
    return rows
}

/** One cell in the EPG timeline: either a real program or a gap with no listings. */
sealed interface GuideSlot {
    val startMillis: Long
    val stopMillis: Long

    data class Show(val program: Program, override val startMillis: Long, override val stopMillis: Long) : GuideSlot

    data class Gap(override val startMillis: Long, override val stopMillis: Long) : GuideSlot
}

/**
 * Turns a channel's program list into a contiguous run of slots covering
 * [windowStart, windowEnd) — overlaps clipped, holes filled with Gap slots —
 * so the timeline grid always lines up across channels.
 */
fun buildSlots(
    programs: List<Program>,
    windowStart: Long,
    windowEnd: Long,
    parseTime: (String?) -> Long? = XmltvTime::parse,
): List<GuideSlot> {
    val parsed =
        programs
            .mapNotNull { p ->
                val s = parseTime(p.start) ?: return@mapNotNull null
                val e = parseTime(p.stop) ?: return@mapNotNull null
                if (e <= windowStart || s >= windowEnd || e <= s) null else Triple(p, s, e)
            }
            .sortedBy { it.second }

    val slots = mutableListOf<GuideSlot>()
    var cursor = windowStart
    for ((program, s, e) in parsed) {
        val start = maxOf(s, cursor)
        val stop = minOf(e, windowEnd)
        if (stop <= start) continue
        if (start > cursor) slots.add(GuideSlot.Gap(cursor, start))
        slots.add(GuideSlot.Show(program, start, stop))
        cursor = stop
    }
    if (cursor < windowEnd) slots.add(GuideSlot.Gap(cursor, windowEnd))
    return slots
}
