package dev.homelabtv.data

import org.junit.Assert.assertEquals
import org.junit.Test

class GuideGenreIndexTest {
    private fun program(
        title: String,
        category: String,
        episode: String?,
    ) = Program(
        title = title,
        start = null,
        stop = null,
        description = null,
        poster_url = null,
        backdrop_url = null,
        episode_title = episode,
        categories = listOf("Series", category),
    )

    private fun channel(name: String, programs: List<Program>) =
        ChannelGuide("1.1", name, name, null, programs)

    @Test
    fun `strong agreement reconciles missing and conflicting episodes`() {
        val dramas = (1..4).map { program("Sample Series", "Drama", "Episode ${it}") }
        val conflicting = program("Sample Series", "Sports", "Episode 5")
        val missing = program("Sample Series", "Information", "Episode 6")
        val programs = dramas + conflicting + missing
        val index = GuideGenreIndex.build(listOf(channel("Station A", programs)))
        programs.forEach { assertEquals(ProgramGenre.DRAMA, index.genre("Station A", it)) }
        // The original tags remain available for diagnostics.
        assertEquals(listOf("Series", "Sports"), conflicting.categories)
    }

    @Test
    fun `ambiguous same-name series are not forced into one genre`() {
        val dramas = (1..4).map { program("The Doctors", "Drama", "Drama ${it}") }
        val health = (1..4).map { program("The Doctors", "Health", "Health ${it}") }
        val unknown = program("The Doctors", "Other", "Unknown")
        val index = GuideGenreIndex.build(listOf(channel("Station A", dramas + health + unknown)))
        assertEquals(ProgramGenre.DRAMA, index.genre("Station A", dramas.first()))
        assertEquals(ProgramGenre.FACTUAL, index.genre("Station A", health.first()))
        assertEquals(ProgramGenre.OTHER, index.genre("Station A", unknown))
    }

    @Test
    fun `repeat airings do not fabricate independent evidence`() {
        val repeats = (1..20).map { program("Sample Series", "Comedy", "Same Episode") }
        val missing = program("Sample Series", "Other", "Another Episode")
        val index = GuideGenreIndex.build(listOf(channel("Station A", repeats + missing)))
        assertEquals(ProgramGenre.OTHER, index.genre("Station A", missing))
    }

    @Test
    fun `genres do not leak across stations or into same-title movies`() {
        val dramas = (1..4).map { program("Sample Series", "Drama", "Episode ${it}") }
        val movie = program("Sample Series", "Movie", "Movie")
        val missingA = program("Sample Series", "Other", "Unknown A")
        val missingB = program("Sample Series", "Other", "Unknown B")
        val index = GuideGenreIndex.build(listOf(
            channel("Station A", dramas + movie + missingA),
            channel("Station B", listOf(missingB)),
        ))
        assertEquals(ProgramGenre.MOVIE, index.genre("Station A", movie))
        assertEquals(ProgramGenre.OTHER, index.genre("Station A", missingA))
        assertEquals(ProgramGenre.OTHER, index.genre("Station B", missingB))
    }

    @Test
    fun `build can be used with no cache or a newly refreshed guide`() {
        val namaste = program("Namaste", "Sports", "Yoga")
        assertEquals(ProgramGenre.FACTUAL, GuideGenreIndex.EMPTY.genre("Station A", namaste))
        val index = GuideGenreIndex.build(emptyList())
        assertEquals(ProgramGenre.FACTUAL, index.genre("Station A", namaste))
    }
}
