package dev.homelabtv.ui.guide

/**
 * Logical dp/sp sizes, shared by the grid, preview frame and actual TvView.
 * Standard exactly preserves the existing layout. Actual row count depends
 * on the display's logical height and is always rounded down to whole rows.
 */
data class GuideLayoutMetrics(
    val rowHeight: Int = 48,
    val heroHeight: Int = 144,
    val previewWidth: Int = 224,
    val previewHeight: Int = 126,
    val previewTop: Int = 9,
    val previewEnd: Int = 24,
    val programTitleSize: Int = 13,
    val programTitleLine: Int = 17,
    val secondarySize: Int = 11,
    val secondaryLine: Int = 14,
    val channelNumberSize: Int = 14,
    val channelNumberLine: Int = 17,
    val logoSize: Int = 30,
    val cellVerticalPadding: Int = 4,
    val gapSize: Int = 12,
    val heroTitleSize: Int = 23,
    val heroTitleLine: Int = 28,
    val heroMetaSize: Int = 13,
    val heroMetaLine: Int = 16,
    val heroDescriptionSize: Int = 14,
    val heroDescriptionLine: Int = 18,
    val heroDescriptionLines: Int = 3,
)

enum class GuideDensity(val label: String, val metrics: GuideLayoutMetrics) {
    LARGE(
        "Large (4-5 rows)",
        GuideLayoutMetrics(
            rowHeight = 62, heroHeight = 174,
            previewWidth = 272, previewHeight = 153,
            programTitleSize = 16, programTitleLine = 20,
            secondarySize = 13, secondaryLine = 17,
            channelNumberSize = 16, channelNumberLine = 20,
            logoSize = 36, cellVerticalPadding = 6, gapSize = 14,
            heroTitleSize = 25, heroTitleLine = 30,
            heroMetaSize = 14, heroMetaLine = 18,
            heroDescriptionSize = 16, heroDescriptionLine = 21,
        ),
    ),
    STANDARD("Standard (7 rows)", GuideLayoutMetrics()),
    COMPACT(
        "Compact (9 rows)",
        GuideLayoutMetrics(
            rowHeight = 40, heroHeight = 120,
            previewWidth = 176, previewHeight = 99,
            logoSize = 26, cellVerticalPadding = 2,
            heroDescriptionLines = 2,
        ),
    );

    fun next(): GuideDensity = entries[(ordinal + 1) % entries.size]

    companion object {
        fun fromPreference(value: String?): GuideDensity =
            entries.firstOrNull { it.name == value } ?: STANDARD
    }
}
