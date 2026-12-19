package dev.homelabtv.ui.guide

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.roundToInt

class GuideDensityTest {
    @Test
    fun `default and persisted presets are stable`() {
        assertEquals(GuideDensity.STANDARD, GuideDensity.fromPreference(null))
        assertEquals(GuideDensity.STANDARD, GuideDensity.fromPreference("invalid"))
        for (density in GuideDensity.entries) {
            assertEquals(density, GuideDensity.fromPreference(density.name))
        }
        assertEquals(GuideDensity.COMPACT, GuideDensity.STANDARD.next())
        assertEquals(GuideDensity.LARGE, GuideDensity.COMPACT.next())
        assertEquals(GuideDensity.STANDARD, GuideDensity.LARGE.next())
        assertEquals(48, GuideDensity.STANDARD.metrics.rowHeight)
        assertEquals(144, GuideDensity.STANDARD.metrics.heroHeight)
        assertEquals(224, GuideDensity.STANDARD.metrics.previewWidth)
        assertEquals(126, GuideDensity.STANDARD.metrics.previewHeight)
    }

    @Test
    fun `typical television fits five seven or nine whole rows`() {
        for ((density, expected) in listOf(
            GuideDensity.LARGE to 5,
            GuideDensity.STANDARD to 7,
            GuideDensity.COMPACT to 9,
        )) {
            val m = density.metrics
            for (scale in listOf(1f, 1.5f, 2f, 3f)) {
                val height = (540 * scale).roundToInt()
                val row = (m.rowHeight * scale).roundToInt()
                val legend = (30 * scale).roundToInt()
                val header = (26 * scale).roundToInt()
                val hero = (m.heroHeight * scale).roundToInt()
                val available = height - header - hero
                val rows = guideGridRowCount(available, row, legend)
                assertEquals(expected, rows)
                assertTrue(rows * row + legend <= available)
                assertEquals(rows, guidePageSize(rows * row, row))
            }
        }
    }

    @Test
    fun `smaller logical height still does not clip partial rows`() {
        for (density in GuideDensity.entries) {
            val m = density.metrics
            val available = 520 - 26 - m.heroHeight
            val rows = guideGridRowCount(available, m.rowHeight, 30)
            assertTrue(rows * m.rowHeight + 30 <= available)
            assertTrue((rows + 1) * m.rowHeight + 30 > available)
        }
    }

    @Test
    fun `each preview fits the hero and both grid text lines fit the cell`() {
        for (density in GuideDensity.entries) {
            val m = density.metrics
            assertEquals(m.previewWidth * 9, m.previewHeight * 16)
            assertTrue(m.previewTop + m.previewHeight <= m.heroHeight)
            assertTrue(m.logoSize <= m.rowHeight)
            val cellTextHeight = m.rowHeight - 4 - m.cellVerticalPadding * 2
            assertTrue(cellTextHeight >= m.programTitleLine + m.secondaryLine)
            assertTrue(m.rowHeight >= m.channelNumberLine + m.secondaryLine)
        }
        assertEquals(
            GuideDensity.STANDARD.metrics.programTitleSize,
            GuideDensity.COMPACT.metrics.programTitleSize,
        )
    }
}
