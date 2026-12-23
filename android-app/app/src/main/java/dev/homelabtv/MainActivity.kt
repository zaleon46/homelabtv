package dev.homelabtv

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.tv.TvInputInfo
import android.media.tv.TvInputManager
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import android.view.KeyEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.homelabtv.data.forChannel
import dev.homelabtv.data.mergeGuide
import dev.homelabtv.theme.HomelabTVTheme
import dev.homelabtv.theme.JellyfinBlue
import dev.homelabtv.ui.MainViewModel
import dev.homelabtv.ui.NumberEntryMode
import dev.homelabtv.ui.appendChannelDigit
import dev.homelabtv.ui.appendChannelSeparator
import dev.homelabtv.ui.channelPickerAutomaticIndex
import dev.homelabtv.ui.channelPickerInitialIndex
import dev.homelabtv.ui.channelPickerMatches
import dev.homelabtv.ui.channelPickerSearchEntry
import dev.homelabtv.ui.channelPickerStep
import dev.homelabtv.ui.majorEntryComplete
import dev.homelabtv.ui.guide.GuideScreen
import dev.homelabtv.ui.menu.MenuOverlay
import dev.homelabtv.ui.player.ChannelPickerOverlay
import dev.homelabtv.ui.player.DetailsBanner
import dev.homelabtv.ui.player.NumberEntryOverlay
import dev.homelabtv.ui.player.PlayerSurface
import dev.homelabtv.ui.player.ReminderOverlay
import dev.homelabtv.ui.player.ZapperOverlay
import dev.homelabtv.ui.player.isInteractiveNavigationKey
import dev.homelabtv.ui.player.rememberTvPlayerState
import kotlinx.coroutines.delay

class MainActivity : ComponentActivity() {
    private var restartOnReturn = false
    internal var relaunchPending = false
        private set

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Live TV is always "actively watched" — never let the screensaver kick in
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContent { HomelabTVTheme { HomelabApp(this@MainActivity) } }
    }

    internal fun recordTunerStop(hadActiveTuner: Boolean) {
        // Do not restart for permission prompts before a tuner exists, activity
        // destruction, or a restart/exit already requested by the viewer.
        restartOnReturn = Build.MANUFACTURER.equals("Sony", ignoreCase = true) &&
            hadActiveTuner && !isFinishing && !isChangingConfigurations && !relaunchPending
    }

    override fun onRestart() {
        super.onRestart()
        if (restartOnReturn && !isFinishing && !relaunchPending) {
            restartOnReturn = false
            // On the Sony tuner, a new TvView in a previously stopped activity
            // can silently ignore tuning. The explicit Restart App path works.
            // Reuse that path only when returning after releasing a live tuner.
            Log.d("HomelabTuner", "Foreground return: restarting player activity")
            restartApp("foreground return")
        }
    }

    internal fun restartApp(reason: String, beforeLaunch: () -> Unit = {}): Boolean {
        if (relaunchPending || isFinishing) return false
        val relaunch = packageManager.getLeanbackLaunchIntentForPackage(packageName)
            ?: packageManager.getLaunchIntentForPackage(packageName)
            ?: return false
        relaunch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        relaunchPending = true
        return try {
            beforeLaunch()
            startActivity(relaunch)
            Log.d("HomelabTuner", "Activity relaunch requested: $reason")
            true
        } catch (e: Exception) {
            relaunchPending = false
            Log.w("HomelabTuner", "Unable to relaunch activity: $reason", e)
            false
        }
    }
}

// Not exposed as a Manifest.permission constant in current SDKs
private const val READ_TV_LISTINGS_PERMISSION = "android.permission.READ_TV_LISTINGS"

// A second INFO press this soon after the banner appeared upgrades to the
// detailed banner; later than this it just dismisses everything.
private const val INFO_DOUBLE_PRESS_WINDOW_MS = 2000L

private val HANDLED_KEYS =
    setOf(
        KeyEvent.KEYCODE_DPAD_UP,
        KeyEvent.KEYCODE_DPAD_DOWN,
        KeyEvent.KEYCODE_CHANNEL_UP,
        KeyEvent.KEYCODE_CHANNEL_DOWN,
        KeyEvent.KEYCODE_DPAD_CENTER,
        KeyEvent.KEYCODE_ENTER,
        KeyEvent.KEYCODE_NUMPAD_ENTER,
        KeyEvent.KEYCODE_GUIDE,
        KeyEvent.KEYCODE_INFO,
        KeyEvent.KEYCODE_LAST_CHANNEL,
        KeyEvent.KEYCODE_DPAD_LEFT,
    )

private val CHANNEL_PICKER_NAVIGATION_KEYS =
    setOf(
        KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN,
        KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT,
        KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER,
        KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_DEL,
    )

private fun digitFor(keyCode: Int): Int? =
    when (keyCode) {
        in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 -> keyCode - KeyEvent.KEYCODE_0
        in KeyEvent.KEYCODE_NUMPAD_0..KeyEvent.KEYCODE_NUMPAD_9 -> keyCode - KeyEvent.KEYCODE_NUMPAD_0
        else -> null
    }

// Remotes and physical keyboards may send a decimal or a dash.
private fun isChannelSeparator(keyCode: Int): Boolean =
    when (keyCode) {
        KeyEvent.KEYCODE_PERIOD,
        KeyEvent.KEYCODE_NUMPAD_DOT,
        KeyEvent.KEYCODE_MINUS,
        KeyEvent.KEYCODE_NUMPAD_SUBTRACT -> true
        else -> false
    }

private enum class Overlay {
    NONE,
    GUIDE,
    MENU,
    SETTINGS,
    BROADCAST_PREFERENCE,
}

@Composable
private fun HomelabApp(activity: MainActivity, viewModel: MainViewModel = viewModel()) {
    val context = LocalContext.current
    val guideState by viewModel.guideState.collectAsStateWithLifecycle()
    var overlay by remember { mutableStateOf(Overlay.NONE) }
    val playerState = rememberTvPlayerState()

    // Own the tuner only while this activity is visible. Pressing HOME or
    // launching the tuner setup must not leave broadcast audio behind.
    LifecycleStartEffect(playerState) {
        // A returning activity that requested a replacement must not acquire
        // a second tuner session before the replacement is launched.
        if (!activity.relaunchPending) playerState.startPlayback()
        onStopOrDispose {
            activity.recordTunerStop(playerState.playbackAllowed && playerState.tvView != null)
            playerState.stopPlayback("activity stopped")
        }
    }

    // Without READ_TV_LISTINGS the TvProvider hides every channel we didn't create,
    // so the tuner looks missing even when it's fine. Ask once on launch.
    val permissionLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) viewModel.reloadChannels()
        }
    LaunchedEffect(Unit) {
        val status = ContextCompat.checkSelfPermission(context, READ_TV_LISTINGS_PERMISSION)
        if (status != PackageManager.PERMISSION_GRANTED) {
            permissionLauncher.launch(READ_TV_LISTINGS_PERMISSION)
        } else {
            viewModel.reloadChannels()
        }
    }

    // INFO banners: press 1 -> bottom zapper bar, quick press 2 -> detailed top
    // banner with track options, press 3 (or a slow press 2) -> everything away.
    var zapCounter by remember { mutableIntStateOf(0) }
    var zapperVisible by remember { mutableStateOf(false) }
    var zapperShownAt by remember { mutableLongStateOf(0L) }
    // The system clock/date only rides along when the banner came from INFO
    var zapperShowsClock by remember { mutableStateOf(false) }
    var showDetails by remember { mutableStateOf(false) }
    LaunchedEffect(zapCounter) {
        if (zapCounter > 0) {
            zapperShownAt = SystemClock.uptimeMillis()
            zapperVisible = true
            delay(4000)
            zapperVisible = false
        }
    }
    // The detailed banner times itself out
    LaunchedEffect(showDetails) {
        if (showDetails) {
            delay(10_000)
            showDetails = false
        }
    }
    // Announce the current channel with the banner once the app has started up
    LaunchedEffect(guideState.hasLoadedCache) {
        if (guideState.hasLoadedCache && zapCounter == 0) {
            zapperShowsClock = false
            zapCounter++
        }
    }

    val onInfoPressed: () -> Unit = {
        val pressedAt = SystemClock.uptimeMillis()
        when {
            showDetails -> showDetails = false
            zapperVisible -> {
                zapperVisible = false
                if (pressedAt - zapperShownAt <= INFO_DOUBLE_PRESS_WINDOW_MS) showDetails = true
            }
            else -> {
                zapperShowsClock = true
                zapCounter++
            }
        }
    }
    // OK only toggles the bottom channel info bar — it can never escalate
    // to the detailed banner (that's INFO's job)
    val onOkPressed: () -> Unit = {
        if (zapperVisible) {
            zapperVisible = false
        } else {
            zapperShowsClock = false
            zapCounter++
        }
    }

    // Small bottom-left feedback toast (reminders set/removed, captions on/off)
    var toast by remember { mutableStateOf<String?>(null) }

    // Live number entry is a searchable list of physical channels. Keep the
    // explicit tuner row so identical ATSC 1.0/3.0 numbers remain selectable.
    var numberEntry by remember { mutableStateOf("") }
    var pickerExplicitSeparator by remember { mutableStateOf(false) }
    var pickerSelectedId by remember { mutableStateOf<Long?>(null) }
    var pickerCapturedKey by remember { mutableStateOf<Int?>(null) }
    val pickerNumbers by remember(viewModel) {
        derivedStateOf { viewModel.physicalChannels.map { it.displayNumber } }
    }
    val pickerSearchEntry by remember {
        derivedStateOf { channelPickerSearchEntry(numberEntry, pickerExplicitSeparator) }
    }
    val pickerMatchIndices by remember(viewModel) {
        derivedStateOf { channelPickerMatches(pickerSearchEntry, pickerNumbers) }
    }
    val pickerMatches by remember(viewModel) {
        derivedStateOf { pickerMatchIndices.mapNotNull { viewModel.physicalChannels.getOrNull(it) } }
    }
    val pickerSelectedIndex by remember(viewModel) {
        derivedStateOf {
            pickerMatches.indexOfFirst { it.id == pickerSelectedId }.takeIf { it >= 0 }
                ?: channelPickerInitialIndex(numberEntry, pickerNumbers, pickerMatchIndices)
        }
    }
    val cancelEntry: () -> Unit = {
        numberEntry = ""
        pickerExplicitSeparator = false
        pickerSelectedId = null
    }
    val commitEntry: () -> Unit = {
        val selected = pickerMatches.getOrNull(pickerSelectedIndex)
        val typed = numberEntry.trimEnd('.')
        cancelEntry()
        if (selected != null && viewModel.tuneToPhysicalChannel(selected)) {
            zapperShowsClock = false
            zapCounter++
        } else {
            toast = "Channel $typed not found"
        }
    }
    val appendDigit: (Int) -> Unit = { digit ->
        numberEntry = appendChannelDigit(numberEntry, digit, viewModel::isMajorEntryComplete)
        pickerSelectedId = null
        zapperVisible = false
    }
    val appendLiveSeparator: () -> Unit = {
        if (numberEntry.isNotEmpty()) {
            numberEntry = appendChannelSeparator(numberEntry)
            pickerExplicitSeparator = true
            pickerSelectedId = null
        }
    }
    val automaticIndex by remember(viewModel) {
        derivedStateOf { channelPickerAutomaticIndex(numberEntry, pickerNumbers, pickerMatchIndices) }
    }

    // A major/prefix search waits for OK indefinitely. Only a unique exact
    // subchannel may auto-tune, after a pause, and never while browsing.
    LaunchedEffect(
        numberEntry, pickerSelectedId, pickerCapturedKey, automaticIndex,
        overlay, showDetails, viewModel.dueReminder, playerState.interactiveControlsActive,
        playerState.playbackAllowed,
    ) {
        if (overlay != Overlay.NONE || showDetails || viewModel.dueReminder != null ||
            playerState.interactiveControlsActive || !playerState.playbackAllowed
        ) {
            cancelEntry()
            return@LaunchedEffect
        }
        if (numberEntry.isEmpty() || automaticIndex == null ||
            pickerSelectedId != null || pickerCapturedKey != null
        ) return@LaunchedEffect
        val expectedEntry = numberEntry
        delay(2000)
        // Check the current states again in case a key arrived as the timer expired.
        if (numberEntry == expectedEntry && pickerSelectedId == null && pickerCapturedKey == null &&
            automaticIndex != null && overlay == Overlay.NONE && !showDetails &&
            viewModel.dueReminder == null && !playerState.interactiveControlsActive && playerState.playbackAllowed
        ) commitEntry()
    }

    // A channel rescan may replace tuner rows. Do not carry an open picker
    // or a captured key through the activity's background/foreground transition.
    LifecycleResumeEffect(Unit) {
        viewModel.reloadChannels()
        onPauseOrDispose {
            cancelEntry()
            pickerCapturedKey = null
            playerState.leaveInteractiveControls()
        }
    }

    // Guide number entry is deliberately separate from live tuning. The
    // preview still plays the original channel while the guide moves focus.
    val guideChannels = remember(viewModel.physicalChannels, guideState.channels) {
        mergeGuide(viewModel.physicalChannels, guideState.channels)
    }
    val guideNumbers = remember(guideChannels) { guideChannels.map { it.physical_channel } }
    var guideNumberEntry by remember { mutableStateOf("") }
    var guideCategoryPickerOpen by remember { mutableStateOf(false) }
    var guideEntryActionKey by remember { mutableStateOf<Int?>(null) }
    var guideJumpSequence by remember { mutableLongStateOf(0L) }
    var guideChannelJump by remember { mutableStateOf<Pair<Long, String>?>(null) }
    val commitGuideEntry: () -> Unit = {
        val target = guideNumberEntry.trimEnd('.')
        guideNumberEntry = ""
        if (target.isNotEmpty()) {
            if (guideChannels.isEmpty()) toast = "No channel listings available"
            else {
                guideJumpSequence++
                guideChannelJump = guideJumpSequence to target
            }
        }
    }
    LaunchedEffect(overlay, guideNumberEntry, guideEntryActionKey) {
        if (overlay != Overlay.GUIDE) {
            guideNumberEntry = ""
            guideEntryActionKey = null
            guideChannelJump = null
            guideCategoryPickerOpen = false
            return@LaunchedEffect
        }
        // Let OK commit explicitly, or wait after the final digit. Unlike
        // live TV, do not auto-commit before the viewer finishes typing/OK.
        if (guideNumberEntry.isNotEmpty() && guideEntryActionKey == null) {
            delay(2000)
            commitGuideEntry()
        }
    }

    LaunchedEffect(toast) {
        if (toast != null) {
            delay(3000)
            toast = null
        }
    }
    LaunchedEffect(playerState.interactiveControlsActive) {
        val hint = "NextGen: BACK to go back · Hold BACK to restore TV controls"
        if (playerState.interactiveControlsActive) {
            toast = hint
        } else if (playerState.restoredAfterDeclinedBack) {
            toast = "HomelabTV controls restored"
        } else if (toast == hint) {
            toast = null
        }
    }
    // A fully declined Back from live TV is our normal menu shortcut.
    // Consume once, and never open a menu over a different overlay.
    LaunchedEffect(playerState.localMenuRequested) {
        if (playerState.localMenuRequested) {
            playerState.consumeLocalMenuRequest()
            if (overlay == Overlay.NONE && !showDetails && viewModel.dueReminder == null && numberEntry.isEmpty()) {
                overlay = Overlay.MENU
            }
        }
    }
    LaunchedEffect(viewModel.dueReminder) {
        if (viewModel.dueReminder != null) {
            delay(45_000)
            viewModel.dismissReminder()
        }
    }

    val rootFocus = remember { FocusRequester() }
    LaunchedEffect(overlay, showDetails) {
        if (overlay == Overlay.NONE && !showDetails) {
            try {
                rootFocus.requestFocus()
            } catch (_: Exception) {}
        }
    }

    val currentChannel = viewModel.currentChannel
    val currentMedia = playerState.broadcastMediaFor(currentChannel)
    val currentGuide = remember(guideState.channels, currentChannel) { guideState.channels.forChannel(currentChannel) }
    val guideMetrics = viewModel.guideDensity.metrics

    Box(
        Modifier.fillMaxSize()
            .background(Color.Black)
            .focusRequester(rootFocus)
            .focusable()
            // Handle BACK before the focus system sees it — otherwise the first
            // press just clears the focus highlight and a second press is needed.
            .onPreviewKeyEvent { event ->
                val nativeEvent = event.nativeKeyEvent
                if (nativeEvent.action == KeyEvent.ACTION_DOWN && nativeEvent.keyCode != KeyEvent.KEYCODE_BACK) {
                    // A later navigation action supersedes an outstanding Back.
                    playerState.cancelPendingBack()
                }
                val pickerKey = nativeEvent.keyCode
                val pickerOpen = overlay == Overlay.NONE && !showDetails &&
                    numberEntry.isNotEmpty() && viewModel.dueReminder == null &&
                    !playerState.interactiveControlsActive
                val pickerDigit = digitFor(pickerKey)
                val pickerSeparator = isChannelSeparator(pickerKey)
                val pickerNavigation = pickerKey in CHANNEL_PICKER_NAVIGATION_KEYS
                if ((pickerOpen && (pickerDigit != null || pickerSeparator || pickerNavigation)) ||
                    pickerCapturedKey == pickerKey
                ) {
                    if (event.type == KeyEventType.KeyDown) {
                        pickerCapturedKey = pickerKey
                        if (pickerOpen && (pickerKey == KeyEvent.KEYCODE_DPAD_UP ||
                                pickerKey == KeyEvent.KEYCODE_DPAD_DOWN)
                        ) {
                            val delta = if (pickerKey == KeyEvent.KEYCODE_DPAD_UP) -1 else 1
                            val next = channelPickerStep(pickerMatches.size, pickerSelectedIndex, delta)
                            pickerSelectedId = pickerMatches.getOrNull(next)?.id
                        }
                    } else if (event.type == KeyEventType.KeyUp) {
                        pickerCapturedKey = null
                        if (pickerOpen && !nativeEvent.isCanceled) {
                            when {
                                pickerDigit != null -> appendDigit(pickerDigit)
                                pickerSeparator -> appendLiveSeparator()
                                pickerKey == KeyEvent.KEYCODE_BACK -> cancelEntry()
                                pickerKey == KeyEvent.KEYCODE_DPAD_LEFT || pickerKey == KeyEvent.KEYCODE_DEL -> {
                                    numberEntry = pickerSearchEntry.dropLast(1)
                                    if ('.' !in numberEntry) pickerExplicitSeparator = false
                                    pickerSelectedId = null
                                }
                                pickerKey == KeyEvent.KEYCODE_DPAD_CENTER ||
                                    pickerKey == KeyEvent.KEYCODE_ENTER ||
                                    pickerKey == KeyEvent.KEYCODE_NUMPAD_ENTER -> commitEntry()
                                // Up/Down already moved on key-down, including repeats.
                                // Right is swallowed; it must not open NextGen over the picker.
                                else -> Unit
                            }
                        }
                    }
                    return@onPreviewKeyEvent true
                }
                // Dedicated TV commands dismiss the picker and retain their
                // normal behavior. Never interrupt a number search on volume keys.
                if (pickerOpen && pickerKey in HANDLED_KEYS) cancelEntry()

                if (playerState.interactiveControlsActive && overlay == Overlay.NONE && !showDetails) {
                    val key = nativeEvent.keyCode
                    if (isInteractiveNavigationKey(key)) {
                        if (key == KeyEvent.KEYCODE_BACK) {
                            if (playerState.handleTunerBack(nativeEvent)) {
                                toast = "HomelabTV controls restored"
                            }
                        } else {
                            playerState.forwardInteractiveKey(nativeEvent)
                        }
                        return@onPreviewKeyEvent true
                    }
                    // GUIDE, dedicated channel keys, INFO and number entry
                    // remain available as escape routes back to our UI.
                    if (event.type == KeyEventType.KeyUp && (key in HANDLED_KEYS || digitFor(key) != null || isChannelSeparator(key))) {
                        playerState.leaveInteractiveControls()
                    }
                }
                if (overlay == Overlay.GUIDE) {
                    val key = nativeEvent.keyCode
                    if (key == KeyEvent.KEYCODE_INFO || key == KeyEvent.KEYCODE_MENU) {
                        if (event.type == KeyEventType.KeyUp && !nativeEvent.isCanceled) {
                            guideNumberEntry = ""
                            guideEntryActionKey = null
                            guideCategoryPickerOpen = true
                        }
                        return@onPreviewKeyEvent true
                    }
                    val digit = digitFor(key)
                    val separator = isChannelSeparator(key)
                    if (digit != null || separator) {
                        if (event.type == KeyEventType.KeyUp && !nativeEvent.isCanceled) {
                            if (digit != null) {
                                guideNumberEntry = appendChannelDigit(guideNumberEntry, digit) { prefix ->
                                    majorEntryComplete(prefix, guideNumbers, viewModel.numberEntryMode, viewModel.quickThreshold)
                                }
                            } else {
                                guideNumberEntry = appendChannelSeparator(guideNumberEntry)
                            }
                        }
                        return@onPreviewKeyEvent true
                    }
                    // Capture both halves of OK/Back while typing so the same
                    // button press cannot accidentally tune or close the guide.
                    val entryAction = key == KeyEvent.KEYCODE_DPAD_CENTER ||
                        key == KeyEvent.KEYCODE_ENTER || key == KeyEvent.KEYCODE_NUMPAD_ENTER ||
                        key == KeyEvent.KEYCODE_BACK
                    if (entryAction && (guideNumberEntry.isNotEmpty() || guideEntryActionKey == key)) {
                        if (event.type == KeyEventType.KeyDown) {
                            guideEntryActionKey = key
                        } else if (event.type == KeyEventType.KeyUp) {
                            guideEntryActionKey = null
                            if (!nativeEvent.isCanceled) {
                                if (key == KeyEvent.KEYCODE_BACK) guideNumberEntry = ""
                                else commitGuideEntry()
                            }
                        }
                        return@onPreviewKeyEvent true
                    }
                }
                if (nativeEvent.keyCode != KeyEvent.KEYCODE_BACK) return@onPreviewKeyEvent false

                // A broadcaster can open its own overlay as soon as a channel
                // tunes, without the viewer ever pressing Right. Let it handle
                // Back before opening our menu. Protect our own overlays and
                // reminders from being routed to the tuner.
                if (overlay == Overlay.NONE && !showDetails && viewModel.dueReminder == null) {
                    playerState.handleTunerBack(nativeEvent)
                    return@onPreviewKeyEvent true
                }
                playerState.cancelPendingBack()
                if (event.type == KeyEventType.KeyUp && !nativeEvent.isCanceled) {
                    when {
                        viewModel.dueReminder != null && overlay == Overlay.NONE -> viewModel.dismissReminder()
                        showDetails -> showDetails = false
                        overlay == Overlay.BROADCAST_PREFERENCE -> overlay = Overlay.SETTINGS
                        overlay == Overlay.SETTINGS -> overlay = Overlay.MENU
                        overlay != Overlay.NONE -> overlay = Overlay.NONE
                        else -> overlay = Overlay.MENU
                    }
                }
                true
            }
            .onKeyEvent { event ->
                val keyCode = event.nativeKeyEvent.keyCode
                if (showDetails) {
                    // D-pad and OK navigate the banner's own controls; INFO/GUIDE are ours
                    return@onKeyEvent when (keyCode) {
                        KeyEvent.KEYCODE_INFO -> {
                            if (event.type == KeyEventType.KeyUp) onInfoPressed()
                            true
                        }
                        KeyEvent.KEYCODE_GUIDE -> {
                            if (event.type == KeyEventType.KeyUp) {
                                showDetails = false
                                overlay = Overlay.GUIDE
                            }
                            true
                        }
                        else -> false
                    }
                }
                if (overlay != Overlay.NONE) {
                    // GUIDE stays ours even inside overlays — if it leaks to the
                    // system, Sony's own TV app launches over us
                    if (keyCode == KeyEvent.KEYCODE_GUIDE) {
                        if (event.type == KeyEventType.KeyUp) {
                            overlay = if (overlay == Overlay.GUIDE) Overlay.NONE else Overlay.GUIDE
                        }
                        return@onKeyEvent true
                    }
                    // Guide cells normally handle paging and time jumps.
                    // Swallow these buttons even while the guide is opening.
                    if (overlay == Overlay.GUIDE &&
                        (keyCode == KeyEvent.KEYCODE_CHANNEL_UP ||
                            keyCode == KeyEvent.KEYCODE_CHANNEL_DOWN ||
                            keyCode == KeyEvent.KEYCODE_PROG_RED ||
                            keyCode == KeyEvent.KEYCODE_PROG_GREEN ||
                            keyCode == KeyEvent.KEYCODE_PROG_BLUE ||
                            keyCode == KeyEvent.KEYCODE_PROG_YELLOW)
                    ) {
                        return@onKeyEvent true
                    }
                    return@onKeyEvent false
                }
                // Right opens broadcaster interactivity from full-screen TV.
                if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
                    playerState.enterInteractiveControls(event.nativeKeyEvent)
                    if (event.type == KeyEventType.KeyUp && playerState.interactiveControlsActive) {
                        cancelEntry()
                        zapperVisible = false
                    }
                    return@onKeyEvent true
                }
                val digit = digitFor(keyCode)
                val separator = isChannelSeparator(keyCode)
                if (digit == null && !separator && keyCode !in HANDLED_KEYS) {
                    // Surfaced in logcat so unknown remote buttons are easy to identify
                    if (event.type == KeyEventType.KeyUp) Log.d("HomelabKeys", "unhandled key: $keyCode")
                    return@onKeyEvent false
                }
                // Swallow KeyDown as well as KeyUp, so the system's own guide or
                // channel UIs never react to keys this app owns (e.g. Sony's guide
                // popping up over ours on KEYCODE_GUIDE)
                if (event.type != KeyEventType.KeyUp || event.nativeKeyEvent.isCanceled) return@onKeyEvent true
                when {
                    digit != null -> appendDigit(digit)
                    separator -> appendLiveSeparator()
                    keyCode == KeyEvent.KEYCODE_DPAD_UP || keyCode == KeyEvent.KEYCODE_CHANNEL_UP -> {
                        cancelEntry()
                        viewModel.zap(1)
                        zapperShowsClock = false
                        zapCounter++
                    }
                    keyCode == KeyEvent.KEYCODE_DPAD_DOWN || keyCode == KeyEvent.KEYCODE_CHANNEL_DOWN -> {
                        cancelEntry()
                        viewModel.zap(-1)
                        zapperShowsClock = false
                        zapCounter++
                    }
                    keyCode == KeyEvent.KEYCODE_LAST_CHANNEL -> {
                        cancelEntry()
                        if (viewModel.jumpBack()) {
                            zapperShowsClock = false
                            zapCounter++
                        }
                    }
                    keyCode == KeyEvent.KEYCODE_DPAD_LEFT -> {
                        // D-pad left doubles as last-channel for remotes without the key
                        if (viewModel.jumpBack()) {
                            zapperShowsClock = false
                            zapCounter++
                        }
                    }
                    keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER ||
                        keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                        // Long-press OK opens the detailed banner — the remote's ⓘ key
                        // always summons Sony's own system InfoBar on top of everything
                        // (firmware-level, unsuppressible), so OK covers all its jobs.
                        val isLongPress =
                            event.nativeKeyEvent.eventTime - event.nativeKeyEvent.downTime >= 600
                        when {
                            viewModel.dueReminder != null -> {
                                viewModel.watchReminder()
                                zapperShowsClock = false
                                zapCounter++
                            }
                            isLongPress -> {
                                zapperVisible = false
                                showDetails = true
                            }
                            else -> onOkPressed()
                        }
                    }
                    keyCode == KeyEvent.KEYCODE_GUIDE -> {
                        cancelEntry()
                        overlay = Overlay.GUIDE
                    }
                    keyCode == KeyEvent.KEYCODE_INFO -> onInfoPressed()
                }
                true
            }
    ) {
        // While the guide is open the TvView shrinks into the hero's top-right
        // corner (the guide leaves that region transparent as a mini player)
        val playerModifier =
            if (overlay == Overlay.GUIDE) {
                Modifier.align(Alignment.TopEnd)
                    .padding(top = guideMetrics.previewTop.dp, end = guideMetrics.previewEnd.dp)
                    .size(guideMetrics.previewWidth.dp, guideMetrics.previewHeight.dp)
            } else {
                Modifier.fillMaxSize()
            }
        PlayerSurface(
            channel = currentChannel,
            fallbackInputId = viewModel.fallbackInputId,
            playerState = playerState,
            modifier = playerModifier,
        )

        ZapperOverlay(
            visible = zapperVisible && overlay == Overlay.NONE && !showDetails && numberEntry.isEmpty(),
            channel = currentChannel,
            guide = currentGuide,
            showClock = zapperShowsClock,
            modifier = Modifier.align(Alignment.BottomCenter),
            media = currentMedia,
            timeIndex = guideState.timeIndex,
        )

        if (showDetails && overlay == Overlay.NONE) {
            DetailsBanner(
                channel = currentChannel,
                guide = currentGuide,
                timeIndex = guideState.timeIndex,
                playerState = playerState,
                modifier = Modifier.align(Alignment.TopCenter),
            )
        }

        when (overlay) {
            Overlay.GUIDE ->
                if (guideState.hasLoadedCache) GuideScreen(
                    channels = guideChannels,
                    channelJump = guideChannelJump,
                    categoryPickerOpen = guideCategoryPickerOpen,
                    categoryScope = viewModel.guideCategoryScope,
                    onCategoryScopeChange = viewModel::updateGuideCategoryScope,
                    onOpenCategoryPicker = {
                        guideNumberEntry = ""
                        guideEntryActionKey = null
                        guideCategoryPickerOpen = true
                    },
                    onDismissCategoryPicker = { guideCategoryPickerOpen = false },
                    onChannelJumpHandled = { number, found ->
                        if (!found) toast = "Channel $number not found"
                    },
                    genreIndex = guideState.genreIndex,
                    timeIndex = guideState.timeIndex,
                    scheduleIndex = guideState.scheduleIndex,
                    metrics = guideMetrics,
                    isOnline = guideState.isOnline,
                    initialChannelNumber = currentChannel?.displayNumber,
                    initialChannelId = currentChannel?.id,
                    liveMedia = currentMedia,
                    onTune = { guide ->
                        if (viewModel.tuneTo(guide)) {
                            overlay = Overlay.NONE
                            zapperShowsClock = false
                            zapCounter++
                        }
                    },
                    reminderKeys = viewModel.reminders.map { "${it.channel}|${it.startMillis}" }.toSet(),
                    onToggleReminder = { channel, program ->
                        val added = viewModel.toggleReminder(channel, program)
                        toast =
                            if (added) "⏰ Reminder set · ${program.title}"
                            else "Reminder removed · ${program.title}"
                    },
                )
            Overlay.MENU,
            Overlay.SETTINGS,
            Overlay.BROADCAST_PREFERENCE ->
                MenuOverlay(
                    showSettings = overlay == Overlay.SETTINGS,
                    showBroadcastPreferences = overlay == Overlay.BROADCAST_PREFERENCE,
                    isOnline = guideState.isOnline,
                    lastUpdatedMillis = guideState.lastUpdatedMillis,
                    hasCheckedServer = guideState.hasCheckedServer,
                    serverUrl = viewModel.serverUrl,
                    tunerInfo =
                        currentChannel?.let {
                            "${it.displayName} · ${it.broadcastStandard.label} (${it.inputId ?: viewModel.fallbackInputId ?: "no input id"})"
                        } ?: "No tuner detected",
                    onServerUrlChange = viewModel::updateServerUrl,
                    onResume = { overlay = Overlay.NONE },
                    onOpenGuide = { overlay = Overlay.GUIDE },
                    onRefresh = { viewModel.refreshNow() },
                    onOpenSettings = { overlay = Overlay.SETTINGS },
                    onCloseSettings = {
                        viewModel.refreshNow()
                        overlay = Overlay.MENU
                    },
                    onReloadChannels = {
                        viewModel.reloadChannels()
                        overlay = Overlay.NONE
                        zapperShowsClock = false
                        zapCounter++
                    },
                    onScanChannels = {
                        val manager = context.getSystemService(Context.TV_INPUT_SERVICE) as? TvInputManager
                        val tuner =
                            manager?.tvInputList?.firstOrNull {
                                it.type == TvInputInfo.TYPE_TUNER && !it.isPassthroughInput
                            }
                        val setupIntent = tuner?.createSetupIntent()
                        if (setupIntent != null) {
                            setupIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            try {
                                context.startActivity(setupIntent)
                            } catch (e: Exception) {
                                e.printStackTrace()
                            }
                        }
                    },
                    guideDensityLabel = "Guide layout: ${viewModel.guideDensity.label}",
                    onCycleGuideDensity = viewModel::cycleGuideDensity,
                    tunerPreference = viewModel.tunerPreference,
                    onOpenTunerPreference = { overlay = Overlay.BROADCAST_PREFERENCE },
                    onSelectTunerPreference = { preference ->
                        viewModel.updateTunerPreference(preference)
                        overlay = Overlay.SETTINGS
                    },
                    onCloseTunerPreference = { overlay = Overlay.SETTINGS },
                    entryModeLabel =
                        when (viewModel.numberEntryMode) {
                            NumberEntryMode.AUTO -> "Number Entry: Auto (learns your lineup)"
                            NumberEntryMode.LEADING_ZERO -> "Number Entry: Leading Zero (06.x)"
                            NumberEntryMode.QUICK -> "Number Entry: Quick"
                        },
                    onCycleEntryMode = viewModel::cycleNumberEntryMode,
                    quickThresholdLabel =
                        if (viewModel.numberEntryMode == NumberEntryMode.QUICK)
                            "Quick Rule: first digit above ${viewModel.quickThreshold} completes"
                        else null,
                    onCycleQuickThreshold = viewModel::cycleQuickThreshold,
                    onRestartApp = {
                        val restarted = activity.restartApp("Restart App") {
                            playerState.stopPlayback("Restart App")
                        }
                        if (!restarted) {
                            playerState.startPlayback()
                            toast = "Unable to restart app"
                        }
                    },
                    onExit = {
                        (context as? ComponentActivity)?.let { activity ->
                            playerState.stopPlayback("Exit App")
                            activity.finish()
                        }
                    },
                )
            Overlay.NONE -> {}
        }

        viewModel.dueReminder?.let { due ->
            if (overlay == Overlay.NONE) {
                ReminderOverlay(
                    title = due.title,
                    channelNumber = due.channel,
                    modifier = Modifier.align(Alignment.TopCenter),
                )
            }
        }

        toast?.let { message ->
            Box(
                Modifier.align(Alignment.BottomStart)
                    .padding(32.dp)
                    .background(Color(0xF2161616), RoundedCornerShape(8.dp))
                    .padding(horizontal = 16.dp, vertical = 10.dp)
            ) {
                Text(message, color = Color.White, fontSize = 14.sp)
            }
        }

        // Guide cache loading must not cover the live tuner at startup.
        // Show loading feedback only when the viewer actually opens the guide.
        if (overlay == Overlay.GUIDE && !guideState.hasLoadedCache) {
            Box(
                Modifier.fillMaxSize().background(Color(0xFF181818)),
                contentAlignment = Alignment.Center,
            ) {
                CircularProgressIndicator(color = JellyfinBlue)
            }
        }
        if (overlay == Overlay.GUIDE) {
            NumberEntryOverlay(
                entry = guideNumberEntry,
                modifier = Modifier.align(Alignment.TopEnd),
            )
        } else if (overlay == Overlay.NONE && !showDetails && viewModel.dueReminder == null) {
            ChannelPickerOverlay(
                entry = pickerSearchEntry,
                matches = pickerMatches,
                selectedIndex = pickerSelectedIndex,
                modifier = Modifier.align(Alignment.TopEnd),
            )
        }
    }
}
