package dev.homelabtv.ui.guide

import android.os.SystemClock
import android.util.Log
import android.view.KeyEvent
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.structuralEqualityPolicy
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import dev.homelabtv.data.BroadcastMediaInfo
import dev.homelabtv.data.ChannelGuide
import dev.homelabtv.data.GuideGenreIndex
import dev.homelabtv.data.GuideSlot
import dev.homelabtv.data.Program
import dev.homelabtv.data.ProgramGenre
import dev.homelabtv.data.GuideTimeIndex
import dev.homelabtv.data.GuideScheduleIndex
import dev.homelabtv.data.channelMajor
import dev.homelabtv.data.channelMinor
import dev.homelabtv.data.episodeLine
import dev.homelabtv.data.normalizeChannelNumber
import dev.homelabtv.data.programMetadataLine
import dev.homelabtv.theme.AppBackground
import dev.homelabtv.theme.JellyfinBlue
import dev.homelabtv.theme.SurfaceColor
import dev.homelabtv.theme.SurfaceLight
import dev.homelabtv.theme.TextPrimary
import dev.homelabtv.theme.TextSecondary
import dev.homelabtv.ui.guideChannelIndex
import dev.homelabtv.ui.components.FlagBadge
import java.util.Locale
import java.util.TimeZone
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

private const val GUIDE_TAG = "HomelabGuide"
private const val DP_PER_MINUTE = 4f
private val CHANNEL_COL_WIDTH = 150.dp
private val LEGEND_MIN_HEIGHT = 30.dp

// TV Compose's default focus pivot can move the vertical list by a fraction
// of a row. Guide navigation positions the list explicitly instead.
private val WholeRowBringIntoView = object : BringIntoViewSpec {
    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float = 0f
}

private fun widthFor(startMillis: Long, stopMillis: Long): Dp =
    (((stopMillis - startMillis) / 60000f) * DP_PER_MINUTE).dp

private class GridRow(
    val lineupIndex: Int,
    val channel: ChannelGuide,
    val slots: List<GuideSlot>,
) {
    // Allocate focus requesters only for cells actually composed or selected.
    private val requesters = mutableMapOf<Int, FocusRequester>()
    fun requester(index: Int): FocusRequester = requesters.getOrPut(index) { FocusRequester() }

    var focusedSlot by mutableStateOf<Int?>(null)
    var requestedSlot by mutableStateOf<RequestedGuideSlot?>(null)

    fun releaseRequest(request: RequestedGuideSlot) {
        // A cancelled navigation job must not clear a newer focus request.
        if (requestedSlot === request) requestedSlot = null
    }
}

private class RequestedGuideSlot(val index: Int)

private class PreparedGuide(
    val channels: List<ChannelGuide>,
    val range: GuideTimeRange,
)

private data class PendingGuideFocus(
    val row: Int,
    val time: Long,
    val scrollOffset: Int,
    val channel: ChannelGuide? = null,
    val topEdge: Boolean? = null,
)

/**
 * Jellyfin-style full-screen guide: focused-program hero and live mini player on
 * top, a shared-scroll timeline grid below with a "now" line.
 *
 * Vertical D-pad navigation is time-anchored: moving up/down lands on the slot in
 * the next row containing the anchor time, and only left/right movement changes
 * the anchor. This stops long program blocks from flinging focus sideways.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun GuideScreen(
    channels: List<ChannelGuide>,
    isOnline: Boolean,
    onTune: (ChannelGuide) -> Unit,
    modifier: Modifier = Modifier,
    initialChannelNumber: String? = null,
    reminderKeys: Set<String> = emptySet(),
    onToggleReminder: (ChannelGuide, Program) -> Unit = { _, _ -> },
    genreIndex: GuideGenreIndex = GuideGenreIndex.EMPTY,
    timeIndex: GuideTimeIndex = GuideTimeIndex.EMPTY,
    scheduleIndex: GuideScheduleIndex = GuideScheduleIndex.EMPTY,
    metrics: GuideLayoutMetrics = GuideDensity.STANDARD.metrics,
    initialChannelId: Long? = null,
    liveMedia: BroadcastMediaInfo = BroadcastMediaInfo.EMPTY,
    channelJump: Pair<Long, String>? = null,
    onChannelJumpHandled: (String, Boolean) -> Unit = { _, _ -> },
    categoryPickerOpen: Boolean = false,
    categoryScope: GuideCategoryScope = GuideCategoryScope.VISIBLE,
    onCategoryScopeChange: (GuideCategoryScope) -> Unit = {},
    onOpenCategoryPicker: () -> Unit = {},
    onDismissCategoryPicker: () -> Unit = {},
) {
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current

    // Sorting and range calculation are cheap. All programme timestamps and
    // interval searches are prepared by the repository before the guide opens.
    val prepared = remember(channels, scheduleIndex) {
        val sorted = channels.sortedWith(compareBy({ channelMajor(it.physical_channel) }, { channelMinor(it.physical_channel) }))
        val range = guideScheduleRange(
            now, scheduleIndex.firstStart, scheduleIndex.lastStop,
        )
        PreparedGuide(sorted, range)
    }
    val range = prepared.range
    var requestedStart by remember { mutableStateOf(now - now % GUIDE_HALF_HOUR_MS) }
    var pendingFocus by remember { mutableStateOf<PendingGuideFocus?>(null) }
    val windowStart = requestedStart.coerceIn(range.start, range.latestViewStart)
    val windowEnd = minOf(windowStart + GUIDE_VIEW_MS, range.end)
    val scrollState = remember(windowStart) { ScrollState(pendingFocus?.scrollOffset ?: 0) }

    // The TV displays about three hours at once. An eight-hour strip retains
    // horizontal focus navigation without laying out a full day for each row.
    // Indexed slices avoid walking the entire week when changing the strip.
    val allRows = remember(prepared, windowStart, windowEnd, scheduleIndex, timeIndex) {
        val started = SystemClock.elapsedRealtime()
        val result = prepared.channels.mapIndexed { index, ch ->
            val slots = scheduleIndex.slots(ch, windowStart, windowEnd, timeIndex)
            GridRow(index, ch, slots)
        }
        Log.d(GUIDE_TAG, "rows prepared: ${result.size} channels in ${SystemClock.elapsedRealtime() - started} ms; view=$windowStart..$windowEnd")
        result
    }

    val locale = Locale.getDefault()
    val zone = TimeZone.getDefault()
    val labels = remember(locale, zone) { GuideTimeLabels(locale, zone) }
    val clockLabel: (Long) -> String = remember(labels) { labels::clock }

    // Measure the time axis itself (not the TV diagonal or channel column).
    // Wait for horizontal scrolling to settle before rebuilding filtered rows.
    var timelineWidthPx by remember { mutableStateOf(0) }
    var settledOffset by remember(scrollState) { mutableStateOf(scrollState.value) }
    var filterNavigationSequence by remember { mutableStateOf(0L) }
    LaunchedEffect(scrollState) {
        snapshotFlow { Triple(scrollState.value, scrollState.isScrollInProgress, pendingFocus != null) }
            .collectLatest { (offset, scrolling, restoringFocus) ->
                if (!scrolling && !restoringFocus) {
                    delay(200)
                    settledOffset = offset
                }
            }
    }
    val visibleRange = remember(windowStart, windowEnd, settledOffset, timelineWidthPx, density) {
        visibleCategoryRange(windowStart, windowEnd, settledOffset, timelineWidthPx,
            DP_PER_MINUTE.toDouble() * density.density)
    }
    val searchRange = remember(visibleRange, categoryScope, range.end) {
        visibleRange?.let { categorySearchRange(it, categoryScope, range.end) }
    }

    // Keep the time axis intact; unrelated programs in matching rows are muted.
    var selectedGenre by remember { mutableStateOf<ProgramGenre?>(null) }
    val matchingRows = remember(allRows, selectedGenre, genreIndex, searchRange) {
        val category = selectedGenre
        val query = searchRange
        if (category == null || query == null) allRows else allRows.filter { row ->
            channelMatchesCategory(
                row.channel, row.slots, windowEnd, query, category, genreIndex,
                extraSlots = { scheduleIndex.slots(row.channel, windowEnd, query.end, timeIndex) },
                parseTime = timeIndex::parse,
            )
        }
    }
    // A no-match result must still allow time navigation and another search.
    val rows = if (matchingRows.isEmpty() && selectedGenre != null) allRows else matchingRows

    // Resolve the tuned channel before LazyColumn's first layout so the viewer
    // never sees the top of the lineup before jumping to the intended row.
    val target = normalizeChannelNumber(initialChannelNumber)
    val startRow = remember(rows, target, initialChannelId) {
        initialChannelId?.let { id ->
            rows.indexOfFirst { it.channel.tunerChannelId == id }.takeIf { it >= 0 }
        } ?: rows.indexOfFirst { target.isNotEmpty() && normalizeChannelNumber(it.channel.physical_channel) == target }
            .coerceAtLeast(0)
    }
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = startRow)

    var anchorTime by remember { mutableStateOf(now) }
    var focusedRowIndex by remember { mutableStateOf<Int?>(null) }
    // Program is null when a "No listings" gap cell is focused
    var focusedCell by remember { mutableStateOf<Pair<ChannelGuide, Program?>?>(null) }

    var navigationJob by remember { mutableStateOf<Job?>(null) }

    fun visiblePageSize(): Int {
        val layout = listState.layoutInfo
        val rowSize = layout.visibleItemsInfo.firstOrNull()?.size ?: with(density) { metrics.rowHeight.dp.roundToPx() }
        return guidePageSize(layout.viewportEndOffset - layout.viewportStartOffset, rowSize)
    }

    fun focusRow(
        rowIndex: Int,
        pageStart: Int? = null,
        time: Long = anchorTime,
        horizontalJump: Boolean = false,
        horizontalScrollOffset: Int? = null,
    ) {
        if (rowIndex !in rows.indices) return
        val row = rows[rowIndex]
        val slotIndex =
            row.slots.indexOfFirst { time >= it.startMillis && time < it.stopMillis }
                .let { if (it >= 0) it else 0 }
        val first = guideFirstRowForFocus(
            rowIndex, pageStart ?: listState.firstVisibleItemIndex, rows.size, visiblePageSize(),
        )
        val horizontalOffset = horizontalScrollOffset?.coerceIn(0, scrollState.maxValue) ?: if (horizontalJump) {
            (scrollState.value + with(density) { widthFor(anchorTime, time).roundToPx() })
                .coerceIn(0, scrollState.maxValue)
        } else null
        navigationJob?.cancel()
        val started = SystemClock.elapsedRealtime()
        navigationJob = scope.launch {
            // A destination can be outside the composed horizontal viewport.
            // Pin it and its neighbors until focus is successfully transferred.
            val request = RequestedGuideSlot(slotIndex)
            row.requestedSlot = request
            try {
                // Always place the viewport at a whole-row boundary before
                // requesting focus. Even an already visible row may need realignment.
                if (listState.firstVisibleItemIndex != first || listState.firstVisibleItemScrollOffset != 0) {
                    listState.scrollToItem(first)
                }
                if (horizontalOffset != null) scrollState.scrollTo(horizontalOffset)
                anchorTime = time
                repeat(5) { attempt ->
                    try {
                        if (row.requester(slotIndex).requestFocus(FocusDirection.Enter)) {
                            Log.d(GUIDE_TAG, "focusRow($rowIndex) slot=$slotIndex first=${listState.firstVisibleItemIndex} offset=${listState.firstVisibleItemScrollOffset} ok on attempt $attempt in ${SystemClock.elapsedRealtime() - started} ms")
                            return@launch
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.d(GUIDE_TAG, "focusRow($rowIndex) attempt $attempt failed: $e")
                    }
                    // Give Compose a frame to attach the destination. Do not
                    // impose a fixed 80ms pause on every successful page movement.
                    withFrameNanos { }
                    if (attempt >= 1) delay(80)
                }
                // If a disappearing/recomposing cell refuses focus, try another
                // cell on the visible page instead of jumping back to channel 2.1.
                val fallback = rows[first]
                val fallbackSlot = fallback.slots.indexOfFirst { time >= it.startMillis && time < it.stopMillis }
                    .let { if (it >= 0) it else 0 }
                val fallbackRequest = RequestedGuideSlot(fallbackSlot)
                fallback.requestedSlot = fallbackRequest
                try {
                    withFrameNanos { }
                    val acquired = fallback.requester(fallbackSlot).requestFocus(FocusDirection.Enter)
                    Log.d(GUIDE_TAG, "focusRow($rowIndex) fallback to row $first: $acquired")
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.d(GUIDE_TAG, "focusRow($rowIndex) fallback failed: $e")
                } finally {
                    fallback.releaseRequest(fallbackRequest)
                }
            } finally {
                row.releaseRequest(request)
            }
        }
    }

    fun movePage(rowIndex: Int, direction: Int) {
        val pageSize = visiblePageSize()
        val destination = guidePageDestination(
            rowIndex, listState.firstVisibleItemIndex, rows.size, pageSize, direction,
        ) ?: return
        Log.d(GUIDE_TAG, "page: direction=$direction size=$pageSize from=$rowIndex to=${destination.focusedRow} first=${destination.firstRow}")
        focusRow(destination.focusedRow, destination.firstRow)
    }

    fun selectTime(rowIndex: Int, time: Long) {
        val destination = time.coerceIn(range.start, range.end - 1)
        if (destination == anchorTime) return
        val nextStart = guideViewStartForTime(destination, windowStart, range)
        Log.d(GUIDE_TAG, "time jump: row=$rowIndex from=$anchorTime to=$destination view=$nextStart")
        if (nextStart == windowStart) {
            if (selectedGenre != null && timelineWidthPx > 0) {
                // Rebuild the matching lineup for the destination before
                // restoring focus; the old category rows may no longer exist.
                val offset = (scrollState.value + with(density) { widthFor(anchorTime, destination).roundToPx() })
                    .coerceIn(0, scrollState.maxValue)
                navigationJob?.cancel()
                pendingFocus = PendingGuideFocus(rowIndex, destination, offset, channel = rows.getOrNull(rowIndex)?.channel)
                settledOffset = offset
                filterNavigationSequence++
            } else {
                focusRow(rowIndex, time = destination, horizontalJump = true)
            }
        } else {
            // Keep the selected point at roughly the same horizontal screen
            // position when swapping the rendered view. Restore focus only
            // after the new view's cells have been attached.
            val currentX = with(density) { widthFor(windowStart, anchorTime).roundToPx() } - scrollState.value
            val newOffset = (with(density) { widthFor(nextStart, destination).roundToPx() } - currentX)
                .coerceAtLeast(0)
            navigationJob?.cancel()
            pendingFocus = PendingGuideFocus(rowIndex, destination, newOffset, channel = rows.getOrNull(rowIndex)?.channel)
            requestedStart = nextStart
        }
    }

    fun moveTime(rowIndex: Int, direction: Int) {
        selectTime(rowIndex, guideJumpTime(anchorTime, range.start, range.end, direction))
    }

    // These keys reset BOTH dimensions: the first/last channel, and the
    // currently airing program rather than a previously browsed date.
    fun jumpToLineupEdge(top: Boolean) {
        val liveNow = System.currentTimeMillis()
        val destination = guideLiveEdgeDestination(rows.size, top, liveNow, range) ?: return
        now = liveNow
        val offset = with(density) {
            widthFor(destination.viewStart, destination.timelineStart).roundToPx()
        }
        Log.d(GUIDE_TAG, "live edge: top=$top row=${destination.row} time=${destination.time} view=${destination.viewStart}")
        if (destination.viewStart == windowStart) {
            // Also reset the horizontal scroll when the current rendered
            // window already contains now (e.g. after scrolling 12h ahead).
            if (selectedGenre != null && timelineWidthPx > 0) {
                val clampedOffset = offset.coerceIn(0, scrollState.maxValue)
                navigationJob?.cancel()
                pendingFocus = PendingGuideFocus(destination.row, destination.time, clampedOffset, topEdge = top)
                settledOffset = clampedOffset
                filterNavigationSequence++
            } else {
                pendingFocus = null
                focusRow(destination.row, time = destination.time, horizontalScrollOffset = offset)
            }
        } else {
            navigationJob?.cancel()
            pendingFocus = PendingGuideFocus(destination.row, destination.time, offset, topEdge = top)
            requestedStart = destination.viewStart
        }
    }

    // Restore the same channel at a new time when the display window changes.
    // On initial open, select the live channel and current time as before.
    var handledChannelJump by remember { mutableStateOf<Pair<Long, String>?>(null) }
    var restoredGenre by remember { mutableStateOf<ProgramGenre?>(null) }
    var restoredScope by remember { mutableStateOf(categoryScope) }
    LaunchedEffect(rows, windowStart, channelJump, selectedGenre, categoryScope, categoryPickerOpen, filterNavigationSequence) {
        navigationJob?.cancel()
        if (categoryPickerOpen) return@LaunchedEffect
        val categoryChanged = restoredGenre != selectedGenre || restoredScope != categoryScope
        restoredGenre = selectedGenre
        restoredScope = categoryScope
        if (rows.isNotEmpty()) {
            if (channelJump != null && channelJump != handledChannelJump) {
                // Number entry is a direct lineup lookup, not a category
                // search. Restore All before resolving the requested number.
                if (selectedGenre != null) {
                    selectedGenre = null
                    return@LaunchedEffect
                }
                handledChannelJump = channelJump
                val number = channelJump.second
                val row = guideChannelIndex(number, rows.map { it.channel.physical_channel })
                if (row != null) {
                    // Preserve the currently browsed date/time. Focus only;
                    // never select the program or change the live tuner.
                    val pending = pendingFocus
                    pendingFocus = null
                    val time = (pending?.time ?: anchorTime).coerceIn(windowStart, windowEnd - 1)
                    Log.d(GUIDE_TAG, "number jump: $number -> row=$row time=$time")
                    focusRow(row, pageStart = row, time = time, horizontalScrollOffset = pending?.scrollOffset)
                    onChannelJumpHandled(number, true)
                    return@LaunchedEffect
                }
                Log.d(GUIDE_TAG, "number jump: $number not found")
                onChannelJumpHandled(number, false)
                // Fall through to restore the previously focused cell if a
                // numeric lookup interrupted initial/window focus restoration.
            }
            val pending = pendingFocus
            // Filtered row indexes can change with a new category or date.
            // Prefer the exact previously focused tuner row (including duplicates).
            val previousChannel = pending?.channel ?: focusedCell?.first
            val previousRow = previousChannel?.let { channel ->
                rows.indexOfFirst {
                    if (channel.tunerChannelId != null) it.channel.tunerChannelId == channel.tunerChannelId
                    else it.channel.tunerChannelId == null &&
                        it.channel.physical_channel == channel.physical_channel &&
                        it.channel.xmltv_id == channel.xmltv_id
                }.takeIf { it >= 0 }
            }
            var row = when (pending?.topEdge) {
                true -> 0
                false -> rows.lastIndex
                null -> (previousRow ?: pending?.row ?: focusedRowIndex ?: startRow).coerceIn(rows.indices)
            }
            var time = (pending?.time ?: anchorTime).coerceIn(windowStart, windowEnd - 1)
            val category = selectedGenre
            val viewport = visibleRange
            if (category != null && viewport != null) {
                // Preserve the browsed screen rather than jumping to a match
                // far in the future, even with a longer look-ahead range.
                time = time.coerceIn(viewport.start, viewport.end - 1)
                // When a filter removes the focused row, select another
                // matching visible program. Live-edge commands keep their
                // explicit first/last-row destination.
                if (pending?.topEdge == null && (categoryChanged || previousRow == null) && matchingRows.isNotEmpty()) {
                    val matches = rows.flatMapIndexed { index, item ->
                        matchingCategorySlots(item.slots, item.channel.displayName, category, genreIndex, viewport).map {
                            GuideCategoryMatch(index, maxOf(it.startMillis, viewport.start), minOf(it.stopMillis, viewport.end))
                        }
                    }
                    chooseCategoryFocus(matches, previousRow, time)?.let { match ->
                        row = match.row
                        time = time.coerceIn(match.start, match.stop - 1)
                    }
                }
            }
            Log.d(GUIDE_TAG, "open/view: target=$target row=$row time=$time firstVisible=${listState.firstVisibleItemIndex} rows=${rows.size}")
            if (listState.layoutInfo.visibleItemsInfo.none { it.index == row }) {
                listState.scrollToItem(row)
            }
            // A frame is enough when the destination is already laid out.
            // focusRow retains retries for slower TVs and newly attached rows.
            withFrameNanos { }
            pendingFocus = null
            focusRow(
                row, time = time,
                horizontalScrollOffset = pending?.scrollOffset,
            )
        }
    }

    Column(
        modifier.fillMaxSize().onPreviewKeyEvent { event ->
            when (event.nativeKeyEvent.keyCode) {
                KeyEvent.KEYCODE_PROG_BLUE -> {
                    if (event.type == KeyEventType.KeyUp) jumpToLineupEdge(top = true)
                    true
                }
                KeyEvent.KEYCODE_PROG_YELLOW -> {
                    if (event.type == KeyEventType.KeyUp) jumpToLineupEdge(top = false)
                    true
                }
                else -> false
            }
        }
    ) {
        // Hero is transparent in the top-right corner so the underlying TvView
        // (positioned there by MainActivity) shows through as a mini player.
        HeroPanel(focusedCell, genreIndex, metrics, initialChannelId, liveMedia, timeIndex, labels)
        CategoryFilterBar(
            selected = selectedGenre,
            matchCount = matchingRows.size,
            scope = categoryScope,
            onOpen = onOpenCategoryPicker,
        )
        Column(Modifier.weight(1f).fillMaxWidth().background(AppBackground)) {
            if (rows.isEmpty()) {
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("No guide data yet", color = TextPrimary, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(8.dp))
                        Text(
                            if (isOnline) "Map your channels in the server web UI to fill the guide"
                            else "The server is unreachable and nothing is cached yet — the guide will appear after the first successful sync",
                            color = TextSecondary,
                            fontSize = 13.sp,
                        )
                    }
                }
            } else {
                TimeHeader(windowStart, windowEnd, now, scrollState, labels, onViewportWidth = { timelineWidthPx = it })
                // The footer gets the leftover space; the grid itself has
                // exactly an integer number of rows, calculated in pixels to
                // avoid fractional-density rounding errors on different TVs.
                BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                    val rowPixels = with(density) { metrics.rowHeight.dp.roundToPx() }
                    val legendPixels = with(density) { LEGEND_MIN_HEIGHT.roundToPx() }
                    val fullRows = guideGridRowCount(constraints.maxHeight, rowPixels, legendPixels)
                    val gridHeight = with(density) { (fullRows * rowPixels).toDp() }
                    // Use the grid's constraints on the very first layout; do
                    // not briefly compose all eight hours while waiting for
                    // the header's onSizeChanged callback.
                    val timeViewportPx = (constraints.maxWidth -
                        with(density) { CHANNEL_COL_WIDTH.roundToPx() }).coerceAtLeast(0)
                    val horizontalBringIntoView = LocalBringIntoViewSpec.current
                    Column(Modifier.fillMaxSize()) {
                        CompositionLocalProvider(LocalBringIntoViewSpec provides WholeRowBringIntoView) {
                            LazyColumn(
                                state = listState,
                                modifier = Modifier.fillMaxWidth().height(gridHeight).clipToBounds(),
                                userScrollEnabled = false,
                            ) {
                                itemsIndexed(rows, key = { _, row -> row.lineupIndex }) { rowIndex, row ->
                                    // Only disable automatic VERTICAL scrolling.
                                    // Keep the existing horizontal D-pad behavior.
                                    CompositionLocalProvider(LocalBringIntoViewSpec provides horizontalBringIntoView) {
                                        key(row.channel.tunerChannelId, row.channel.physical_channel, row.channel.xmltv_id) {
                                            GuideRow(
                                                row = row,
                                                genreIndex = genreIndex,
                                                selectedGenre = selectedGenre,
                                                metrics = metrics,
                                                windowStart = windowStart,
                                                now = now,
                                                scrollState = scrollState,
                                                viewportWidthPx = timeViewportPx,
                                                onFocusCell = { slot ->
                                                    focusedRowIndex = rowIndex
                                                    if (pendingFocus == null && (anchorTime < slot.startMillis || anchorTime >= slot.stopMillis)) {
                                                        anchorTime = maxOf(slot.startMillis, windowStart)
                                                    }
                                                    focusedCell = row.channel to (slot as? GuideSlot.Show)?.program
                                                },
                                                onClickCell = { onTune(row.channel) },
                                                onLongClickShow = { program -> onToggleReminder(row.channel, program) },
                                                reminderKeys = reminderKeys,
                                                parseTime = timeIndex::parse,
                                                clockLabel = clockLabel,
                                                onMoveVertical = { direction -> focusRow(rowIndex + direction) },
                                                onMovePage = { direction -> movePage(rowIndex, direction) },
                                                onMoveTime = { direction -> moveTime(rowIndex, direction) },
                                                onWindowEdge = { direction ->
                                                    selectTime(rowIndex, if (direction < 0) windowStart - 1 else windowEnd)
                                                },
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        NavigationLegend(Modifier.weight(1f).fillMaxWidth())
                    }
                }
            }
        }
    }
    if (categoryPickerOpen) {
        GuideCategoryPicker(
            selected = selectedGenre,
            scope = categoryScope,
            onSelect = { genre, scope ->
                // The modal may have interrupted an animation. Use the
                // actual displayed offset when applying a new filter.
                pendingFocus = null
                settledOffset = scrollState.value
                selectedGenre = genre
                onCategoryScopeChange(scope)
                onDismissCategoryPicker()
            },
            onDismiss = onDismissCategoryPicker,
        )
    }
}

@Composable
private fun NavigationLegend(modifier: Modifier = Modifier) {
    Row(
        modifier.background(AppBackground).padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LegendItem("\u2191 \u2193", "Channel")
        LegendItem("\u2190 \u2192", "Time")
        LegendItem("CH+ / CH-", "Page")
        LegendItem("0-9", "Jump")
        LegendItem("RED", "Back 12h", Color(0xFF952C35))
        LegendItem("GREEN", "Forward 12h", Color(0xFF22623B))
        LegendItem("BLUE", "Top now", Color(0xFF255B97))
        LegendItem("YELLOW", "Bottom now", Color(0xFFE8C547), Color(0xFF141414))
        LegendItem("OK", "Select")
        LegendItem("BACK", "Exit")
    }
}

@Composable
private fun LegendItem(
    key: String,
    label: String,
    keyColor: Color = SurfaceLight,
    keyTextColor: Color = Color.White,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            key,
            color = keyTextColor,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            modifier = Modifier.clip(RoundedCornerShape(4.dp))
                .background(keyColor).padding(horizontal = 6.dp, vertical = 3.dp),
        )
        Spacer(Modifier.width(5.dp))
        Text(label, color = TextSecondary, fontSize = 12.sp, maxLines = 1)
    }
}

@Composable
private fun HeroPanel(
    focused: Pair<ChannelGuide, Program?>?,
    genreIndex: GuideGenreIndex,
    metrics: GuideLayoutMetrics,
    liveChannelId: Long?,
    liveMedia: BroadcastMediaInfo,
    timeIndex: GuideTimeIndex,
    labels: GuideTimeLabels,
) {
    // Recheck the currently airing slot periodically even if the guide
    // stays open. This affects only the metadata, not the grid or focus.
    var liveNow by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(30_000)
            liveNow = System.currentTimeMillis()
        }
    }
    // Reserve the exact space occupied by the live preview plus a small
    // gutter. The extra horizontal room lets descriptions wrap less often.
    val detailsEnd = (metrics.previewWidth + metrics.previewEnd + 20).dp
    Box(Modifier.fillMaxWidth().height(metrics.heroHeight.dp)) {
        val backdrop = focused?.second?.backdrop_url
        if (backdrop != null) {
            Box(Modifier.fillMaxHeight().fillMaxWidth().padding(end = detailsEnd).align(Alignment.CenterStart)) {
                AsyncImage(
                    model = backdrop,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
                Box(
                    Modifier.matchParentSize()
                        .background(
                            Brush.horizontalGradient(
                                0.0f to AppBackground.copy(alpha = 0.88f),
                                0.6f to AppBackground.copy(alpha = 0.72f),
                                1.0f to AppBackground,
                            )
                        )
                )
                Box(
                    Modifier.matchParentSize()
                        .background(
                            Brush.verticalGradient(
                                0.6f to Color.Transparent,
                                1.0f to AppBackground,
                            )
                        )
                )
            }
        }
        Column(
            Modifier.align(Alignment.CenterStart)
                .fillMaxWidth()
                .padding(start = 24.dp, end = detailsEnd, top = 6.dp, bottom = 6.dp)
        ) {
            if (focused != null) {
                val (channel, program) = focused
                val genre = program?.let { genreIndex.genre(channel.displayName, it) } ?: ProgramGenre.OTHER
                val start = timeIndex.parse(program?.start)
                val stop = timeIndex.parse(program?.stop)

                // Put the date/time and channel on one line, instead of
                // wasting a separate line for each in the compact header.
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "${channel.physical_channel ?: ""} · ${channel.displayName}",
                        color = JellyfinBlue,
                        fontSize = metrics.heroMetaSize.sp,
                        lineHeight = metrics.heroMetaLine.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (start != null && stop != null) {
                        Spacer(Modifier.width(10.dp))
                        Text(
                            "${labels.day(start)} · ${labels.clock(start)} – ${labels.clock(stop)}",
                            color = TextSecondary,
                            fontSize = metrics.heroMetaSize.sp,
                            lineHeight = metrics.heroMetaLine.sp,
                            maxLines = 1,
                        )
                    }
                }

                Spacer(Modifier.height(3.dp))
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        program?.title ?: "No program information",
                        color = if (program != null) TextPrimary else TextSecondary,
                        fontSize = metrics.heroTitleSize.sp,
                        lineHeight = metrics.heroTitleLine.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (program != null && genre != ProgramGenre.OTHER) {
                        Spacer(Modifier.width(8.dp))
                        GenreBadge(genre)
                    }
                    if (!program?.flag.isNullOrBlank()) {
                        Spacer(Modifier.width(10.dp))
                        FlagBadge(program?.flag)
                    }
                }
                // Only use the actual tuner signal for the exact currently
                // tuned row and currently airing program (not duplicates or
                // listings on another channel/time).
                val signal = liveMedia.takeIf {
                    liveChannelId != null && channel.tunerChannelId == liveChannelId &&
                        start != null && stop != null && liveNow in start until stop
                }
                val metadata = programMetadataLine(
                    program, signal, guide = true, channelVideoFormat = channel.channelVideoFormat,
                )
                val episodeLine = program?.episodeLine() ?: ""
                val metaLine = listOf(metadata, episodeLine).filter { it.isNotEmpty() }.joinToString(" · ")
                if (metaLine.isNotEmpty()) {
                    Text(
                        metaLine,
                        color = JellyfinBlue,
                        fontSize = metrics.heroMetaSize.sp,
                        lineHeight = metrics.heroMetaLine.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (!program?.description.isNullOrBlank()) {
                    Spacer(Modifier.height(5.dp))
                    Text(
                        program?.description ?: "",
                        color = TextPrimary,
                        fontSize = metrics.heroDescriptionSize.sp,
                        lineHeight = metrics.heroDescriptionLine.sp,
                        maxLines = metrics.heroDescriptionLines,
                        overflow = TextOverflow.Ellipsis,
                        letterSpacing = 0.sp,
                    )
                }
            } else {
                Text("Program Guide", color = TextPrimary, fontSize = metrics.heroTitleSize.sp, fontWeight = FontWeight.Bold)
            }
        }
        // Frame and actual TvView use the same preset dimensions.
        Box(
            Modifier.align(Alignment.TopEnd)
                .padding(top = metrics.previewTop.dp, end = metrics.previewEnd.dp)
                .size(metrics.previewWidth.dp, metrics.previewHeight.dp)
                .border(1.dp, Color(0x44FFFFFF))
        )
    }
}

/** Name the selected color group so users need not memorize a second legend. */
@Composable
private fun GenreBadge(genre: ProgramGenre) {
    val color = genre.cellColor() ?: SurfaceColor
    Text(
        genre.label,
        color = genre.cellTitleColor(),
        fontSize = 11.sp,
        lineHeight = 14.sp,
        fontWeight = FontWeight.SemiBold,
        maxLines = 1,
        modifier = Modifier.clip(RoundedCornerShape(4.dp)).background(color)
            .padding(horizontal = 6.dp, vertical = 3.dp),
    )
}

@Composable
private fun TimeHeader(
    windowStart: Long,
    windowEnd: Long,
    now: Long,
    scrollState: ScrollState,
    labels: GuideTimeLabels,
    onViewportWidth: (Int) -> Unit,
) {
    val density = LocalDensity.current
    val visibleDay by remember(windowStart, scrollState, density, labels) {
        derivedStateOf {
            val elapsed = (scrollState.value / density.density / DP_PER_MINUTE * 60_000).toLong()
            labels.day(windowStart + elapsed)
        }
    }
    Row(Modifier.fillMaxWidth().height(26.dp)) {
        Box(Modifier.width(CHANNEL_COL_WIDTH).fillMaxHeight().padding(start = 10.dp), contentAlignment = Alignment.CenterStart) {
            Text(visibleDay, color = TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        }
        Box(Modifier.weight(1f).onSizeChanged { onViewportWidth(it.width) }.horizontalScroll(scrollState, enabled = false)) {
            Row {
                var t = windowStart
                while (t < windowEnd) {
                    Box(Modifier.width(widthFor(t, t + GUIDE_HALF_HOUR_MS))) {
                        Text(
                            labels.clock(t),
                            color = TextSecondary,
                            fontSize = 11.sp,
                            modifier = Modifier.padding(start = 4.dp),
                        )
                    }
                    t += GUIDE_HALF_HOUR_MS
                }
            }
            if (now in windowStart until windowEnd) NowLine(windowStart, now)
        }
    }
}

@Composable
private fun NowLine(windowStart: Long, now: Long) {
    Box(
        Modifier.offset(x = widthFor(windowStart, now))
            .width(2.dp)
            .fillMaxHeight()
            .background(JellyfinBlue.copy(alpha = 0.8f))
    )
}

/**
 * D-pad moves one row on key-down; CH+/CH- move a viewport on key-up
 * (one page per press, rather than triggering repeated asynchronous scrolls).
 * Red/green jump backward/forward 12 hours on the selected channel.
 */
private fun Modifier.verticalGuideNav(
    onMoveVertical: (Int) -> Unit,
    onMovePage: (Int) -> Unit,
    onMoveTime: (Int) -> Unit,
    onMoveHorizontal: (Int, Boolean) -> Boolean,
): Modifier =
    onKeyEvent { event ->
        when (event.nativeKeyEvent.keyCode) {
            KeyEvent.KEYCODE_DPAD_DOWN -> {
                if (event.type == KeyEventType.KeyDown) onMoveVertical(1)
                true
            }
            KeyEvent.KEYCODE_DPAD_UP -> {
                if (event.type == KeyEventType.KeyDown) onMoveVertical(-1)
                true
            }
            KeyEvent.KEYCODE_CHANNEL_UP -> {
                if (event.type == KeyEventType.KeyUp) onMovePage(-1)
                true
            }
            KeyEvent.KEYCODE_CHANNEL_DOWN -> {
                if (event.type == KeyEventType.KeyUp) onMovePage(1)
                true
            }
            KeyEvent.KEYCODE_DPAD_LEFT -> onMoveHorizontal(-1, event.type == KeyEventType.KeyDown)
            KeyEvent.KEYCODE_DPAD_RIGHT -> onMoveHorizontal(1, event.type == KeyEventType.KeyDown)
            KeyEvent.KEYCODE_PROG_RED -> {
                if (event.type == KeyEventType.KeyUp) onMoveTime(-1)
                true
            }
            KeyEvent.KEYCODE_PROG_GREEN -> {
                if (event.type == KeyEventType.KeyUp) onMoveTime(1)
                true
            }
            else -> false
        }
    }

@Composable
private fun GuideRow(
    row: GridRow,
    genreIndex: GuideGenreIndex,
    selectedGenre: ProgramGenre?,
    metrics: GuideLayoutMetrics,
    windowStart: Long,
    now: Long,
    scrollState: ScrollState,
    viewportWidthPx: Int,
    onFocusCell: (GuideSlot) -> Unit,
    onClickCell: () -> Unit,
    onLongClickShow: (Program) -> Unit,
    reminderKeys: Set<String>,
    parseTime: (String?) -> Long?,
    clockLabel: (Long) -> String,
    onMoveVertical: (Int) -> Unit,
    onMovePage: (Int) -> Unit,
    onMoveTime: (Int) -> Unit,
    onWindowEdge: (Int) -> Unit,
) {
    val channel = row.channel
    val density = LocalDensity.current
    val geometry = remember(row, density) {
        GuideViewportGeometry(IntArray(row.slots.size) { index ->
            val slot = row.slots[index]
            with(density) { widthFor(slot.startMillis, slot.stopMillis).roundToPx() }
        })
    }
    // Scrolling by a few pixels does not recompose a row unless its set of
    // materialized cells changes. Keep focus identity by original slot index.
    val composedSlots by remember(row, geometry, scrollState, viewportWidthPx) {
        derivedStateOf(structuralEqualityPolicy()) {
            geometry.composedSlots(
                scrollState.value, viewportWidthPx, row.focusedSlot, row.requestedSlot?.index,
            )
        }
    }
    Row(Modifier.fillMaxWidth().height(metrics.rowHeight.dp)) {
        ChannelHeading(channel.physical_channel.orEmpty(), channel.displayName, channel.logo_url, metrics)
        // Keep channel headings alive across time jumps, but give new slots
        // their own focus nodes and scroll state.
        key(windowStart, row) {
            Box(Modifier.weight(1f).horizontalScroll(scrollState)) {
                Row {
                    row.slots.forEachIndexed { index, slot ->
                        key(index) {
                            if (index !in composedSlots) {
                                // Exact original cell width: scroll extent, time
                                // alignment and category range remain unchanged.
                                Spacer(Modifier.width(widthFor(slot.startMillis, slot.stopMillis)))
                            } else {
                                val updateFocus: (Boolean) -> Unit = { focused ->
                                    if (focused) {
                                        row.focusedSlot = index
                                        onFocusCell(slot)
                                    } else if (row.focusedSlot == index) {
                                        row.focusedSlot = null
                                    }
                                }
                                val moveHorizontal: (Int, Boolean) -> Boolean = { direction, pressed ->
                                    val atEdge = if (direction < 0) index == 0 else index == row.slots.lastIndex
                                    if (atEdge && pressed) onWindowEdge(direction)
                                    atEdge
                                }
                                when (slot) {
                                    is GuideSlot.Show -> {
                                        val genre = genreIndex.genre(channel.displayName, slot.program)
                                        ProgramBlock(
                                            slot = slot,
                                            metrics = metrics,
                                            clockLabel = clockLabel,
                                            genre = genre,
                                            muted = selectedGenre != null && genre != selectedGenre,
                                            now = now,
                                            focusRequester = row.requester(index),
                                            hasReminder =
                                                reminderKeys.isNotEmpty() &&
                                                    "${normalizeChannelNumber(channel.physical_channel)}|${parseTime(slot.program.start)}" in reminderKeys,
                                            onFocus = updateFocus,
                                            onClick = onClickCell,
                                            onLongClick = { onLongClickShow(slot.program) },
                                            onMoveVertical = onMoveVertical,
                                            onMovePage = onMovePage,
                                            onMoveTime = onMoveTime,
                                            onMoveHorizontal = moveHorizontal,
                                        )
                                    }
                                    is GuideSlot.Gap ->
                                        GapBlock(
                                            slot = slot,
                                            metrics = metrics,
                                            focusRequester = row.requester(index),
                                            onFocus = updateFocus,
                                            onClick = onClickCell,
                                            onMoveVertical = onMoveVertical,
                                            onMovePage = onMovePage,
                                            onMoveTime = onMoveTime,
                                            onMoveHorizontal = moveHorizontal,
                                        )
                                }
                            }
                        }
                    }
                }
                if (now >= windowStart && row.slots.lastOrNull()?.let { now < it.stopMillis } == true) NowLine(windowStart, now)
            }
        }
    }
}

@Composable
private fun ChannelHeading(
    number: String,
    name: String,
    logoUrl: String?,
    metrics: GuideLayoutMetrics,
) {
    Row(
        Modifier.width(CHANNEL_COL_WIDTH).fillMaxHeight().padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (logoUrl != null) {
            AsyncImage(
                model = logoUrl,
                contentDescription = null,
                modifier = Modifier.size(metrics.logoSize.dp),
            )
            Spacer(Modifier.width(8.dp))
        }
        Column {
            Text(
                number,
                color = TextPrimary,
                fontSize = metrics.channelNumberSize.sp,
                lineHeight = metrics.channelNumberLine.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                name,
                color = TextSecondary,
                fontSize = metrics.secondarySize.sp,
                lineHeight = metrics.secondaryLine.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun ProgramBlock(
    slot: GuideSlot.Show,
    metrics: GuideLayoutMetrics,
    clockLabel: (Long) -> String,
    genre: ProgramGenre,
    muted: Boolean,
    now: Long,
    focusRequester: FocusRequester,
    hasReminder: Boolean,
    onFocus: (Boolean) -> Unit,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onMoveVertical: (Int) -> Unit,
    onMovePage: (Int) -> Unit,
    onMoveTime: (Int) -> Unit,
    onMoveHorizontal: (Int, Boolean) -> Boolean,
) {
    var focused by remember(focusRequester) { mutableStateOf(false) }
    val isAiring = now in slot.startMillis until slot.stopMillis
    val isPast = slot.stopMillis <= now
    val isFuture = slot.startMillis > now
    val genreColor = if (muted) null else genre.cellColor()
    Box(
        Modifier.width(widthFor(slot.startMillis, slot.stopMillis))
            .fillMaxHeight()
            .padding(2.dp)
            .focusRequester(focusRequester)
            .onFocusChanged {
                focused = it.isFocused
                onFocus(it.isFocused)
            }
            // Long-press OK on a future show toggles its reminder; a current
            // show always tunes straight in — never a menu.
            .onPreviewKeyEvent { event ->
                val isOk =
                    event.nativeKeyEvent.keyCode == KeyEvent.KEYCODE_DPAD_CENTER ||
                        event.nativeKeyEvent.keyCode == KeyEvent.KEYCODE_ENTER
                if (isOk && isFuture && event.type == KeyEventType.KeyUp &&
                    event.nativeKeyEvent.eventTime - event.nativeKeyEvent.downTime >= 600
                ) {
                    onLongClick()
                    true
                } else {
                    false
                }
            }
            .verticalGuideNav(onMoveVertical, onMovePage, onMoveTime, onMoveHorizontal)
            .clip(RoundedCornerShape(6.dp))
            .background(
                when {
                    focused -> Color.White
                    muted -> SurfaceColor.copy(alpha = 0.45f)
                    genreColor != null -> genreColor
                    isAiring -> SurfaceLight
                    else -> SurfaceColor
                }
            )
            .then(
                if (isAiring && !focused && !muted) Modifier.border(1.dp, JellyfinBlue.copy(alpha = 0.6f), RoundedCornerShape(6.dp))
                else Modifier
            )
            .clickable(interactionSource = null, indication = null, onClick = onClick)
            .padding(horizontal = 8.dp, vertical = metrics.cellVerticalPadding.dp)
    ) {
        Column(Modifier.align(Alignment.CenterStart)) {
            Text(
                (if (hasReminder) "⏰ " else "") + (slot.program.title ?: ""),
                color =
                    when {
                        focused -> Color.Black
                        muted -> TextSecondary.copy(alpha = 0.55f)
                        isPast && genreColor != null -> genre.cellSecondaryColor()
                        genreColor != null -> genre.cellTitleColor()
                        isPast -> TextSecondary
                        else -> TextPrimary
                    },
                fontSize = metrics.programTitleSize.sp,
                lineHeight = metrics.programTitleLine.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                letterSpacing = 0.sp,
            )
            val flagSuffix = slot.program.flag?.let { " · $it" } ?: ""
            Text(
                "${clockLabel(slot.startMillis)} – ${clockLabel(slot.stopMillis)}$flagSuffix",
                color = when {
                    focused -> Color(0xB3000000)
                    muted -> TextSecondary.copy(alpha = 0.45f)
                    genreColor != null -> genre.cellSecondaryColor()
                    else -> TextSecondary
                },
                fontSize = metrics.secondarySize.sp,
                lineHeight = metrics.secondaryLine.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                letterSpacing = 0.sp,
            )
        }
    }
}

@Composable
private fun GapBlock(
    slot: GuideSlot.Gap,
    metrics: GuideLayoutMetrics,
    focusRequester: FocusRequester,
    onFocus: (Boolean) -> Unit,
    onClick: () -> Unit,
    onMoveVertical: (Int) -> Unit,
    onMovePage: (Int) -> Unit,
    onMoveTime: (Int) -> Unit,
    onMoveHorizontal: (Int, Boolean) -> Boolean,
) {
    // Focusable like a program cell — otherwise a channel with no listings
    // becomes a dead zone the D-pad can't move through.
    var focused by remember(focusRequester) { mutableStateOf(false) }
    Box(
        Modifier.width(widthFor(slot.startMillis, slot.stopMillis))
            .fillMaxHeight()
            .padding(2.dp)
            .focusRequester(focusRequester)
            .onFocusChanged {
                focused = it.isFocused
                onFocus(it.isFocused)
            }
            .verticalGuideNav(onMoveVertical, onMovePage, onMoveTime, onMoveHorizontal)
            .clip(RoundedCornerShape(6.dp))
            .background(if (focused) Color.White else Color(0xFF161616))
            .clickable(interactionSource = null, indication = null, onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 4.dp)
    ) {
        Text(
            "No listings",
            color = if (focused) Color(0xB3000000) else TextSecondary.copy(alpha = 0.35f),
            fontSize = metrics.gapSize.sp,
            lineHeight = 15.sp,
            maxLines = 1,
            modifier = Modifier.align(Alignment.CenterStart),
        )
    }
}
