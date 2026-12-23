package dev.homelabtv.ui.menu

import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ExitToApp
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.homelabtv.data.TunerPreference
import dev.homelabtv.theme.JellyfinBlue
import dev.homelabtv.theme.SurfaceLight
import dev.homelabtv.theme.TextPrimary
import dev.homelabtv.theme.TextSecondary
import dev.homelabtv.ui.components.MenuListItem
import dev.homelabtv.ui.components.StatusPill
import kotlinx.coroutines.delay

/** Left-side navigation panel, Jellyfin drawer style. */
@Composable
fun MenuOverlay(
    showSettings: Boolean,
    showBroadcastPreferences: Boolean,
    isOnline: Boolean,
    lastUpdatedMillis: Long?,
    serverUrl: String,
    tunerInfo: String,
    onServerUrlChange: (String) -> Unit,
    onResume: () -> Unit,
    onOpenGuide: () -> Unit,
    onRefresh: () -> Unit,
    onOpenSettings: () -> Unit,
    onCloseSettings: () -> Unit,
    onReloadChannels: () -> Unit,
    onScanChannels: () -> Unit,
    guideDensityLabel: String,
    onCycleGuideDensity: () -> Unit,
    tunerPreference: TunerPreference,
    onOpenTunerPreference: () -> Unit,
    onSelectTunerPreference: (TunerPreference) -> Unit,
    onCloseTunerPreference: () -> Unit,
    entryModeLabel: String,
    onCycleEntryMode: () -> Unit,
    quickThresholdLabel: String?,
    onCycleQuickThreshold: () -> Unit,
    onRestartApp: () -> Unit,
    onExit: () -> Unit,
    modifier: Modifier = Modifier,
    hasCheckedServer: Boolean = true,
) {
    val firstItem = remember { FocusRequester() }
    val broadcastItem = remember { FocusRequester() }
    var returningFromBroadcast by remember { mutableStateOf(false) }
    val settingsScroll = rememberScrollState()
    LaunchedEffect(showSettings, showBroadcastPreferences) {
        val destination = if (showSettings && returningFromBroadcast) broadcastItem else firstItem
        returningFromBroadcast = showBroadcastPreferences
        if (showSettings) settingsScroll.scrollTo(0)
        delay(100)
        try {
            destination.requestFocus()
        } catch (_: Exception) {}
    }

    Row(modifier.fillMaxSize()) {
        Column(
            Modifier.width(380.dp).fillMaxHeight().background(Color(0xF2161616))
                .then(if (showSettings) Modifier.verticalScroll(settingsScroll) else Modifier)
                .padding(32.dp),
        ) {
            Row {
                Text("Homelab", color = TextPrimary, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                Text("TV", color = JellyfinBlue, fontSize = 24.sp, fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.height(10.dp))
            StatusPill(isOnline, lastUpdatedMillis, hasCheckedServer = hasCheckedServer)
            Spacer(Modifier.height(32.dp))

            if (showBroadcastPreferences) {
                Text("Broadcast preference", color = TextPrimary, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(12.dp))
                Text("When both versions of a channel exist:", color = TextSecondary, fontSize = 14.sp)
                Spacer(Modifier.height(12.dp))
                TunerPreference.entries.forEach { preference ->
                    val selected = preference == tunerPreference
                    MenuListItem(
                        if (selected) "${preference.label} (selected)" else preference.label,
                        if (selected) Icons.Default.Check else Icons.AutoMirrored.Filled.List,
                        { onSelectTunerPreference(preference) },
                        focusRequester = if (selected) firstItem else null,
                    )
                }
                Spacer(Modifier.height(16.dp))
                MenuListItem("Back", Icons.AutoMirrored.Filled.ArrowBack, onCloseTunerPreference)
            } else if (showSettings) {
                Text("Settings", color = TextPrimary, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(16.dp))
                MenuListItem(guideDensityLabel, Icons.AutoMirrored.Filled.List, onCycleGuideDensity, focusRequester = firstItem)
                MenuListItem("Broadcast: ${tunerPreference.label}", Icons.Default.Settings, onOpenTunerPreference, focusRequester = broadcastItem)
                MenuListItem("Reload Channel List", Icons.Default.Refresh, onReloadChannels)
                MenuListItem("Scan Channels (TV Setup)", Icons.Default.Search, onScanChannels)
                MenuListItem(entryModeLabel, Icons.Default.Edit, onCycleEntryMode)
                if (quickThresholdLabel != null) {
                    MenuListItem(quickThresholdLabel, Icons.Default.Add, onCycleQuickThreshold)
                }
                Spacer(Modifier.height(16.dp))
                TextField(
                    value = serverUrl,
                    onValueChange = onServerUrlChange,
                    label = { Text("Server URL") },
                    singleLine = true,
                    colors =
                        TextFieldDefaults.colors(
                            focusedTextColor = TextPrimary,
                            unfocusedTextColor = TextPrimary,
                            focusedContainerColor = SurfaceLight,
                            unfocusedContainerColor = SurfaceLight,
                            focusedIndicatorColor = JellyfinBlue,
                            focusedLabelColor = JellyfinBlue,
                        ),
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(16.dp))
                Text("Tuner input", color = TextSecondary, fontSize = 12.sp)
                Text(tunerInfo, color = TextPrimary, fontSize = 13.sp)
                Spacer(Modifier.height(24.dp))
                MenuListItem("Back", Icons.AutoMirrored.Filled.ArrowBack, onCloseSettings)
            } else {
                MenuListItem("Resume", Icons.Default.PlayArrow, onResume, focusRequester = firstItem)
                MenuListItem("Program Guide", Icons.AutoMirrored.Filled.List, onOpenGuide)
                MenuListItem("Refresh Guide", Icons.Default.Refresh, onRefresh)
                MenuListItem("Settings", Icons.Default.Settings, onOpenSettings)
                MenuListItem("Restart App", Icons.Default.Build, onRestartApp)
                Spacer(Modifier.weight(1f))
                MenuListItem("Exit App", Icons.AutoMirrored.Filled.ExitToApp, onExit)
            }
        }
        Box(
            Modifier.weight(1f)
                .fillMaxHeight()
                .background(Brush.horizontalGradient(listOf(Color(0xB3000000), Color.Transparent)))
        )
    }
}
