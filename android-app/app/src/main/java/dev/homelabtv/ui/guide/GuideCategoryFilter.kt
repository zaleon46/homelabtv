package dev.homelabtv.ui.guide

import dev.homelabtv.data.ChannelGuide
import dev.homelabtv.data.GuideGenreIndex
import dev.homelabtv.data.GuideSlot
import dev.homelabtv.data.ProgramGenre
import dev.homelabtv.data.buildSlots
import kotlin.math.ceil
import kotlin.math.floor

enum class GuideCategoryScope(val label: String, val lookAheadHours: Int?) {
    VISIBLE("Visible screen", null),
    SIX_HOURS("6 hours", 6),
    TWELVE_HOURS("12 hours", 12),
    DAY("24 hours", 24);

    companion object {
        fun fromPreference(value: String?): GuideCategoryScope =
            entries.firstOrNull { it.name == value } ?: VISIBLE
    }
}

internal data class CategoryTimeRange(val start: Long, val end: Long) {
    fun overlaps(slotStart: Long, slotStop: Long): Boolean =
        end > start && slotStart < end && slotStop > start && slotStop > slotStart
}

/** Translate the actual measured timeline viewport, excluding the channel column, to time. */
internal fun visibleCategoryRange(
    windowStart: Long,
    windowEnd: Long,
    scrollOffsetPx: Int,
    viewportWidthPx: Int,
    pixelsPerMinute: Double,
): CategoryTimeRange? {
    if (windowEnd <= windowStart || viewportWidthPx <= 0 ||
        !pixelsPerMinute.isFinite() || pixelsPerMinute <= 0.0) return null
    val millisPerPixel = 60_000.0 / pixelsPerMinute
    val span = ceil(viewportWidthPx * millisPerPixel).toLong().coerceIn(1L, windowEnd - windowStart)
    val elapsed = floor(scrollOffsetPx.coerceAtLeast(0) * millisPerPixel).toLong()
        .coerceIn(0L, windowEnd - windowStart - span)
    val start = windowStart + elapsed
    return CategoryTimeRange(start, start + span)
}

/** Fixed look-ahead starts at the viewport's left edge and may cross the rendered window. */
internal fun categorySearchRange(
    visible: CategoryTimeRange,
    scope: GuideCategoryScope,
    scheduleEnd: Long,
): CategoryTimeRange {
    val hours = scope.lookAheadHours ?: return visible
    return CategoryTimeRange(visible.start, minOf(visible.start + hours * 60L * 60L * 1000L, scheduleEnd))
}

/** Match the guide's resolved color groups, never reclassify raw tags separately. */
internal fun matchingCategorySlots(
    slots: List<GuideSlot>,
    channelName: String?,
    category: ProgramGenre,
    index: GuideGenreIndex,
    range: CategoryTimeRange? = null,
): List<GuideSlot.Show> =
    slots.filterIsInstance<GuideSlot.Show>().filter {
        (range == null || range.overlaps(it.startMillis, it.stopMillis)) &&
            index.genre(channelName, it.program) == category
    }

/** Reuse built slots; only inspect extra schedule data if the search crosses the render boundary. */
internal fun channelMatchesCategory(
    channel: ChannelGuide,
    slots: List<GuideSlot>,
    windowEnd: Long,
    query: CategoryTimeRange,
    category: ProgramGenre,
    index: GuideGenreIndex,
    extraSlots: (() -> List<GuideSlot>)? = null,
    parseTime: (String?) -> Long?,
): Boolean {
    fun matches(slot: GuideSlot): Boolean =
        slot is GuideSlot.Show && query.overlaps(slot.startMillis, slot.stopMillis) &&
            index.genre(channel.displayName, slot.program) == category
    if (slots.any(::matches)) return true
    if (query.end <= windowEnd) return false
    return (extraSlots?.invoke() ?: buildSlots(channel.safePrograms, windowEnd, query.end, parseTime)).any(::matches)
}

internal data class GuideCategoryMatch(val row: Int, val start: Long, val stop: Long)

/** Prioritize a matching live/anchored slot, then the next, then the most recent past slot. */
internal fun chooseCategoryFocus(
    matches: List<GuideCategoryMatch>,
    preferredRow: Int?,
    time: Long,
): GuideCategoryMatch? {
    val airing = matches.filter { time in it.start until it.stop }
    return airing.firstOrNull { it.row == preferredRow }
        ?: airing.firstOrNull()
        ?: matches.filter { it.start > time }.minByOrNull { it.start }
        ?: matches.filter { it.stop <= time }.maxByOrNull { it.stop }
}
