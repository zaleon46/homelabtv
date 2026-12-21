package dev.homelabtv.ui.guide

import dev.homelabtv.data.ChannelGuide
import dev.homelabtv.data.GuideGenreIndex
import dev.homelabtv.data.GuideSlot
import dev.homelabtv.data.Program
import dev.homelabtv.data.ProgramGenre
import dev.homelabtv.data.buildSlots
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GuideCategoryFilterTest {
    private fun program(title: String, categories: List<String>? = null) =
        Program(title, null, null, null, null, null, categories = categories)

    @Test
    fun `category matches resolved genres including corrected titles but excludes gaps`() {
        val news = GuideSlot.Show(program("60 Minutes"), 0, 20)
        val history = GuideSlot.Show(program("History with David Rubenstein"), 20, 40)
        val drama = GuideSlot.Show(program("Fictional series", listOf("Series", "Drama")), 40, 60)
        val gap = GuideSlot.Gap(60, 100)
        val slots = listOf(news, history, drama, gap)
        assertEquals(listOf(news), matchingCategorySlots(slots, null, ProgramGenre.NEWS, GuideGenreIndex.EMPTY))
        assertEquals(listOf(history), matchingCategorySlots(slots, null, ProgramGenre.FACTUAL, GuideGenreIndex.EMPTY))
        assertEquals(listOf(drama), matchingCategorySlots(slots, null, ProgramGenre.DRAMA, GuideGenreIndex.EMPTY))
        assertTrue(matchingCategorySlots(slots, null, ProgramGenre.OTHER, GuideGenreIndex.EMPTY).isEmpty())
    }

    @Test
    fun `filter only considers programs overlapping the built view`() {
        val movie = program("A film", listOf("Movie")).copy(start = "10", stop = "30")
        val sports = program("A game", listOf("Sports")).copy(start = "30", stop = "50")
        val slots = buildSlots(listOf(movie, sports), 25, 30) { it?.toLongOrNull() }
        assertEquals(listOf(GuideSlot.Show(movie, 25, 30)),
            matchingCategorySlots(slots, null, ProgramGenre.MOVIE, GuideGenreIndex.EMPTY))
        assertTrue(matchingCategorySlots(slots, null, ProgramGenre.SPORTS, GuideGenreIndex.EMPTY).isEmpty())
    }

    @Test
    fun `focus prefers the current matching channel then another airing`() {
        val a = GuideCategoryMatch(0, 0, 20)
        val b = GuideCategoryMatch(1, 5, 25)
        val c = GuideCategoryMatch(2, 30, 50)
        val matches = listOf(a, b, c)
        assertEquals(b, chooseCategoryFocus(matches, 1, 10))
        assertEquals(a, chooseCategoryFocus(matches, 2, 10))
        assertEquals(c, chooseCategoryFocus(matches, 0, 25))
    }

    @Test
    fun `focus uses the earliest upcoming and most recent past match or null`() {
        val a = GuideCategoryMatch(0, 40, 60)
        val b = GuideCategoryMatch(1, 20, 30)
        val matches = listOf(a, b)
        assertEquals(b, chooseCategoryFocus(matches, 0, 10))
        assertEquals(a, chooseCategoryFocus(matches, 1, 100))
        assertNull(chooseCategoryFocus(emptyList(), null, 0))
    }

    @Test
    fun `visible range derives from viewport width scroll and density`() {
        val hour = 3_600_000L
        val start = 10 * hour
        val end = start + 24 * hour
        assertEquals(CategoryTimeRange(start, start + 3 * hour),
            visibleCategoryRange(start, end, 0, 720, 4.0))
        assertEquals(CategoryTimeRange(start + hour, start + 4 * hour),
            visibleCategoryRange(start, end, 480, 1440, 8.0))
        assertEquals(CategoryTimeRange(start, start + 2 * hour),
            visibleCategoryRange(start, end, 0, 480, 4.0))
    }

    @Test
    fun `visible range clamps near the end and handles unmeasured layout`() {
        val hour = 3_600_000L
        assertEquals(CategoryTimeRange(21 * hour, 24 * hour),
            visibleCategoryRange(0, 24 * hour, Int.MAX_VALUE, 720, 4.0))
        assertEquals(CategoryTimeRange(0, hour),
            visibleCategoryRange(0, hour, 0, 720, 4.0))
        assertNull(visibleCategoryRange(0, 24 * hour, 0, 0, 4.0))
        assertNull(visibleCategoryRange(0, 24 * hour, 0, 720, 0.0))
    }

    @Test
    fun `longer choices look ahead from visible start and respect end of schedule`() {
        val hour = 3_600_000L
        val visible = CategoryTimeRange(20 * hour, 23 * hour)
        assertEquals(visible, categorySearchRange(visible, GuideCategoryScope.VISIBLE, 48 * hour))
        assertEquals(CategoryTimeRange(20 * hour, 26 * hour),
            categorySearchRange(visible, GuideCategoryScope.SIX_HOURS, 48 * hour))
        assertEquals(CategoryTimeRange(20 * hour, 32 * hour),
            categorySearchRange(visible, GuideCategoryScope.TWELVE_HOURS, 48 * hour))
        assertEquals(CategoryTimeRange(20 * hour, 44 * hour),
            categorySearchRange(visible, GuideCategoryScope.DAY, 48 * hour))
        assertEquals(CategoryTimeRange(20 * hour, 25 * hour),
            categorySearchRange(visible, GuideCategoryScope.DAY, 25 * hour))
    }

    @Test
    fun `match only programs overlapping the chosen half open interval`() {
        val film = program("A film", listOf("Movie"))
        val endsAtStart = GuideSlot.Show(film, 0, 10)
        val overlapsStart = GuideSlot.Show(film, 5, 15)
        val inside = GuideSlot.Show(film, 15, 20)
        val overlapsEnd = GuideSlot.Show(film, 20, 35)
        val startsAtEnd = GuideSlot.Show(film, 30, 40)
        val slots = listOf(endsAtStart, overlapsStart, inside, overlapsEnd, startsAtEnd)
        assertEquals(listOf(overlapsStart, inside, overlapsEnd),
            matchingCategorySlots(slots, null, ProgramGenre.MOVIE, GuideGenreIndex.EMPTY, CategoryTimeRange(10, 30)))
    }

    @Test
    fun `visible is the default and valid saved ranges are restored`() {
        assertEquals(GuideCategoryScope.VISIBLE, GuideCategoryScope.fromPreference(null))
        assertEquals(GuideCategoryScope.VISIBLE, GuideCategoryScope.fromPreference("unknown"))
        assertEquals(GuideCategoryScope.TWELVE_HOURS, GuideCategoryScope.fromPreference("TWELVE_HOURS"))
    }

    @Test
    fun `longer scope can match a show beyond the current render window`() {
        val film = program("A film", listOf("Movie")).copy(start = "110", stop = "130")
        val channel = ChannelGuide("5.3", null, "Movies", null, listOf(film))
        val slots = buildSlots(channel.safePrograms, 0, 100) { it?.toLongOrNull() }
        assertFalse(channelMatchesCategory(channel, slots, 100, CategoryTimeRange(70, 100),
            ProgramGenre.MOVIE, GuideGenreIndex.EMPTY) { it?.toLongOrNull() })
        assertTrue(channelMatchesCategory(channel, slots, 100, CategoryTimeRange(70, 120),
            ProgramGenre.MOVIE, GuideGenreIndex.EMPTY) { it?.toLongOrNull() })
    }
}
