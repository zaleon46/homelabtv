package dev.homelabtv.data

import com.google.gson.Gson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ProgramGenreTest {
    @Test
    fun `specific genres beat generic and conflicting tags`() {
        assertEquals(ProgramGenre.MOVIE, classifyProgramGenre(listOf("Series", "Comedy", "Movie")))
        assertEquals(ProgramGenre.SPORTS, classifyProgramGenre(listOf("News", "Sports", "Series")))
        assertEquals(ProgramGenre.COMEDY, classifyProgramGenre(listOf("Series", "Comedy", "Drama")))
        assertEquals(ProgramGenre.CHILDREN, classifyProgramGenre(listOf("Other", "Children", "Comedy")))
        assertEquals(ProgramGenre.COMEDY, classifyProgramGenre(listOf("Animated", "Comedy")))
    }

    @Test
    fun `TitanTV tags are case insensitive and use useful groups`() {
        assertEquals(ProgramGenre.MOVIE, classifyProgramGenre(listOf("Movie To Be Announced")))
        assertEquals(ProgramGenre.NEWS, classifyProgramGenre(listOf(" NEWS ")))
        assertEquals(ProgramGenre.DRAMA, classifyProgramGenre(listOf("Series", "Sci-Fi")))
        assertEquals(ProgramGenre.FACTUAL, classifyProgramGenre(listOf("Documentary")))
        assertEquals(ProgramGenre.GAME_SHOW, classifyProgramGenre(listOf("Game/Quiz")))
        assertEquals(ProgramGenre.RELIGIOUS, classifyProgramGenre(listOf("Religious")))
        assertEquals(ProgramGenre.PAID, classifyProgramGenre(listOf("Paid")))
    }

    @Test
    fun `talk and reality formats beat generic categories`() {
        assertEquals(ProgramGenre.TALK_SHOW, classifyProgramGenre(listOf("Information", "Talk Show")))
        assertEquals(ProgramGenre.TALK_SHOW, classifyProgramGenre(listOf("True", "Interview")))
        assertEquals(ProgramGenre.REALITY, classifyProgramGenre(listOf("True", "Crime", "Reality")))
        assertEquals(ProgramGenre.GAME_SHOW, classifyProgramGenre(listOf("Information", "Game/Quiz")))
        assertEquals(ProgramGenre.REALITY, classifyProgramGenre(listOf("True", "Crime"), title = "Cops Reloaded"))
        assertEquals(ProgramGenre.REALITY, classifyProgramGenre(listOf("True"), title = "Cheaters"))
        assertEquals(ProgramGenre.MOVIE, classifyProgramGenre(listOf("Movie"), title = "Cheaters"))
        assertEquals(ProgramGenre.OTHER, classifyProgramGenre(listOf("Series", "True", "Information")))
        assertEquals(ProgramGenre.FACTUAL, classifyProgramGenre(listOf("Information", "Food")))
        assertEquals(ProgramGenre.FACTUAL, classifyProgramGenre(listOf("Documentary", "Interview")))
    }

    @Test
    fun `known game show titles fill gaps without matching arbitrary titles`() {
        assertEquals(ProgramGenre.GAME_SHOW, classifyProgramGenre(null, title = "JEOPARDY!"))
        assertEquals(ProgramGenre.GAME_SHOW, classifyProgramGenre(listOf("Series", "Other"), title = "Family Feud"))
        assertEquals(ProgramGenre.GAME_SHOW, classifyProgramGenre(listOf("Information"), title = "Let's Make a Deal"))
        assertEquals(ProgramGenre.OTHER, classifyProgramGenre(null, title = "The Family Feud Documentary"))
        assertEquals(ProgramGenre.DRAMA, classifyProgramGenre(listOf("Drama"), title = "The Chase"))
        assertEquals(ProgramGenre.NEWS, classifyProgramGenre(null, flag = "News", title = "Jeopardy!"))
    }

    @Test
    fun `missing and broad tags recover the observed titles`() {
        assertEquals(ProgramGenre.NEWS, classifyProgramGenre(null, title = "Inside Edition"))
        assertEquals(ProgramGenre.NEWS, classifyProgramGenre(listOf("True"), title = "Dateline"))
        assertEquals(ProgramGenre.REALITY, classifyProgramGenre(null, title = "Snapped"))
        assertEquals(ProgramGenre.REALITY, classifyProgramGenre(listOf("True", "Crime")))
        assertEquals(ProgramGenre.TALK_SHOW, classifyProgramGenre(listOf("Comedy", "Talk Show")))
        assertEquals(ProgramGenre.TALK_SHOW, classifyProgramGenre(listOf("Series"), title = "Jimmy Kimmel Live!"))
        assertEquals(ProgramGenre.GAME_SHOW, classifyProgramGenre(listOf("Entertainment"), title = "Jeopardy!"))
        assertEquals(ProgramGenre.ENTERTAINMENT, classifyProgramGenre(listOf("Music")))
    }

    @Test
    fun `channel defaults use station identity only and respect specific genres`() {
        assertEquals(ProgramGenre.SPORTS, classifyProgramGenre(listOf("Information"), title = "All Women's Sports Network"))
        assertEquals(ProgramGenre.SPORTS, classifyProgramGenre(null, channelName = "14.4 WIIW-LD4"))
        assertEquals(ProgramGenre.FACTUAL, classifyProgramGenre(listOf("True"), title = "BarkTV"))
        assertEquals(ProgramGenre.FACTUAL, classifyProgramGenre(null, channelName = "14.8 WIIW-LD8"))
        assertEquals(ProgramGenre.PAID, classifyProgramGenre(listOf("Paid"), channelName = "14.4 WIIW-LD4"))
        assertEquals(ProgramGenre.OTHER, classifyProgramGenre(null, channelName = "14.4"))
        assertEquals(ProgramGenre.OTHER, classifyProgramGenre(null, channelName = "14.8 SOME-OTHER-STATION"))
    }

    @Test
    fun `guide audit corrects misleading provider metadata`() {
        assertEquals(ProgramGenre.FACTUAL, classifyProgramGenre(listOf("Series", "Sports"), title = "Namaste"))
        assertEquals(ProgramGenre.FACTUAL, classifyProgramGenre(listOf("Entertainment", "Series"), title = "Namaste"))
        assertEquals(ProgramGenre.MOVIE, classifyProgramGenre(listOf("Movie"), title = "Namaste"))
        assertEquals(ProgramGenre.REALITY, classifyProgramGenre(listOf("Series", "True"), title = "Pawn Stars"))
        assertEquals(ProgramGenre.REALITY, classifyProgramGenre(listOf("Series", "Other"), title = "Snapped: Killer Moms"))
        assertEquals(ProgramGenre.NEWS, classifyProgramGenre(listOf("Series", "True"), title = "48 Hours"))
        assertEquals(ProgramGenre.DRAMA, classifyProgramGenre(listOf("Series", "Documentary"), title = "MacGyver"))
        assertEquals(ProgramGenre.COMEDY, classifyProgramGenre(listOf("Series", "Sports"), title = "George Lopez"))
        assertEquals(ProgramGenre.SPORTS, classifyProgramGenre(listOf("Information"), title = "beIN SPORTS XTRA Programming"))
        assertEquals(ProgramGenre.PAID, classifyProgramGenre(listOf("Series", "Home"), title = "Susan Graver Style", channelName = "28.9 QVC"))
        assertEquals(ProgramGenre.PAID, classifyProgramGenre(listOf("Series", "Other"), title = "Holiday Special", channelName = "31.13 WJDE-D13"))
        assertEquals(ProgramGenre.OTHER, classifyProgramGenre(listOf("Other", "Series"), title = "To Be Announced", channelName = "28.9 QVC"))
        assertEquals(ProgramGenre.OTHER, classifyProgramGenre(listOf("Information", "Miscellaneous", "Series"), title = "Candy Christmas", channelName = "31.11 WJDE-D11"))
        assertEquals(ProgramGenre.ENTERTAINMENT, classifyProgramGenre(listOf("Series", "Other"), title = "GameLoop"))
        assertEquals(ProgramGenre.GAME_SHOW, classifyProgramGenre(listOf("Series", "Other"), title = "Piensa Rápido"))
    }

    @Test
    fun `automotive and outdoor lifestyle programs override misleading sports tags`() {
        val sports = listOf("Series", "Sports")
        assertEquals(ProgramGenre.GAME_SHOW, classifyProgramGenre(sports, title = "Scrabble"))
        for (title in listOf(
            "Carcass", "Truck Tech", "Detroit Muscle", "Engine Power",
            "Power Nation Builds", "Music City Trucks", "Blacktop Speed Shop",
            "Field & Stream", "Dirt & Trails", "Saltwater Experience",
            "Charlie Moore: No Offense", "Classic Restos",
        )) {
            assertEquals(title, ProgramGenre.FACTUAL, classifyProgramGenre(sports, title = title, channelName = "4.2 WSMV-TSN"))
        }
        // Actual competitive events and motorsports keep their sports color.
        for (title in listOf("Alabama Bass Trail", "Scott Martin Challenge", "College Basketball", "Moto America", "Formula 1 Racing")) {
            assertEquals(title, ProgramGenre.SPORTS, classifyProgramGenre(sports, title = title, channelName = "4.2 WSMV-TSN"))
        }
        assertEquals(ProgramGenre.MOVIE, classifyProgramGenre(listOf("Movie", "Sports"), title = "Scrabble"))
    }

    @Test
    fun `older caches and generic categories remain neutral`() {
        assertEquals(ProgramGenre.OTHER, classifyProgramGenre(null))
        assertEquals(ProgramGenre.OTHER, classifyProgramGenre(listOf("Series", "Other", "Miscellaneous")))
        assertEquals(ProgramGenre.NEWS, classifyProgramGenre(null, "News"))
        val oldProgram = Gson().fromJson("""{"title":"Old cache"}""", Program::class.java)
        assertNull(oldProgram.categories)
        assertEquals(ProgramGenre.OTHER, classifyProgramGenre(oldProgram.categories, oldProgram.flag))
    }
}
