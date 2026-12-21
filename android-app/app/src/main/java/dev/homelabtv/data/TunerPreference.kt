package dev.homelabtv.data

/** Only classify explicit terrestrial broadcast types reported by TvContract. */
enum class BroadcastStandard(val label: String) {
    ATSC_1("ATSC 1.0"),
    ATSC_3("ATSC 3.0"),
    UNKNOWN("Unknown");

    companion object {
        fun fromChannelType(type: String?): BroadcastStandard = when (type) {
            "TYPE_ATSC_T" -> ATSC_1
            "TYPE_ATSC3_T" -> ATSC_3
            else -> UNKNOWN
        }
    }
}

enum class TunerPreference(val label: String, val preferred: BroadcastStandard?) {
    SHOW_BOTH("Show both", null),
    PREFER_ATSC_1("Prefer ATSC 1.0", BroadcastStandard.ATSC_1),
    PREFER_ATSC_3("Prefer ATSC 3.0", BroadcastStandard.ATSC_3);

    companion object {
        fun fromPreference(value: String?): TunerPreference =
            entries.firstOrNull { it.name == value } ?: SHOW_BOTH
    }
}

/**
 * Preserve lineup order. Hide only a known opposite standard when the exact
 * normalized virtual channel has a known preferred version. Never hide unknown
 * types or channels available only in the nonpreferred standard.
 */
internal fun <T> preferredLineup(
    channels: List<T>,
    preference: TunerPreference,
    numberOf: (T) -> String,
    standardOf: (T) -> BroadcastStandard,
): List<T> {
    val preferred = preference.preferred ?: return channels
    val alternate = if (preferred == BroadcastStandard.ATSC_1) {
        BroadcastStandard.ATSC_3
    } else {
        BroadcastStandard.ATSC_1
    }
    val preferredNumbers = channels.asSequence()
        .filter { standardOf(it) == preferred }
        .map { normalizeChannelNumber(numberOf(it)) }
        .filter { it.isNotEmpty() }
        .toSet()
    return channels.filterNot {
        standardOf(it) == alternate && normalizeChannelNumber(numberOf(it)) in preferredNumbers
    }
}
