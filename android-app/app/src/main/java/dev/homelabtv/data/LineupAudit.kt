package dev.homelabtv.data

/** Virtual number and station name only; no tuner IDs or credentials. */
internal data class ScannedStation(val number: String, val name: String)

internal data class UnmappedStation(
    val number: String,
    val names: List<String>,
    val nameFallbackNumbers: List<String>,
)

internal data class LineupAudit(
    val tunerRows: Int,
    val distinctNumbers: Int,
    val serverMappings: Int,
    val exactMatches: Int,
    val unmapped: List<UnmappedStation>,
    val emptySchedules: List<ChannelGuide>,
    val serverOnly: List<ChannelGuide>,
)

/**
 * Audit explicit virtual-number mappings, independently of tuner preference.
 * Name fallbacks can still supply listings but do not replace explicit mappings.
 * Duplicate ATSC rows sharing a number require only one server mapping.
 */
internal fun auditLineup(scanned: List<ScannedStation>, guide: List<ChannelGuide>): LineupAudit {
    val stationsByNumber = scanned.groupBy { normalizeChannelNumber(it.number) }
    val mappingsByNumber = guide.groupBy { normalizeChannelNumber(it.physical_channel) }
    val unmapped = stationsByNumber.mapNotNull { (number, stations) ->
        if (number in mappingsByNumber) return@mapNotNull null
        UnmappedStation(
            number = number,
            names = stations.map { it.name }.distinct(),
            // Match the same case-insensitive name fallback used by forChannel.
            nameFallbackNumbers = stations.mapNotNull { station ->
                guide.firstOrNull { it.name?.equals(station.name, ignoreCase = true) == true }
                    ?.physical_channel?.let(::normalizeChannelNumber)
            }.distinct(),
        )
    }.sortedWith(compareBy({ channelMajor(it.number) }, { channelMinor(it.number) }))
    val serverOnly = guide.filter { normalizeChannelNumber(it.physical_channel) !in stationsByNumber }
    val emptySchedules = guide.filter {
        normalizeChannelNumber(it.physical_channel) in stationsByNumber && it.safePrograms.isEmpty()
    }
    return LineupAudit(
        tunerRows = scanned.size,
        distinctNumbers = stationsByNumber.size,
        serverMappings = guide.size,
        exactMatches = stationsByNumber.keys.count { it in mappingsByNumber },
        unmapped = unmapped,
        emptySchedules = emptySchedules,
        serverOnly = serverOnly,
    )
}
