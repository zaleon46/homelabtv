package dev.homelabtv.data

import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GuideScheduleIndexTest {
    private fun program(title: String, start: Long?, stop: Long?) =
        Program(title, start?.toString(), stop?.toString(), null, null, null)

    private fun parse(value: String?): Long? = value?.toLongOrNull()

    @Test
    fun `indexed ranges match original including overlapping gaps and equal starts`() {
        val programs = listOf(
            program("Late", 90, 110), program("Long", 0, 120),
            program("Overlap", 20, 40), program("Equal start", 0, 130),
            program("Gap after", 150, 200), program("Unknown", null, 60),
            program("Invalid", 120, 110),
        )
        val schedule = IndexedSchedule.build(programs, ::parse)
        for (start in -10L..210L step 5) {
            for (span in listOf(1L, 15L, 40L, 200L)) {
                assertEquals(buildSlots(programs, start, start + span, ::parse), schedule.slots(start, start + span))
            }
        }
        assertTrue(schedule.contains(119))
        assertTrue(schedule.contains(129))
        assertFalse(schedule.contains(140))
        assertFalse(schedule.contains(200))
    }

    @Test
    fun `indexed selection matches full scans for randomized shuffled schedules`() {
        val random = Random(42)
        repeat(20) {
            val programs = List(400) { i ->
                val start = random.nextLong(0, 1_000)
                program("P$i", start, start + random.nextLong(-5, 60))
            }.shuffled(random)
            val schedule = IndexedSchedule.build(programs, ::parse)
            repeat(100) {
                val start = random.nextLong(-20, 1_100)
                val end = start + random.nextLong(1, 180)
                assertEquals(buildSlots(programs, start, end, ::parse), schedule.slots(start, end))
            }
        }
    }

    @Test
    fun `merged simulcasts reuse the same indexed schedule`() {
        val programs = listOf(program("Now", 100, 200), program("Later", 240, 340))
        val channel = ChannelGuide("4.1", "x", "NBC", null, programs)
        var calls = 0
        val times = GuideTimeIndex.build(listOf(channel)) { calls++; parse(it) }
        val index = GuideScheduleIndex.build(listOf(channel), times)
        val duplicate = channel.copy(tunerChannelId = 77)
        val expected = buildSlots(programs, 150, 300, ::parse)
        assertEquals(expected, index.slots(duplicate, 150, 300, times))
        assertEquals(4, calls)
        assertEquals(100L, index.firstStart)
        assertEquals(340L, index.lastStop)
    }

    @Test
    fun `useful cache delays first refresh while missing expired or future only guide does not`() {
        val hour = 60L * 60 * 1000
        val now = 100 * hour
        fun index(start: Long, stop: Long): GuideScheduleIndex {
            val channel = ChannelGuide("4.1", "x", "NBC", null, listOf(program("Show", start, stop)))
            val times = GuideTimeIndex.build(listOf(channel), ::parse)
            return GuideScheduleIndex.build(listOf(channel), times)
        }
        val useful = index(now - hour, now + 4 * hour)
        assertEquals(INITIAL_CACHE_REFRESH_MS, initialGuideRefreshDelay(useful, now))
        assertEquals(0L, initialGuideRefreshDelay(index(now - hour, now), now))
        assertEquals(0L, initialGuideRefreshDelay(index(now + hour, now + 10 * hour), now))
        assertEquals(0L, initialGuideRefreshDelay(index(now - hour, now + hour), now))
        assertEquals(0L, initialGuideRefreshDelay(GuideScheduleIndex.EMPTY, now))
        assertEquals(INITIAL_CACHE_REFRESH_MS, failedGuideRefreshDelay(useful, now))
        assertEquals(60_000L, failedGuideRefreshDelay(GuideScheduleIndex.EMPTY, now))
    }
}
