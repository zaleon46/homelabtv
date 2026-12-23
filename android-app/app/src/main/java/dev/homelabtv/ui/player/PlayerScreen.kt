package dev.homelabtv.ui.player

import android.media.tv.TvTrackInfo
import android.media.tv.TvView
import android.net.Uri
import android.os.Build
import android.util.Log
import android.view.KeyEvent
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import coil.compose.AsyncImage
import dev.homelabtv.data.BroadcastMediaInfo
import dev.homelabtv.data.BroadcastStandard
import dev.homelabtv.data.ChannelGuide
import dev.homelabtv.data.GuideTimeIndex
import dev.homelabtv.data.PhysicalChannel
import dev.homelabtv.data.XmltvTime
import dev.homelabtv.data.episodeLine
import dev.homelabtv.data.programAfter
import dev.homelabtv.data.programAt
import dev.homelabtv.data.programMetadataLine
import dev.homelabtv.theme.JellyfinBlue
import dev.homelabtv.theme.SurfaceColor
import dev.homelabtv.theme.TextPrimary
import dev.homelabtv.theme.TextSecondary
import dev.homelabtv.ui.components.formatClock
import dev.homelabtv.ui.components.formatDay
import kotlinx.coroutines.delay

private const val RESUME_FOCUS_SETTLE_MS = 350L

/**
 * Holds a handle to the live TvView plus the audio/subtitle tracks the current
 * broadcast reports, so UI like the details banner can list and switch them.
 */
class TvPlayerState {
    internal var tvView: TvView? = null
        private set

    // Do not keep a native tuner view around while the activity is stopped.
    // A generation also forces a fresh view if stop/start happen without an
    // intervening Compose frame (e.g. a quick trip to the HOME screen).
    internal var playbackAllowed by mutableStateOf(false)
        private set
    internal var playbackGeneration by mutableIntStateOf(0)
        private set

    internal fun startPlayback() {
        if (playbackAllowed) return
        playbackGeneration++
        playbackAllowed = true
        Log.d("HomelabTuner", "Playback started: generation $playbackGeneration")
    }

    internal fun stopPlayback(reason: String) {
        playbackAllowed = false
        leaveInteractiveControls()
        tvView?.let { resetView(it, reason) }
        clearTracks()
    }

    internal fun attachView(view: TvView) {
        tvView = view
        Log.d("HomelabTuner", "Tuner view created")
    }

    internal fun releaseView(view: TvView) {
        resetView(view, "view released")
        view.setCallback(null)
        view.setOnUnhandledInputEventListener(null)
        if (tvView === view) {
            tvView = null
            leaveInteractiveControls()
            clearTracks()
        }
    }

    private fun resetView(view: TvView, reason: String) {
        // Mute first as a fallback in case an OEM tuner is slow to release.
        // Still attempt reset even if the mute request fails.
        try {
            view.setStreamVolume(0f)
        } catch (e: Exception) {
            Log.w("HomelabTuner", "Unable to mute tuner", e)
        }
        try {
            view.reset()
            Log.d("HomelabTuner", "Tuner reset: $reason")
        } catch (e: Exception) {
            Log.w("HomelabTuner", "Unable to reset tuner: $reason", e)
        } finally {
            view.tag = null
        }
    }

    private fun clearTracks() {
        tracks = emptyList()
        selectedAudioId = null
        selectedSubtitleId = null
        selectedVideoId = null
        reportedVideoSize = null
        videoAvailable = false
        requestedInputId = null
    }

    internal fun tuneIfNeeded(view: TvView, inputId: String?, uri: Uri) {
        if (!playbackAllowed || tvView !== view || inputId == null) return
        val target = inputId to uri
        if (view.tag == target) return
        leaveInteractiveControls()
        clearTracks()
        try {
            requestedInputId = inputId
            view.tune(inputId, uri)
            // Reset/stop mutes the view; restore its normal stream volume
            // when tuning, without changing the TV's system volume.
            view.setStreamVolume(1f)
            view.tag = target
            Log.d("HomelabTuner", "Tuner tuned")
        } catch (e: Exception) {
            Log.w("HomelabTuner", "Unable to tune", e)
            resetView(view, "tune failed")
            clearTracks()
        }
    }

    private var interactiveState by mutableStateOf(InteractiveControlState())
    val interactiveControlsActive: Boolean get() = interactiveState.active
    val restoredAfterDeclinedBack: Boolean get() = interactiveState.restoredAfterDeclinedBack
    val localMenuRequested: Boolean get() = interactiveState.localMenuRequested

    fun consumeLocalMenuRequest() {
        interactiveState = interactiveState.consumeLocalMenuRequest()
    }

    fun cancelPendingBack() {
        interactiveState = interactiveState.cancelPendingBack()
    }

    /** Deliver both halves of a real remote key event to the tuner session. */
    fun forwardInteractiveKey(event: KeyEvent): Boolean {
        if (event.keyCode != KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_DOWN) {
            cancelPendingBack()
        }
        val queued = playbackAllowed &&
            (tvView?.takeIf { it.isAttachedToWindow }?.dispatchKeyEvent(event) ?: false)
        Log.d("HomelabNextGen", "${KeyEvent.keyCodeToString(event.keyCode)} action=${event.action} queued=$queued")
        return queued
    }

    /** Right requests control handoff. A queued event is not proof of handling. */
    fun enterInteractiveControls(event: KeyEvent) {
        val entering = event.action == KeyEvent.ACTION_UP && !event.isCanceled
        if (entering) {
            interactiveState = interactiveState.enter(event.downTime)
        }
        if (!forwardInteractiveKey(event) && entering) {
            interactiveState = interactiveState.rejectEntry(event.downTime)
        }
    }

    /**
     * Send a single Back press to the broadcaster (down and up), even
     * when held. Even outside an explicit handoff, a NextGen overlay may
     * already be visible after tuning. Give the tuner first refusal.
     * A short press falls back only if both halves are declined; a hold
     * restores local controls or requests the local menu.
     *
     * Returns true for an explicit long-press exit from a handoff.
     * Asynchronous fallback is exposed separately through player state.
     */
    fun handleTunerBack(event: KeyEvent): Boolean {
        when (event.action) {
            KeyEvent.ACTION_DOWN -> {
                if (event.repeatCount == 0) {
                    interactiveState = interactiveState.beginBack(event.downTime, event.deviceId)
                    if (!forwardInteractiveKey(event)) recordDeclinedBack(event)
                }
            }
            KeyEvent.ACTION_UP -> {
                val wasActive = interactiveControlsActive
                // Invalidate canceled/long presses before forwarding their release.
                interactiveState = interactiveState.afterBackRelease(
                    heldMillis = event.eventTime - event.downTime,
                    canceled = event.isCanceled,
                )
                val explicitExit = wasActive && !interactiveControlsActive
                if (!forwardInteractiveKey(event)) recordDeclinedBack(event)
                if (explicitExit) {
                    Log.d("HomelabNextGen", "Long Back: returned controls to HomelabTV")
                    return true
                }
                if (localMenuRequested && event.eventTime - event.downTime >= 600L) {
                    Log.d("HomelabNextGen", "Long Back: requested HomelabTV menu")
                }
            }
        }
        return false
    }

    fun leaveInteractiveControls() {
        interactiveState = interactiveState.exit()
    }

    private fun recordDeclinedBack(event: KeyEvent) {
        if (event.isCanceled || event.repeatCount != 0) return
        if (event.action != KeyEvent.ACTION_DOWN && event.action != KeyEvent.ACTION_UP) return
        val wasActive = interactiveControlsActive
        val menuAlreadyRequested = localMenuRequested
        interactiveState = interactiveState.rejectBack(
            event.downTime,
            event.deviceId,
            release = event.action == KeyEvent.ACTION_UP,
        )
        if (wasActive && !interactiveControlsActive) {
            Log.d("HomelabNextGen", "Back fully declined: returned controls to HomelabTV")
        } else if (!menuAlreadyRequested && localMenuRequested) {
            Log.d("HomelabNextGen", "Back fully declined: requested HomelabTV menu")
        }
    }

    internal fun onUnhandledInteractiveKey(event: KeyEvent): Boolean {
        if (!isInteractiveNavigationKey(event.keyCode)) return false
        Log.d("HomelabNextGen", "Tuner declined ${KeyEvent.keyCodeToString(event.keyCode)} action=${event.action}")
        if (event.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT && event.action == KeyEvent.ACTION_UP) {
            interactiveState = interactiveState.rejectEntry(event.downTime)
        } else if (event.keyCode == KeyEvent.KEYCODE_BACK) {
            recordDeclinedBack(event)
        }
        // Never turn an asynchronously rejected menu key into a channel change.
        return true
    }

    var tracks by mutableStateOf<List<TvTrackInfo>>(emptyList())
        internal set

    var selectedAudioId by mutableStateOf<String?>(null)
        internal set

    var selectedSubtitleId by mutableStateOf<String?>(null)
        internal set

    private var selectedVideoId by mutableStateOf<String?>(null)
    private var reportedVideoSize by mutableStateOf<Pair<Int, Int>?>(null)
    private var videoAvailable by mutableStateOf(false)
    private var requestedInputId: String? = null

    // Track data can arrive before the first frame and may change mid-program.
    // Prefer the selected track, or a sole reported track if selection is absent.
    private fun selectedTrack(type: Int, id: String?): TvTrackInfo? =
        tracks.filter { it.type == type }.let { candidates ->
            if (id != null) candidates.firstOrNull { it.id == id } else candidates.singleOrNull()
        }

    val broadcastMedia: BroadcastMediaInfo
        get() {
            val video = selectedTrack(TvTrackInfo.TYPE_VIDEO, selectedVideoId).takeIf { videoAvailable }
            val audio = selectedTrack(TvTrackInfo.TYPE_AUDIO, selectedAudioId)
            val size = reportedVideoSize.takeIf { videoAvailable }
            return BroadcastMediaInfo(
                width = size?.first ?: video?.videoWidth ?: 0,
                height = size?.second ?: video?.videoHeight ?: 0,
                frameRate = video?.videoFrameRate ?: 0f,
                videoEncoding = video?.reportedEncoding(),
                audioEncoding = audio?.reportedEncoding(),
                audioChannels = audio?.audioChannelCount ?: 0,
                audioSampleRate = audio?.audioSampleRate ?: 0,
                audioLanguage = audio?.language,
            )
        }

    fun broadcastMediaFor(channel: PhysicalChannel?): BroadcastMediaInfo =
        if (channel != null && (tvView?.tag as? Pair<*, *>)?.second == channel.uri) broadcastMedia
        else BroadcastMediaInfo.EMPTY

    private fun acceptsMediaCallback(view: TvView, inputId: String): Boolean =
        playbackAllowed && tvView === view && requestedInputId == inputId

    private fun readSelectedTracks(view: TvView) {
        try {
            // Query selection as well as listening for selection callbacks:
            // some inputs report the tracks only after selecting one.
            view.getSelectedTrack(TvTrackInfo.TYPE_VIDEO)?.let { selectedVideoId = it }
            view.getSelectedTrack(TvTrackInfo.TYPE_AUDIO)?.let { selectedAudioId = it }
            view.getSelectedTrack(TvTrackInfo.TYPE_SUBTITLE)?.let { selectedSubtitleId = it }
        } catch (e: RuntimeException) {
            Log.d("HomelabMedia", "Selected track information unavailable")
        }
    }

    internal fun mediaTracksChanged(view: TvView, inputId: String, newTracks: List<TvTrackInfo>) {
        if (!acceptsMediaCallback(view, inputId)) return
        tracks = newTracks.toList()
        readSelectedTracks(view)
        logMedia()
    }

    internal fun mediaVideoAvailable(view: TvView, inputId: String) {
        if (!acceptsMediaCallback(view, inputId)) return
        videoAvailable = true
        try {
            val reported = listOf(TvTrackInfo.TYPE_VIDEO, TvTrackInfo.TYPE_AUDIO, TvTrackInfo.TYPE_SUBTITLE)
                .flatMap { view.getTracks(it).orEmpty() }
            if (reported.isNotEmpty()) tracks = reported
        } catch (e: RuntimeException) {
            Log.d("HomelabMedia", "Track query unavailable")
        }
        readSelectedTracks(view)
        logMedia()
    }

    internal fun mediaVideoUnavailable(view: TvView, inputId: String) {
        if (acceptsMediaCallback(view, inputId)) videoAvailable = false
    }

    internal fun mediaSizeChanged(view: TvView, inputId: String, width: Int, height: Int) {
        if (!acceptsMediaCallback(view, inputId)) return
        reportedVideoSize = if (width > 0 && height > 0) width to height else null
        logMedia()
    }

    internal fun mediaTrackSelected(view: TvView, inputId: String, type: Int, trackId: String?) {
        if (!acceptsMediaCallback(view, inputId)) return
        when (type) {
            TvTrackInfo.TYPE_VIDEO -> {
                if (selectedVideoId != null && selectedVideoId != trackId) reportedVideoSize = null
                selectedVideoId = trackId
            }
            TvTrackInfo.TYPE_AUDIO -> selectedAudioId = trackId
            TvTrackInfo.TYPE_SUBTITLE -> selectedSubtitleId = trackId
        }
        logMedia()
    }

    private fun logMedia() {
        val media = broadcastMedia
        val videoTracks = tracks.filter { it.type == TvTrackInfo.TYPE_VIDEO }
        val audioTracks = tracks.filter { it.type == TvTrackInfo.TYPE_AUDIO }
        val subtitleCount = tracks.count { it.type == TvTrackInfo.TYPE_SUBTITLE }
        Log.d("HomelabMedia", "tracks=${tracks.size} (video=${videoTracks.size}, audio=${audioTracks.size}, subtitles=$subtitleCount); video=${media.videoLabel(true) ?: "unreported"}; audio=${media.audioLabel(true) ?: "unreported"}")
        // Distinguish an absent video track from a present track with missing
        // dimensions or selection. Don't dump vendor-private extras or IDs.
        for (track in videoTracks) {
            Log.d("HomelabMedia", "Video track: ${track.videoWidth}x${track.videoHeight}, fps=${track.videoFrameRate}, selected=${track.id == selectedVideoId}, available=$videoAvailable")
        }
        for (track in audioTracks) {
            Log.d("HomelabMedia", "Audio track: channels=${track.audioChannelCount}, rate=${track.audioSampleRate}, selected=${track.id == selectedAudioId}")
        }
    }

    fun selectAudio(trackId: String) {
        try {
            tvView?.selectTrack(TvTrackInfo.TYPE_AUDIO, trackId)
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    /** null turns captions off. */
    fun selectSubtitle(trackId: String?) {
        try {
            tvView?.setCaptionEnabled(trackId != null)
            tvView?.selectTrack(TvTrackInfo.TYPE_SUBTITLE, trackId)
            if (trackId == null) selectedSubtitleId = null
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }
}

/** getEncoding() was added in API 30; older TVs still supply dimensions/counts. */
private fun TvTrackInfo.reportedEncoding(): String? =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) encoding else null

@Composable
fun rememberTvPlayerState(): TvPlayerState = remember { TvPlayerState() }

/** Full-screen live broadcast via TvView, or a friendly fallback when no tuner exists. */
@Composable
fun PlayerSurface(
    channel: PhysicalChannel?,
    fallbackInputId: String?,
    playerState: TvPlayerState,
    modifier: Modifier = Modifier,
) {
    val generation = playerState.playbackGeneration
    val playbackAllowed = playerState.playbackAllowed
    val windowFocused = LocalWindowInfo.current.isWindowFocused
    var readyToAttach by remember(generation) { mutableStateOf(false) }

    // The activity's ON_START can precede completion of the system launcher
    // transition. Let the window regain focus before requesting a new session.
    // Once attached, temporary system dialogs must not interrupt playback.
    LaunchedEffect(generation, playbackAllowed, windowFocused) {
        if (playbackAllowed && windowFocused && !readyToAttach) {
            if (generation > 1) delay(RESUME_FOCUS_SETTLE_MS)
            readyToAttach = true
            Log.d("HomelabTuner", "Window ready for tuner: generation $generation")
        }
    }

    Box(modifier.background(Color.Black)) {
        if (channel == null) {
            Column(
                modifier = Modifier.align(Alignment.Center),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text("No TV tuner detected", color = TextPrimary, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(8.dp))
                Text(
                    "Connect an antenna input, or use the guide from the menu",
                    color = TextSecondary,
                    fontSize = 14.sp,
                )
            }
        } else if (playbackAllowed && readyToAttach) {
            key(generation) {
                AndroidView(
                    factory = { ctx ->
                        TvView(ctx).apply {
                            layoutParams =
                                FrameLayout.LayoutParams(
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                )
                            playerState.attachView(this)
                            setOnUnhandledInputEventListener { event ->
                                event is KeyEvent && playerState.onUnhandledInteractiveKey(event)
                            }
                            val tunerView = this
                            setCallback(
                                object : TvView.TvInputCallback() {
                                    override fun onTracksChanged(inputId: String, tracks: MutableList<TvTrackInfo>) {
                                        playerState.mediaTracksChanged(tunerView, inputId, tracks)
                                    }

                                    override fun onVideoAvailable(inputId: String) {
                                        playerState.mediaVideoAvailable(tunerView, inputId)
                                        Log.d("HomelabTuner", "Video available")
                                    }

                                    override fun onVideoUnavailable(inputId: String, reason: Int) {
                                        playerState.mediaVideoUnavailable(tunerView, inputId)
                                        Log.d("HomelabTuner", "Video unavailable: reason=$reason")
                                    }

                                    override fun onVideoSizeChanged(inputId: String, width: Int, height: Int) {
                                        playerState.mediaSizeChanged(tunerView, inputId, width, height)
                                    }

                                    override fun onConnectionFailed(inputId: String) {
                                        playerState.mediaVideoUnavailable(tunerView, inputId)
                                        Log.w("HomelabTuner", "Tuner connection failed")
                                    }

                                    override fun onTrackSelected(inputId: String, type: Int, trackId: String?) {
                                        playerState.mediaTrackSelected(tunerView, inputId, type, trackId)
                                    }
                                }
                            )
                        }
                    },
                    modifier = Modifier.fillMaxSize(),
                    onRelease = { view -> playerState.releaseView(view) },
                    update = { view ->
                        playerState.tuneIfNeeded(view, channel.inputId ?: fallbackInputId, channel.uri)
                    },
                )
            }
        }
    }
}

/** Banner when a reminded show is starting: OK tunes to it, BACK dismisses. */
@Composable
fun ReminderOverlay(title: String, channelNumber: String, modifier: Modifier = Modifier) {
    Column(
        modifier
            .padding(top = 32.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(Color(0xF2161616))
            .padding(horizontal = 28.dp, vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("⏰ STARTING NOW", color = JellyfinBlue, fontSize = 12.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(4.dp))
        Text(
            title,
            color = TextPrimary,
            fontSize = 20.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text("on channel $channelNumber", color = TextSecondary, fontSize = 13.sp)
        Spacer(Modifier.height(8.dp))
        Text("OK · Watch      BACK · Dismiss", color = TextSecondary, fontSize = 12.sp)
    }
}

/** Big on-screen readout while typing a channel number on the remote, e.g. "20.-". */
@Composable
fun NumberEntryOverlay(entry: String, modifier: Modifier = Modifier) {
    if (entry.isEmpty()) return
    Box(
        modifier
            .padding(40.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(Color(0xCC101010))
            .padding(horizontal = 28.dp, vertical = 14.dp)
    ) {
        val display = if (entry.endsWith('.')) "$entry–" else entry
        Text(
            display,
            color = TextPrimary,
            fontSize = 40.sp,
            fontWeight = FontWeight.Bold,
        )
    }
}

/**
 * Channel-switch info bar: logo, number, current program with progress, up next.
 * [showClock] adds the system time and date on the right (INFO-triggered only).
 */
@Composable
fun ZapperOverlay(
    visible: Boolean,
    channel: PhysicalChannel?,
    guide: ChannelGuide?,
    showClock: Boolean = false,
    modifier: Modifier = Modifier,
    media: BroadcastMediaInfo = BroadcastMediaInfo.EMPTY,
    timeIndex: GuideTimeIndex = GuideTimeIndex.EMPTY,
) {
    AnimatedVisibility(
        visible = visible && channel != null,
        enter = fadeIn() + slideInVertically { it / 2 },
        exit = fadeOut() + slideOutVertically { it / 2 },
        modifier = modifier,
    ) {
        val now = System.currentTimeMillis()
        val current = guide?.programAt(now, timeIndex::parse)
        val next = guide?.programAfter(now, timeIndex::parse)
        Box(
            Modifier.fillMaxWidth()
                .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xE6000000))))
                .padding(horizontal = 48.dp, vertical = 32.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(72.dp).clip(RoundedCornerShape(8.dp)).background(SurfaceColor),
                    contentAlignment = Alignment.Center,
                ) {
                    if (guide?.logo_url != null) {
                        AsyncImage(
                            model = guide.logo_url,
                            contentDescription = null,
                            modifier = Modifier.fillMaxSize().padding(8.dp),
                        )
                    } else {
                        Text(
                            channel?.displayNumber ?: "",
                            color = TextPrimary,
                            fontSize = 20.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
                Spacer(Modifier.width(20.dp))
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text(
                            channel?.displayNumber ?: "",
                            color = JellyfinBlue,
                            fontSize = 22.sp,
                            fontWeight = FontWeight.Bold,
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(
                            guide?.displayName ?: channel?.displayName ?: "",
                            color = TextSecondary,
                            fontSize = 16.sp,
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        current?.title ?: "No guide data",
                        color = TextPrimary,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val metadata = programMetadataLine(current, media, channelVideoFormat = channel?.videoFormat)
                    val standard = channel?.broadcastStandard?.takeUnless { it == BroadcastStandard.UNKNOWN }?.label
                    val mediaLine = listOfNotNull(standard, metadata.takeIf { it.isNotEmpty() }).joinToString(" · ")
                    if (mediaLine.isNotEmpty()) {
                        Text(
                            mediaLine,
                            color = TextPrimary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    val episodeLine = current?.episodeLine() ?: ""
                    if (episodeLine.isNotEmpty()) {
                        Text(
                            episodeLine,
                            color = TextSecondary,
                            fontSize = 14.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    val start = XmltvTime.parse(current?.start)
                    val stop = XmltvTime.parse(current?.stop)
                    if (start != null && stop != null && stop > start) {
                        Spacer(Modifier.height(8.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(formatClock(start), color = TextSecondary, fontSize = 12.sp)
                            Spacer(Modifier.width(8.dp))
                            Box(
                                Modifier.weight(1f)
                                    .height(4.dp)
                                    .clip(RoundedCornerShape(2.dp))
                                    .background(Color(0x33FFFFFF))
                            ) {
                                Box(
                                    Modifier.fillMaxHeight()
                                        .fillMaxWidth(((now - start).toFloat() / (stop - start)).coerceIn(0f, 1f))
                                        .background(JellyfinBlue)
                                )
                            }
                            Spacer(Modifier.width(8.dp))
                            Text(formatClock(stop), color = TextSecondary, fontSize = 12.sp)
                        }
                    }
                    if (next != null) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "Next · ${next.title}",
                            color = TextSecondary,
                            fontSize = 13.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                if (showClock) {
                    Spacer(Modifier.width(24.dp))
                    Column(horizontalAlignment = Alignment.End) {
                        Text(
                            formatClock(now),
                            color = TextPrimary,
                            fontSize = 22.sp,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            formatDay(now),
                            color = TextSecondary,
                            fontSize = 13.sp,
                        )
                    }
                }
            }
        }
    }
}
