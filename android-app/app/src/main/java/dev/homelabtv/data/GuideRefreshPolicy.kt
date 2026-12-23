package dev.homelabtv.data

internal const val INITIAL_CACHE_REFRESH_MS = 5L * 60 * 1000
internal const val GUIDE_REFRESH_INTERVAL_MS = 30L * 60 * 1000
internal const val MIN_CACHED_COVERAGE_MS = 3L * 60 * 60 * 1000

/** Cache-first if listings are useful now and extend through the visible guide. */
internal fun initialGuideRefreshDelay(index: GuideScheduleIndex, now: Long): Long =
    if (index.covers(now, MIN_CACHED_COVERAGE_MS)) INITIAL_CACHE_REFRESH_MS else 0L

internal fun failedGuideRefreshDelay(index: GuideScheduleIndex, now: Long): Long =
    if (index.covers(now, MIN_CACHED_COVERAGE_MS)) INITIAL_CACHE_REFRESH_MS else 60_000L
