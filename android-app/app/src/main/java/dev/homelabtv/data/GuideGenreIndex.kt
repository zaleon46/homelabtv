package dev.homelabtv.data

import java.util.IdentityHashMap

/**
 * Resolve episode colors once per downloaded/cached schedule, not on guide open.
 * Program identities remain intact when mergeGuide attaches server listings to
 * tuner rows. Never change the upstream tags or write inferred genres to disk.
 */
class GuideGenreIndex private constructor(
    private val genres: IdentityHashMap<Program, ProgramGenre>,
) {
    fun genre(channelName: String?, program: Program): ProgramGenre =
        genres[program] ?: classifyProgramGenre(program.categories, program.flag, program.title, channelName)

    companion object {
        val EMPTY = GuideGenreIndex(IdentityHashMap())

        fun build(channels: List<ChannelGuide>): GuideGenreIndex {
            val resolved = IdentityHashMap<Program, ProgramGenre>()
            val classifier = GuideGenreClassifier()
            for (channel in channels) {
                // Scope consensus to a single lineup entry. A title can denote
                // different series, movies or formats on different stations.
                val series = mutableMapOf<String, MutableList<Program>>()
                val stationGenre = classifier.stationGenre(channel.displayName)
                for (program in channel.safePrograms) {
                    resolved[program] = classifier.classify(program, stationGenre)
                    val title = classifier.normalizedTitle(program.title)
                    if (!isGenericGenreTitle(title)) {
                        series.getOrPut(title) { mutableListOf() }.add(program)
                    }
                }
                for (episodes in series.values) {
                    if (episodes.size < 3) continue
                    // Never recolor a movie, paid program, or same-name mix of
                    // movies/paid programming with a series.
                    if (episodes.any { resolved[it] == ProgramGenre.MOVIE || resolved[it] == ProgramGenre.PAID }) continue
                    if (episodes.none { p -> p.categories.orEmpty().any { it.equals("Series", ignoreCase = true) } }) continue

                    // Count distinctive episodes, not repeated broadcasts of
                    // a single episode. Same-name shows with conflicting tags
                    // must not be forced into one genre without strong evidence.
                    val evidence = mutableSetOf<Pair<String, ProgramGenre>>()
                    for (program in episodes) {
                        val genre = resolved[program] ?: continue
                        if (genre == ProgramGenre.OTHER) continue
                        val identity = program.episode_title?.trim()?.takeIf { it.isNotEmpty() }
                            ?: program.description?.trim()?.takeIf { it.isNotEmpty() }
                            ?: continue
                        evidence.add(identity to genre)
                    }
                    val votes = evidence.groupingBy { it.second }.eachCount()
                    val winner = votes.maxByOrNull { it.value } ?: continue
                    // A vague entertainment label is not strong enough to
                    // override more meaningful categories in other episodes.
                    if (winner.key == ProgramGenre.ENTERTAINMENT || winner.value < 3) continue
                    if (winner.value * 5 < evidence.size * 4) continue // at least 80%
                    for (episode in episodes) {
                        resolved[episode] = winner.key
                    }
                }
            }
            return GuideGenreIndex(resolved)
        }
    }
}
