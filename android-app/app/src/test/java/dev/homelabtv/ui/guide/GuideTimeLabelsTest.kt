package dev.homelabtv.ui.guide

import org.junit.Assert.assertEquals
import org.junit.Test
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

class GuideTimeLabelsTest {
    private fun utc(value: String): Long =
        SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }.parse(value)!!.time

    @Test
    fun matchesExistingFormatsAcrossMidnightAndDst() {
        val zone = TimeZone.getTimeZone("America/Chicago")
        val points = listOf(
            "2026-03-08 05:59", "2026-03-08 06:00",
            "2026-03-08 07:59", "2026-03-08 08:00",
            "2026-11-01 06:30", "2026-11-01 07:30",
            "2026-12-20 23:00", "2026-12-21 05:59", "2026-12-21 06:00",
        ).map(::utc)
        for (locale in listOf(Locale.US, Locale.FRANCE, Locale.JAPAN)) {
            val labels = GuideTimeLabels(locale, zone)
            val day = SimpleDateFormat("EEE MMM d", locale).apply { timeZone = zone }
            val clock = SimpleDateFormat("h:mm a", locale).apply { timeZone = zone }
            // Time jumps also navigate backwards and revisit earlier days.
            for (millis in points + points.reversed()) {
                assertEquals(day.format(Date(millis)), labels.day(millis))
                assertEquals(clock.format(Date(millis)), labels.clock(millis))
            }
        }
    }

    @Test
    fun clockLabelsRemainCorrectAfterCacheEviction() {
        val zone = TimeZone.getTimeZone("America/Chicago")
        val labels = GuideTimeLabels(Locale.US, zone)
        val clock = SimpleDateFormat("h:mm a", Locale.US).apply { timeZone = zone }
        val start = utc("2026-12-20 06:00")
        val first = labels.clock(start)
        for (i in 1..GuideTimeLabels.MAX_CLOCK_LABELS + 10) {
            val millis = start + i * 30 * 60_000L
            assertEquals(clock.format(Date(millis)), labels.clock(millis))
        }
        assertEquals(GuideTimeLabels.MAX_CLOCK_LABELS, labels.clockCacheSize)
        assertEquals(first, labels.clock(start))
        assertEquals(GuideTimeLabels.MAX_CLOCK_LABELS, labels.clockCacheSize)
    }
}
