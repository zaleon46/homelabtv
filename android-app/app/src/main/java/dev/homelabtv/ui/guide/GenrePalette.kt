package dev.homelabtv.ui.guide

import androidx.compose.ui.graphics.Color
import dev.homelabtv.data.ProgramGenre

/** Distinct, high-contrast backgrounds for a dark TV guide. */
internal fun ProgramGenre.cellColor(): Color? = when (this) {
    ProgramGenre.MOVIE -> Color(0xFF563878)
    ProgramGenre.SPORTS -> Color(0xFF244D77)
    ProgramGenre.NEWS -> Color(0xFF753A35)
    ProgramGenre.COMEDY -> Color(0xFF285D39)
    ProgramGenre.DRAMA -> Color(0xFF754D27)
    ProgramGenre.CHILDREN -> Color(0xFF1F6667)
    ProgramGenre.FACTUAL -> Color(0xFF59691F)
    ProgramGenre.ENTERTAINMENT -> Color(0xFF883160)
    ProgramGenre.GAME_SHOW -> Color(0xFF79D2A2)
    ProgramGenre.REALITY -> Color(0xFFDE829A)
    ProgramGenre.TALK_SHOW -> Color(0xFFB8A2EA)
    ProgramGenre.RELIGIOUS -> Color(0xFFA99987)
    ProgramGenre.PAID -> Color(0xFFAD9028)
    ProgramGenre.OTHER -> null
}

// Brighter cells need dark lettering to remain readable at TV distance.
private fun ProgramGenre.usesDarkText(): Boolean = when (this) {
    ProgramGenre.PAID, ProgramGenre.RELIGIOUS, ProgramGenre.GAME_SHOW,
    ProgramGenre.REALITY, ProgramGenre.TALK_SHOW -> true
    else -> false
}

internal fun ProgramGenre.cellTitleColor(): Color =
    if (usesDarkText()) Color(0xFF141414) else Color.White

internal fun ProgramGenre.cellSecondaryColor(): Color =
    if (usesDarkText()) Color(0xFF28210E) else Color(0xFFE6E6E6)
