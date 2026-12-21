package dev.homelabtv.ui

import dev.homelabtv.data.normalizeChannelNumber

private val pickerEntryPattern = Regex("[0-9]+(\\.[0-9]{0,2})?")
private val pickerChannelPattern = Regex("[0-9]+(\\.[0-9]+)?")

/** An automatically inserted decimal should not narrow the initial prefix list. */
internal fun channelPickerSearchEntry(entry: String, explicitSeparator: Boolean): String =
    if (explicitSeparator) entry else entry.trimEnd('.')

/**
 * Search the visible, scanned tuner lineup, not the server guide. The indices
 * retain lineup order and keep duplicate virtual numbers as separate choices.
 */
internal fun channelPickerMatches(entry: String, numbers: List<String?>): List<Int> {
    if (!entry.matches(pickerEntryPattern)) return emptyList()
    val majorPart = entry.substringBefore('.')
    val majorNumber = majorPart.toIntOrNull() ?: return emptyList()
    val minorPart = entry.substringAfter('.', "")
    val hasSeparator = '.' in entry

    fun matchesPrefix(number: Int, prefix: String): Boolean {
        if (prefix == "0") return number in 0..9
        if (prefix.startsWith('0')) return number == prefix.toIntOrNull()
        return number.toString().startsWith(prefix)
    }

    return numbers.indices.filter { index ->
        val number = normalizeChannelNumber(numbers[index])
        if (!number.matches(pickerChannelPattern)) return@filter false
        val major = number.substringBefore('.').toIntOrNull() ?: return@filter false
        val minor = number.substringAfter('.', "0").toIntOrNull() ?: return@filter false
        (if (hasSeparator) major == majorNumber else matchesPrefix(major, majorPart)) &&
            (minorPart.isEmpty() || matchesPrefix(minor, minorPart))
    }
}

/** Prefer the same default as direct number entry; otherwise the first match. */
internal fun channelPickerInitialIndex(entry: String, numbers: List<String?>, matches: List<Int>): Int {
    val exact = guideChannelIndex(entry, numbers) ?: return 0
    return matches.indexOf(exact).takeIf { it >= 0 } ?: 0
}

/** Automatic tuning is safe only for one exact, fully specified subchannel. */
internal fun channelPickerAutomaticIndex(entry: String, numbers: List<String?>, matches: List<Int>): Int? {
    if (entry.substringAfter('.', "").isEmpty()) return null
    val onlyMatch = matches.singleOrNull() ?: return null
    return onlyMatch.takeIf { guideChannelIndex(entry, numbers) == it }
}

/** Keep a bounded viewport around the selection without moving focus to the tuner. */
internal fun channelPickerWindow(size: Int, selected: Int, visible: Int): IntRange {
    if (size <= 0 || visible <= 0) return IntRange.EMPTY
    val count = minOf(size, visible)
    val first = (selected.coerceIn(0, size - 1) - count / 2).coerceIn(0, size - count)
    return first until (first + count)
}

internal fun channelPickerStep(size: Int, selected: Int, delta: Int): Int =
    if (size <= 0) 0 else (selected + delta).coerceIn(0, size - 1)
