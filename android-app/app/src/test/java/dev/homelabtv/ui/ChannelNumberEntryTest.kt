package dev.homelabtv.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChannelNumberEntryTest {
    private val numbers = listOf("2.1", "4.1", "4.1", "4.2", "4.10", "6-1", "14.10", "17.3", "17.2", "58.1", null)

    @Test
    fun selectsExactSubchannelWithoutDecimalRounding() {
        assertEquals(1 as Int?, guideChannelIndex("4.1", numbers))
        assertEquals(4 as Int?, guideChannelIndex("4.10", numbers))
        assertEquals(6 as Int?, guideChannelIndex("14.10", numbers))
        assertEquals(5 as Int?, guideChannelIndex("06.1", numbers))
    }

    @Test
    fun majorOnlyPrefersOneThenLowestMinor() {
        assertEquals(1 as Int?, guideChannelIndex("4.", numbers))
        assertEquals(8 as Int?, guideChannelIndex("17", numbers))
        assertEquals(9 as Int?, guideChannelIndex("58", numbers))
    }

    @Test
    fun unknownOrMalformedNumberDoesNotJump() {
        listOf("", "abc", "4.3", "999.1", "4.1.1", "4.-1", "2147483648").forEach {
            assertNull(guideChannelIndex(it, numbers))
        }
        assertNull(guideChannelIndex("4.1", emptyList()))
    }

    @Test
    fun autoEntryUsesVisibleGuideNumbers() {
        val complete = { prefix: String -> majorEntryComplete(prefix, numbers, NumberEntryMode.AUTO, 5) }
        assertEquals("4.", appendChannelDigit("", 4, complete))
        assertEquals("1", appendChannelDigit("", 1, complete))
        assertEquals("14.", appendChannelDigit("1", 4, complete))
        assertEquals("14.1", appendChannelDigit("14.", 1, complete))
        assertEquals("14.10", appendChannelDigit("14.1", 0, complete))
        assertEquals("14.10", appendChannelDigit("14.10", 9, complete))
        assertFalse(minorEntryComplete("4.1", numbers, NumberEntryMode.AUTO))
        assertTrue(minorEntryComplete("4.10", numbers, NumberEntryMode.AUTO))
    }

    @Test
    fun explicitSeparatorEndsAmbiguousMajorInAllModes() {
        val lineup = listOf("5.1", "5.3", "5.11", "50.1", "58.1")
        for (mode in NumberEntryMode.entries) {
            val complete = { prefix: String -> majorEntryComplete(prefix, lineup, mode, 5) }
            val major = appendChannelDigit("", 5, complete)
            assertEquals("5", major)
            val separated = appendChannelSeparator(major)
            val entry = appendChannelDigit(separated, 3, complete)
            assertEquals("5.3", entry)
            assertEquals(1 as Int?, guideChannelIndex(entry, lineup))
        }
    }

    @Test
    fun explicitSeparatorDoesNotDuplicateAutomaticDecimalOrAlterMinor() {
        val lineup = listOf("5.1", "5.3", "5.11")
        val complete = { prefix: String -> majorEntryComplete(prefix, lineup, NumberEntryMode.AUTO, 5) }
        val automatic = appendChannelDigit("", 5, complete)
        assertEquals("5.", automatic)
        assertEquals("5.", appendChannelSeparator(automatic))
        assertEquals("5.3", appendChannelSeparator("5.3"))
        assertEquals("5.11", appendChannelSeparator("5.11"))
        assertEquals("", appendChannelSeparator(""))
        assertEquals("5.11", appendChannelDigit(appendChannelDigit(automatic, 1, complete), 1, complete))
    }

    @Test
    fun existingEntryModesKeepTheirRules() {
        assertFalse(majorEntryComplete("6", numbers, NumberEntryMode.LEADING_ZERO, 5))
        assertTrue(majorEntryComplete("06", numbers, NumberEntryMode.LEADING_ZERO, 5))
        assertTrue(majorEntryComplete("6", numbers, NumberEntryMode.QUICK, 5))
        assertFalse(majorEntryComplete("5", numbers, NumberEntryMode.QUICK, 5))
        assertTrue(majorEntryComplete("58", numbers, NumberEntryMode.QUICK, 5))
    }
}
