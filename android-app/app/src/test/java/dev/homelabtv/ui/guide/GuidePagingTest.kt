package dev.homelabtv.ui.guide

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GuidePagingTest {
    @Test
    fun `page size uses complete rows and never becomes zero`() {
        assertEquals(5, guidePageSize(350, 64))
        assertEquals(6, guidePageSize(384, 64))
        assertEquals(1, guidePageSize(20, 64))
        assertEquals(1, guidePageSize(350, 0))
    }

    @Test
    fun `paging moves the viewport and focus together`() {
        assertEquals(GuidePageDestination(15, 18), guidePageDestination(13, 10, 147, 5, 1))
        assertEquals(GuidePageDestination(5, 8), guidePageDestination(13, 10, 147, 5, -1))
    }

    @Test
    fun `lineup boundaries clamp instead of wrapping`() {
        assertEquals(GuidePageDestination(0, 0), guidePageDestination(2, 0, 147, 5, -1))
        assertEquals(GuidePageDestination(142, 146), guidePageDestination(144, 142, 147, 5, 1))
        assertNull(guidePageDestination(0, 0, 147, 5, -1))
        assertNull(guidePageDestination(146, 142, 147, 5, 1))
        assertNull(guidePageDestination(0, 0, 0, 5, 1))
    }

    @Test
    fun `partially visible selection stays inside destination viewport`() {
        assertEquals(GuidePageDestination(6, 10), guidePageDestination(5, 0, 147, 5, 1))
        assertEquals(GuidePageDestination(0, 2), guidePageDestination(0, 0, 3, 5, 1))
    }
    @Test
    fun `grid leaves room for the footer and contains no partial rows`() {
        assertEquals(4, guideGridRowCount(290, 64, 30))
        assertEquals(4, guideGridRowCount(350, 80, 30))
        assertEquals(3, guideGridRowCount(349, 80, 30))
        assertEquals(0, guideGridRowCount(20, 64, 30))
    }

    @Test
    fun `single row movement scrolls just enough to keep the selection fully visible`() {
        assertEquals(10, guideFirstRowForFocus(13, 10, 147, 4))
        assertEquals(11, guideFirstRowForFocus(14, 10, 147, 4))
        assertEquals(9, guideFirstRowForFocus(9, 10, 147, 4))
        assertEquals(143, guideFirstRowForFocus(146, 146, 147, 4))
        assertEquals(0, guideFirstRowForFocus(1, 1, 2, 4))
    }

    @Test
    fun `time jump moves twelve hours and clamps at guide edges`() {
        val hour = 60L * 60 * 1000
        val start = 100 * hour
        val end = start + 24 * hour
        assertEquals(start + 13 * hour, guideJumpTime(start + hour, start, end, 1))
        assertEquals(start + hour, guideJumpTime(start + 13 * hour, start, end, -1))
        assertEquals(start, guideJumpTime(start + hour, start, end, -1))
        assertEquals(end - 1, guideJumpTime(end - hour, start, end, 1))
    }

    @Test
    fun `schedule range includes prior data and rounds the ends to half hours`() {
        val hour = 60L * 60 * 1000
        val now = 100 * hour
        val range = guideScheduleRange(now, 75 * hour + 60_000, 200 * hour + 60_000)
        assertEquals(75 * hour, range.start)
        assertEquals(200 * hour + GUIDE_HALF_HOUR_MS, range.end)
        assertEquals(GuideTimeRange(now, now + GUIDE_VIEW_MS), guideScheduleRange(now, null, null))
    }

    @Test
    fun `time jumps can traverse the entire week in bounded views`() {
        val hour = 60L * 60 * 1000
        val now = 100 * hour
        val range = guideScheduleRange(now, now - 24 * hour, now + 7 * 24 * hour)
        var time = now
        var viewStart = now
        repeat(13) {
            time = guideJumpTime(time, range.start, range.end, 1)
            viewStart = guideViewStartForTime(time, viewStart, range)
            org.junit.Assert.assertTrue(time in viewStart until minOf(viewStart + GUIDE_VIEW_MS, range.end))
        }
        assertEquals(now + 156 * hour, time)
        time = guideJumpTime(time, range.start, range.end, 1)
        assertEquals(range.end - 1, time)
        viewStart = guideViewStartForTime(time, viewStart, range)
        assertEquals(range.latestViewStart, viewStart)
        repeat(16) {
            time = guideJumpTime(time, range.start, range.end, -1)
            viewStart = guideViewStartForTime(time, viewStart, range)
            org.junit.Assert.assertTrue(time in viewStart until minOf(viewStart + GUIDE_VIEW_MS, range.end))
        }
        assertEquals(range.start, time)
        assertEquals(range.start, viewStart)
    }

    @Test
    fun `changing views allows navigation through both rendered window boundaries`() {
        val hour = 60L * 60 * 1000
        val start = 50 * hour
        val range = GuideTimeRange(start, start + 72 * hour)
        val initialView = start + 24 * hour
        val before = initialView - 1
        val after = initialView + GUIDE_VIEW_MS
        val previousView = guideViewStartForTime(before, initialView, range)
        val nextView = guideViewStartForTime(after, initialView, range)
        org.junit.Assert.assertTrue(before in previousView until previousView + GUIDE_VIEW_MS)
        org.junit.Assert.assertTrue(after in nextView until nextView + GUIDE_VIEW_MS)
    }

    @Test
    fun `short render view retains the twelve hour jump`() {
        val hour = 60L * 60 * 1000
        val start = 100 * hour
        val range = GuideTimeRange(start, start + 7 * 24 * hour)
        assertEquals(8 * hour, GUIDE_VIEW_MS)
        val destination = guideJumpTime(start + hour, range.start, range.end, 1)
        assertEquals(start + 13 * hour, destination)
        val view = guideViewStartForTime(destination, start, range)
        org.junit.Assert.assertTrue(destination in view until view + GUIDE_VIEW_MS)
        org.junit.Assert.assertTrue(view > start)
    }

    @Test
    fun `live edge shortcuts select first or last row at current time`() {
        val hour = 60L * 60 * 1000
        val now = 100 * hour + 15 * 60 * 1000
        val range = GuideTimeRange(90 * hour, 268 * hour)
        assertEquals(
            GuideLiveEdgeDestination(0, now, 100 * hour, 100 * hour),
            guideLiveEdgeDestination(147, true, now, range),
        )
        assertEquals(
            GuideLiveEdgeDestination(146, now, 100 * hour, 100 * hour),
            guideLiveEdgeDestination(147, false, now, range),
        )
        assertNull(guideLiveEdgeDestination(0, true, now, range))
    }

    @Test
    fun `jump to now near schedule end retains a valid view`() {
        val hour = 60L * 60 * 1000
        val range = GuideTimeRange(90 * hour, 110 * hour)
        val now = 109 * hour
        assertEquals(
            GuideLiveEdgeDestination(0, now, range.latestViewStart, now),
            guideLiveEdgeDestination(1, false, now, range),
        )
        val expired = guideLiveEdgeDestination(1, true, 111 * hour, range)
        assertEquals(range.end - 1, expired?.time)
        assertEquals(range.latestViewStart, expired?.viewStart)
    }
}
