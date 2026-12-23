package dev.homelabtv.ui.guide

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GuideViewportGeometryTest {
    @Test
    fun eightHourStripMaterializesOnlyVisibleThreeHoursAndNeighbor() {
        val geometry = GuideViewportGeometry(IntArray(16) { 120 })
        assertEquals((0..6).toSet(), geometry.composedSlots(0, 720))
        assertEquals((3..10).toSet(), geometry.composedSlots(480, 720))
        assertEquals((9..15).toSet(), geometry.composedSlots(1200, 720))
    }

    @Test
    fun partiallyVisibleAndVariableWidthProgramsRemainComposed() {
        val geometry = GuideViewportGeometry(intArrayOf(30, 60, 480, 90, 30, 120))
        assertEquals(setOf(1, 2, 3), geometry.composedSlots(130, 200))
        assertEquals(setOf(1, 2, 3, 4), geometry.composedSlots(500, 120))
    }

    @Test
    fun scrollingRetainsBothFocusTargetsAndTheirImmediateNeighbors() {
        val geometry = GuideViewportGeometry(IntArray(16) { 120 })
        assertEquals(
            (0..5).toSet() + setOf(11, 12, 13),
            geometry.composedSlots(0, 360, focusedSlot = 4, requestedSlot = 12),
        )
        // Once focus moves, the formerly requested distant cells are no
        // longer necessary when the viewer returns to the initial viewport.
        assertEquals((0..3).toSet(), geometry.composedSlots(0, 360))
    }

    @Test
    fun gapOrLongShowSpanningViewportKeepsItsNavigationNeighbors() {
        val geometry = GuideViewportGeometry(intArrayOf(120, 1440, 120, 120))
        assertEquals(setOf(0, 1, 2), geometry.composedSlots(600, 720))
    }

    @Test
    fun viewportEdgeAndUnmeasuredWidthAreSafe() {
        val geometry = GuideViewportGeometry(IntArray(16) { 120 })
        assertEquals((0..6).toSet(), geometry.composedSlots(-100, 720))
        assertEquals((9..15).toSet(), geometry.composedSlots(Int.MAX_VALUE, 720))
        assertEquals((0..15).toSet(), geometry.composedSlots(0, 0))
        assertEquals((0..15).toSet(), geometry.composedSlots(0, 3000))
        assertTrue(GuideViewportGeometry(intArrayOf()).composedSlots(0, 720).isEmpty())
        assertEquals(setOf(0), GuideViewportGeometry(intArrayOf(0)).composedSlots(0, 720))
    }

    @Test
    fun firstAndLastFocusTargetsDoNotOverrunBounds() {
        val geometry = GuideViewportGeometry(IntArray(16) { 120 })
        assertEquals(
            setOf(0, 1, 5, 6, 7, 8, 14, 15),
            geometry.composedSlots(720, 240, focusedSlot = 0, requestedSlot = 15),
        )
    }
}
