package dev.homelabtv.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LineupAuditTest {
    private val program = Program("Test show", null, null, null, null, null)
    private fun mapping(number: String, name: String, programs: List<Program> = listOf(program)) =
        ChannelGuide(number, "id-$number", name, null, programs)

    @Test
    fun `duplicates share one mapping and display number punctuation is normalized`() {
        val scanned = listOf(
            ScannedStation("5-1", "CBS HD"),
            ScannedStation("5.1", "CBS NextGen"),
            ScannedStation("5.2", "ION"),
        )
        val result = auditLineup(scanned, listOf(mapping("5.1", "CBS"), mapping("5-2", "ION")))
        assertEquals(3, result.tunerRows)
        assertEquals(2, result.distinctNumbers)
        assertEquals(2, result.exactMatches)
        assertEquals(2, result.serverMappings)
        assertTrue(result.unmapped.isEmpty())
        assertTrue(result.serverOnly.isEmpty())
    }

    @Test
    fun `unmapped empty and server only are distinct results`() {
        val scanned = listOf(
            ScannedStation("6.10", "New C"),
            ScannedStation("6.2", "New A"),
            ScannedStation("6-2", "New B"),
            ScannedStation("7.1", "Mapped"),
        )
        val result = auditLineup(scanned, listOf(mapping("7.1", "Mapped", emptyList()), mapping("8.1", "Old")))
        assertEquals(1, result.exactMatches)
        assertEquals(listOf("6.2", "6.10"), result.unmapped.map { it.number })
        assertEquals(listOf("New A", "New B"), result.unmapped.first().names)
        assertEquals(listOf("7.1"), result.emptySchedules.map { it.physical_channel })
        assertEquals(listOf("8.1"), result.serverOnly.map { it.physical_channel })
    }

    @Test
    fun `name fallback is reported without counting it as an explicit number match`() {
        val result = auditLineup(
            listOf(ScannedStation("10.2", "Network")),
            listOf(mapping("10.1", "network")),
        )
        assertEquals(0, result.exactMatches)
        assertEquals(listOf("10.1"), result.unmapped.single().nameFallbackNumbers)
        assertEquals("10.1", result.serverOnly.single().physical_channel)
    }

    @Test
    fun `an empty successful guide has no explicit mappings`() {
        val result = auditLineup(listOf(ScannedStation("2.1", "Station")), emptyList())
        assertEquals(0, result.serverMappings)
        assertEquals("2.1", result.unmapped.single().number)
        assertTrue(result.emptySchedules.isEmpty())
        assertTrue(result.serverOnly.isEmpty())
    }
}
