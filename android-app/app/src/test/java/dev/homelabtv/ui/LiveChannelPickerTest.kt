package dev.homelabtv.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LiveChannelPickerTest {
    private val numbers = listOf("2.1", "4-1", "4.1", "4.2", "4.10", "6.1", "40.1", "40.2", "42.1", null, "invalid")

    @Test
    fun majorPrefixIncludesLongerMajorNumbersAndDuplicateTunerRows() {
        assertEquals(listOf(1, 2, 3, 4, 6, 7, 8), channelPickerMatches("4", numbers))
        assertEquals(listOf(1, 2, 3, 4), channelPickerMatches("4.", numbers))
        assertEquals(listOf(6, 7), channelPickerMatches("40.", numbers))
    }

    @Test
    fun automaticSeparatorKeepsTheInitialPrefixButAnExplicitDecimalNarrowsIt() {
        val automatic = appendChannelDigit("", 4) { true }
        assertEquals("4.", automatic)
        assertEquals(listOf(1, 2, 3, 4, 6, 7, 8),
            channelPickerMatches(channelPickerSearchEntry(automatic, false), numbers))
        assertEquals(listOf(1, 2, 3, 4),
            channelPickerMatches(channelPickerSearchEntry(automatic, true), numbers))
        assertEquals("4.1", channelPickerSearchEntry("4.1", false))
    }

    @Test
    fun decimalPrefixesDoNotConfuseOneWithTen() {
        assertEquals(listOf(1, 2, 4), channelPickerMatches("4.1", numbers))
        assertEquals(listOf(4), channelPickerMatches("4.10", numbers))
        assertEquals(listOf(3), channelPickerMatches("04.02", numbers))
        assertEquals(listOf(1, 2, 3, 4), channelPickerMatches("04.", numbers))
    }

    @Test
    fun leadingZeroCanStartSingleDigitSearch() {
        assertEquals(listOf(0, 1, 2, 3, 4, 5), channelPickerMatches("0", numbers))
        assertEquals(listOf(1, 2, 3, 4), channelPickerMatches("04", numbers))
    }

    @Test
    fun missingAndMalformedNumbersHaveNoMatches() {
        for (entry in listOf("", "99", "4.3", "-4", "4.1.1", "x", "4.100")) {
            assertEquals(emptyList<Int>(), channelPickerMatches(entry, numbers))
        }
        assertEquals(emptyList<Int>(), channelPickerMatches("4", emptyList()))
    }

    @Test
    fun defaultChoicePrefersExactMajorAndMinor() {
        assertEquals(0, channelPickerInitialIndex("4", numbers, channelPickerMatches("4", numbers)))
        assertEquals(0, channelPickerInitialIndex("4.10", numbers, channelPickerMatches("4.10", numbers)))
        val alternate = listOf("40.1", "4.2", "4.1")
        assertEquals(2, channelPickerInitialIndex("4", alternate, channelPickerMatches("4", alternate)))
    }

    @Test
    fun onlyUniqueExactSubchannelsCanAutoTune() {
        for (entry in listOf("4", "6.", "4.1", "4.3", "4.0")) {
            assertNull(channelPickerAutomaticIndex(entry, numbers, channelPickerMatches(entry, numbers)))
        }
        assertEquals(3 as Int?, channelPickerAutomaticIndex("4.2", numbers, channelPickerMatches("4.2", numbers)))
        assertEquals(4 as Int?, channelPickerAutomaticIndex("4.10", numbers, channelPickerMatches("4.10", numbers)))
        val longerOnly = listOf("4.10")
        assertNull(channelPickerAutomaticIndex("4.1", longerOnly, channelPickerMatches("4.1", longerOnly)))
    }

    @Test
    fun scrollingKeepsSelectionVisibleAndClampsAtBoundaries() {
        assertEquals(0..5, channelPickerWindow(20, 0, 6))
        assertEquals(7..12, channelPickerWindow(20, 10, 6))
        assertEquals(14..19, channelPickerWindow(20, 19, 6))
        assertEquals(0..2, channelPickerWindow(3, 2, 6))
        assertEquals(IntRange.EMPTY, channelPickerWindow(0, 0, 6))
        assertEquals(0, channelPickerStep(20, 0, -1))
        assertEquals(19, channelPickerStep(20, 19, 1))
        assertEquals(11, channelPickerStep(20, 10, 1))
    }
}
