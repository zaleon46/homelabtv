package dev.homelabtv.data

import org.junit.Assert.assertEquals
import org.junit.Test

class TunerPreferenceTest {
    private data class Row(val id: Int, val number: String, val standard: BroadcastStandard)

    private val legacy = BroadcastStandard.ATSC_1
    private val nextGen = BroadcastStandard.ATSC_3
    private val unknown = BroadcastStandard.UNKNOWN
    private val lineup = listOf(
        Row(1, "2-1", legacy),
        Row(2, "2.1", nextGen),
        Row(3, "2.2", legacy),
        Row(4, "4.1", nextGen),
        Row(5, "4.10", legacy),
        Row(6, "5.1", unknown),
        Row(7, "5.1", nextGen),
        Row(8, "5.1", legacy),
        Row(9, "6.1", unknown),
        Row(10, "6.1", nextGen),
        Row(11, "8.1", legacy),
        Row(12, "8.1", legacy),
    )

    private fun ids(preference: TunerPreference) =
        preferredLineup(lineup, preference, Row::number, Row::standard).map { it.id }

    @Test
    fun recognizesOnlyExplicitTerrestrialTypes() {
        assertEquals(legacy, BroadcastStandard.fromChannelType("TYPE_ATSC_T"))
        assertEquals(nextGen, BroadcastStandard.fromChannelType("TYPE_ATSC3_T"))
        assertEquals(unknown, BroadcastStandard.fromChannelType(null))
        assertEquals(unknown, BroadcastStandard.fromChannelType("TYPE_ATSC_C"))
        assertEquals(unknown, BroadcastStandard.fromChannelType("unknown"))
    }

    @Test
    fun defaultAndInvalidPreferenceShowEverything() {
        assertEquals(TunerPreference.SHOW_BOTH, TunerPreference.fromPreference(null))
        assertEquals(TunerPreference.SHOW_BOTH, TunerPreference.fromPreference("bad preference"))
        assertEquals(lineup.map { it.id }, ids(TunerPreference.SHOW_BOTH))
    }

    @Test
    fun preferAtsc1RemovesOnlyKnownNextGenAlternatives() {
        assertEquals(listOf(1, 3, 4, 5, 6, 8, 9, 10, 11, 12), ids(TunerPreference.PREFER_ATSC_1))
    }

    @Test
    fun preferAtsc3RemovesOnlyKnownLegacyAlternatives() {
        assertEquals(listOf(2, 3, 4, 5, 6, 7, 9, 10, 11, 12), ids(TunerPreference.PREFER_ATSC_3))
    }

    @Test
    fun preferencesRoundTripThroughStorage() {
        TunerPreference.entries.forEach { preference ->
            assertEquals(preference, TunerPreference.fromPreference(preference.name))
        }
    }
}
