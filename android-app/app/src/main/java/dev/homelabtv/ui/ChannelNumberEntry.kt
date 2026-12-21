package dev.homelabtv.ui

import dev.homelabtv.data.channelMajor
import dev.homelabtv.data.channelMinor
import dev.homelabtv.data.normalizeChannelNumber
import dev.homelabtv.data.numberPrefixComplete

enum class NumberEntryMode {
    /** Learn from the scanned lineup: complete a prefix as soon as it's unambiguous. */
    AUTO,
    /** Majors are always two digits: 6.1 is typed "06". */
    LEADING_ZERO,
    /** A first digit above the configurable threshold completes the major by itself. */
    QUICK,
}

/** Complete the major according to the chosen remote-entry mode and visible lineup. */
internal fun majorEntryComplete(
    prefix: String,
    numbers: List<String?>,
    mode: NumberEntryMode,
    quickThreshold: Int,
): Boolean {
    if (prefix.isEmpty()) return false
    return when (mode) {
        NumberEntryMode.LEADING_ZERO -> prefix.length >= 2
        NumberEntryMode.QUICK ->
            prefix.length >= 2 || prefix.first() - '0' > quickThreshold
        NumberEntryMode.AUTO -> {
            val majors = numbers.mapNotNull {
                normalizeChannelNumber(it).substringBefore('.').toIntOrNull()?.toString()
            }.toSet()
            when {
                majors.isEmpty() -> prefix.length >= 2
                prefix == "0" -> false
                prefix.startsWith("0") -> true
                else -> numberPrefixComplete(prefix, majors) || prefix.length >= 3
            }
        }
    }
}

internal fun minorEntryComplete(entry: String, numbers: List<String?>, mode: NumberEntryMode): Boolean {
    val minorPart = entry.substringAfter('.', "")
    if (minorPart.length >= 2) return true
    if (minorPart.isEmpty() || mode != NumberEntryMode.AUTO) return false
    val major = entry.substringBefore('.').toIntOrNull() ?: return false
    val minors = numbers.filter { channelMajor(it) == major }
        .map { normalizeChannelNumber(it).substringAfter('.', "") }
        .filter { it.isNotEmpty() }
        .toSet()
    return minors.isNotEmpty() && numberPrefixComplete(minorPart, minors)
}

internal fun appendChannelDigit(entry: String, digit: Int, majorComplete: (String) -> Boolean): String {
    if ('.' in entry) return if (entry.substringAfter('.').length < 2) entry + digit else entry
    val next = entry + digit
    return if (majorComplete(next)) "$next." else next
}

/** An explicit decimal (or dash) ends the major even if its prefix is ambiguous.
 * If the entry mode already inserted a decimal, do not insert a second one. */
internal fun appendChannelSeparator(entry: String): String =
    if (entry.isNotEmpty() && '.' !in entry) "$entry." else entry

/** Major-only entry prefers .1, then the lowest subchannel. Exact matches win;
 * duplicates retain lineup order, with no hidden channels considered. */
internal fun guideChannelIndex(entry: String, numbers: List<String?>): Int? {
    val cleaned = entry.trim().trimEnd('.')
    if (!cleaned.matches(Regex("[0-9]+(\\.[0-9]{1,2})?"))) return null
    val major = cleaned.substringBefore('.').toIntOrNull() ?: return null
    val minor = cleaned.substringAfter('.', "").toIntOrNull()
    val matches = numbers.indices.filter {
        normalizeChannelNumber(numbers[it]).substringBefore('.').toIntOrNull() == major
    }
    return if (minor != null) {
        matches.firstOrNull { channelMinor(numbers[it]) == minor }
    } else {
        matches.firstOrNull { channelMinor(numbers[it]) == 1 }
            ?: matches.minByOrNull { channelMinor(numbers[it]) }
    }
}
