package dev.homelabtv.ui.guide

internal data class GuidePageDestination(val firstRow: Int, val focusedRow: Int)

/** Rows are fixed height; omit any fractional row at the end of the viewport. */
internal fun guidePageSize(viewportHeight: Int, rowHeight: Int): Int =
    if (rowHeight > 0) (viewportHeight / rowHeight).coerceAtLeast(1) else 1

/**
 * Move the viewport and its selection together by a full page. At lineup
 * boundaries keep a full page visible where possible, without wrapping.
 */
internal fun guidePageDestination(
    focusedRow: Int,
    firstVisibleRow: Int,
    rowCount: Int,
    pageSize: Int,
    direction: Int,
): GuidePageDestination? {
    if (rowCount <= 0 || focusedRow !in 0 until rowCount || direction == 0) return null
    val size = pageSize.coerceIn(1, rowCount)
    val step = if (direction < 0) -size else size
    val focused = (focusedRow + step).coerceIn(0, rowCount - 1)
    if (focused == focusedRow) return null
    val first = (firstVisibleRow + step).coerceIn(0, rowCount - size)
    // Keep the focused item visible, including when the previous focused row
    // was partially visible at the edge of the viewport.
    val visibleFirst = first.coerceIn(
        maxOf(0, focused - size + 1),
        minOf(focused, rowCount - size),
    )
    return GuidePageDestination(visibleFirst, focused)
}

/** Fit only complete rows, reserving enough space for the navigation legend. */
internal fun guideGridRowCount(availableHeight: Int, rowHeight: Int, legendMinHeight: Int): Int =
    if (rowHeight > 0) ((availableHeight - legendMinHeight).coerceAtLeast(0) / rowHeight) else 0

/** Smallest whole-row scroll that keeps the requested row completely visible. */
internal fun guideFirstRowForFocus(focusedRow: Int, preferredFirst: Int, rowCount: Int, pageSize: Int): Int {
    if (rowCount <= 0) return 0
    val size = pageSize.coerceIn(1, rowCount)
    val focus = focusedRow.coerceIn(0, rowCount - 1)
    return preferredFirst.coerceIn(
        maxOf(0, focus - size + 1),
        minOf(focus, rowCount - size),
    )
}

private const val TIME_JUMP_MS = 12L * 60 * 60 * 1000

/** Move the selection 12 hours, without leaving the available guide window. */
internal fun guideJumpTime(anchor: Long, windowStart: Long, windowEnd: Long, direction: Int): Long {
    if (windowEnd <= windowStart || direction == 0) return anchor
    val step = if (direction < 0) -TIME_JUMP_MS else TIME_JUMP_MS
    return (anchor + step).coerceIn(windowStart, windowEnd - 1)
}

internal const val GUIDE_HALF_HOUR_MS = 30L * 60 * 1000
internal const val GUIDE_VIEW_MS = 8L * 60 * 60 * 1000

internal data class GuideTimeRange(val start: Long, val end: Long) {
    val latestViewStart: Long get() = maxOf(start, end - GUIDE_VIEW_MS)
}

private fun halfHourFloor(time: Long): Long = time - Math.floorMod(time, GUIDE_HALF_HOUR_MS)

internal fun guideScheduleRange(now: Long, firstProgramStart: Long?, lastProgramStop: Long?): GuideTimeRange {
    val current = halfHourFloor(now)
    if (firstProgramStart == null || lastProgramStop == null || lastProgramStop <= firstProgramStart) {
        return GuideTimeRange(current, current + GUIDE_VIEW_MS)
    }
    val first = minOf(current, halfHourFloor(firstProgramStart))
    val last = maxOf(current + GUIDE_HALF_HOUR_MS, halfHourFloor(lastProgramStop + GUIDE_HALF_HOUR_MS - 1))
    return GuideTimeRange(first, last)
}

/** Keep the existing 8h view if possible, otherwise center a new view around the destination. */
internal fun guideViewStartForTime(time: Long, viewStart: Long, range: GuideTimeRange): Long {
    val current = viewStart.coerceIn(range.start, range.latestViewStart)
    val end = minOf(current + GUIDE_VIEW_MS, range.end)
    if (time in current until end) return current
    return (halfHourFloor(time) - GUIDE_VIEW_MS / 2).coerceIn(range.start, range.latestViewStart)
}

internal data class GuideLiveEdgeDestination(
    val row: Int,
    val time: Long,
    val viewStart: Long,
    val timelineStart: Long,
)

/** Jump to the first/last row at the wall-clock time, within available listings. */
internal fun guideLiveEdgeDestination(
    rowCount: Int,
    top: Boolean,
    now: Long,
    range: GuideTimeRange,
): GuideLiveEdgeDestination? {
    if (rowCount <= 0 || range.end <= range.start) return null
    val time = now.coerceIn(range.start, range.end - 1)
    val timelineStart = halfHourFloor(time).coerceAtLeast(range.start)
    val viewStart = timelineStart.coerceIn(range.start, range.latestViewStart)
    return GuideLiveEdgeDestination(
        if (top) 0 else rowCount - 1,
        time,
        viewStart,
        timelineStart,
    )
}
