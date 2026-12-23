package dev.homelabtv.ui.guide

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Small presentation-local cache; shared by header, hero and program cells.
 * Used only on the UI thread. Keep existing locale and display formats.
 */
internal class GuideTimeLabels(locale: Locale, timeZone: TimeZone) {
    private val zone = timeZone.clone() as TimeZone
    private val clockFormat = SimpleDateFormat("h:mm a", locale).apply { this.timeZone = zone }
    private val dayFormat = SimpleDateFormat("EEE MMM d", locale).apply { this.timeZone = zone }
    private val clocks = LinkedHashMap<Long, String>(128, 0.75f, true)
    private var lastDay: Long? = null
    private var lastDayLabel = ""

    internal val clockCacheSize: Int get() = clocks.size

    fun clock(millis: Long): String {
        clocks[millis]?.let { return it }
        val label = clockFormat.format(Date(millis))
        clocks[millis] = label
        if (clocks.size > MAX_CLOCK_LABELS) clocks.remove(clocks.keys.first())
        return label
    }

    fun day(millis: Long): String {
        // Local date, not UTC date; offset is evaluated at the given instant
        // so midnight stays correct across daylight-saving transitions.
        val day = Math.floorDiv(millis + zone.getOffset(millis), 86_400_000L)
        if (day != lastDay) {
            lastDayLabel = dayFormat.format(Date(millis))
            lastDay = day
        }
        return lastDayLabel
    }

    internal companion object {
        const val MAX_CLOCK_LABELS = 512
    }
}
