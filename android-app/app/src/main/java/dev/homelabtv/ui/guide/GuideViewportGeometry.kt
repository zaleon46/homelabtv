package dev.homelabtv.ui.guide

/**
 * Pixel geometry of a single time strip. Widths are rounded exactly as the
 * Compose cells are measured, rather than approximating by time. Slots keep
 * their original indices even when their UI is replaced by a spacer.
 */
internal class GuideViewportGeometry(widthsPx: IntArray) {
    private val starts = LongArray(widthsPx.size + 1).also { boundaries ->
        for (i in widthsPx.indices) {
            boundaries[i + 1] = boundaries[i] + widthsPx[i].coerceAtLeast(0)
        }
    }

    private val size = widthsPx.size

    /**
     * Materialize all intersecting cells, one adjacent cell on either side
     * for native D-pad focus search, and neighbors of the active/requested
     * focus targets. An unmeasured viewport conservatively renders all cells.
     */
    fun composedSlots(
        scrollOffsetPx: Int,
        viewportWidthPx: Int,
        focusedSlot: Int? = null,
        requestedSlot: Int? = null,
    ): Set<Int> {
        if (size == 0) return emptySet()
        if (viewportWidthPx <= 0) return (0 until size).toSet()

        val total = starts.last()
        val left = scrollOffsetPx.toLong().coerceIn(0L, (total - viewportWidthPx).coerceAtLeast(0L))
        val right = minOf(total, left + viewportWidthPx)
        val result = mutableSetOf<Int>()
        var first = -1
        var last = -1
        for (i in 0 until size) {
            if (starts[i] < right && starts[i + 1] > left) {
                if (first < 0) first = i
                last = i
            }
        }
        if (first >= 0) {
            for (i in maxOf(0, first - 1)..minOf(size - 1, last + 1)) result.add(i)
        }
        // Pin off-screen focus targets without rendering the entire interval
        // between them and the visible viewport.
        fun includeTarget(index: Int?) {
            if (index == null || index !in 0 until size) return
            for (i in maxOf(0, index - 1)..minOf(size - 1, index + 1)) result.add(i)
        }
        includeTarget(focusedSlot)
        includeTarget(requestedSlot)
        // Degenerate zero-width rows must still expose a focusable target.
        if (result.isEmpty()) result.add(0)
        return result
    }
}
