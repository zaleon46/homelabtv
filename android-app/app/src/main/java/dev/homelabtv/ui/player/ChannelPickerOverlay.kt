package dev.homelabtv.ui.player

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.homelabtv.data.PhysicalChannel
import dev.homelabtv.data.normalizeChannelNumber
import dev.homelabtv.theme.AppBackground
import dev.homelabtv.theme.JellyfinBlue
import dev.homelabtv.theme.SurfaceColor
import dev.homelabtv.theme.SurfaceLight
import dev.homelabtv.theme.TextPrimary
import dev.homelabtv.theme.TextSecondary
import dev.homelabtv.ui.channelPickerWindow

/** A non-focus-stealing, remote-controlled list over the currently playing tuner. */
@Composable
internal fun ChannelPickerOverlay(
    entry: String,
    matches: List<PhysicalChannel>,
    selectedIndex: Int,
    modifier: Modifier = Modifier,
) {
    if (entry.isEmpty()) return
    val visible = channelPickerWindow(matches.size, selectedIndex, 6)
    Column(
        modifier.padding(top = 28.dp, end = 32.dp).width(330.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(AppBackground)
            .border(1.dp, SurfaceLight, RoundedCornerShape(12.dp))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text("Tune to channel", color = TextSecondary, fontSize = 14.sp)
            Text(entry, color = JellyfinBlue, fontSize = 26.sp, fontWeight = FontWeight.Bold, maxLines = 1)
        }
        if (matches.isEmpty()) {
            Text("No matching channels", color = TextPrimary, fontSize = 16.sp, modifier = Modifier.padding(vertical = 12.dp))
        }
        for (index in visible) {
            val channel = matches[index]
            val selected = index == selectedIndex
            val number = normalizeChannelNumber(channel.displayNumber)
            val sameNumber = matches.filter { normalizeChannelNumber(it.displayNumber) == number }
            val duplicate = sameNumber.size > 1
            val sameStandard = sameNumber.filter { it.broadcastStandard == channel.broadcastStandard }
            val standardLabel = if (sameStandard.size > 1) {
                "${channel.broadcastStandard.label} · ${sameStandard.indexOf(channel) + 1}/${sameStandard.size}"
            } else channel.broadcastStandard.label
            val nameColor = if (selected) Color.Black else TextPrimary
            val detailColor = if (selected) Color.DarkGray else TextSecondary
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp))
                    .background(if (selected) Color.White else SurfaceColor)
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(number, color = nameColor, fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(58.dp))
                Column(Modifier.weight(1f)) {
                    Text(channel.displayName, color = nameColor, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (duplicate) {
                        Text(standardLabel, color = detailColor, fontSize = 11.sp, maxLines = 1)
                    }
                }
            }
        }
        if (matches.size > visible.count()) {
            Text("${selectedIndex + 1} of ${matches.size} channels", color = TextSecondary, fontSize = 12.sp)
        }
        Text("↑ ↓ Browse · ← Edit · OK Tune · BACK Cancel", color = TextSecondary, fontSize = 11.sp, maxLines = 1)
    }
}
