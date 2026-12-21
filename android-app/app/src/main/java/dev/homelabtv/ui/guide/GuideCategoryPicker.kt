package dev.homelabtv.ui.guide

import android.view.KeyEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.homelabtv.data.ProgramGenre
import dev.homelabtv.theme.AppBackground
import dev.homelabtv.theme.JellyfinBlue
import dev.homelabtv.theme.SurfaceColor
import dev.homelabtv.theme.SurfaceLight
import dev.homelabtv.theme.TextPrimary
import dev.homelabtv.theme.TextSecondary
import kotlinx.coroutines.delay

private fun ProgramGenre?.categoryLabel(): String = when (this) {
    null -> "All"
    ProgramGenre.MOVIE -> "Movies"
    else -> label
}

@Composable
internal fun CategoryFilterBar(
    selected: ProgramGenre?,
    matchCount: Int,
    scope: GuideCategoryScope,
    onOpen: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().height(30.dp).background(AppBackground).padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        val interaction = remember { MutableInteractionSource() }
        val focused by interaction.collectIsFocusedAsState()
        Text(
            "Category: ${selected.categoryLabel()}",
            modifier = Modifier.clip(RoundedCornerShape(4.dp))
                .background(if (focused) Color.White else SurfaceLight)
                .clickable(interactionSource = interaction, indication = null, onClick = onOpen)
                .padding(horizontal = 8.dp, vertical = 3.dp),
            color = if (focused) Color.Black else TextPrimary,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
        if (selected != null) {
            Text(
                if (matchCount == 0) "No matches · ${scope.label}"
                else "$matchCount channels · ${scope.label}",
                color = TextSecondary, fontSize = 12.sp, maxLines = 1,
                overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
            )
        } else {
            Spacer(Modifier.weight(1f))
        }
        Text("INFO / DISPLAY · Categories", color = JellyfinBlue, fontSize = 12.sp, maxLines = 1)
    }
}

/** Separate modal focus scope; Back dismisses it without closing the guide. */
@Composable
internal fun GuideCategoryPicker(
    selected: ProgramGenre?,
    scope: GuideCategoryScope,
    onSelect: (ProgramGenre?, GuideCategoryScope) -> Unit,
    onDismiss: () -> Unit,
) {
    val categories = remember { listOf<ProgramGenre?>(null) + ProgramGenre.entries }
    val selectedFocus = remember { FocusRequester() }
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Column(
            Modifier.fillMaxWidth(0.86f)
                .clip(RoundedCornerShape(12.dp))
                .background(AppBackground)
                .border(1.dp, SurfaceLight, RoundedCornerShape(12.dp))
                .padding(24.dp)
                .onPreviewKeyEvent { event ->
                    when (event.nativeKeyEvent.keyCode) {
                        KeyEvent.KEYCODE_INFO, KeyEvent.KEYCODE_MENU, KeyEvent.KEYCODE_GUIDE -> {
                            if (event.type == KeyEventType.KeyUp && !event.nativeKeyEvent.isCanceled) onDismiss()
                            true
                        }
                        // These remain guide commands, not commands for the
                        // category selector or the system live-TV application.
                        KeyEvent.KEYCODE_CHANNEL_UP, KeyEvent.KEYCODE_CHANNEL_DOWN,
                        KeyEvent.KEYCODE_PROG_RED, KeyEvent.KEYCODE_PROG_GREEN,
                        KeyEvent.KEYCODE_PROG_BLUE, KeyEvent.KEYCODE_PROG_YELLOW,
                        in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9,
                        in KeyEvent.KEYCODE_NUMPAD_0..KeyEvent.KEYCODE_NUMPAD_9,
                        KeyEvent.KEYCODE_PERIOD, KeyEvent.KEYCODE_NUMPAD_DOT,
                        KeyEvent.KEYCODE_MINUS, KeyEvent.KEYCODE_NUMPAD_SUBTRACT -> true
                        else -> false
                    }
                },
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("Program categories", color = TextPrimary, fontSize = 22.sp, fontWeight = FontWeight.Bold)
            Text("Select a category or search range to apply. Back returns without changes.", color = TextSecondary, fontSize = 13.sp)
            Text("Search range", color = TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GuideCategoryScope.entries.forEach { option ->
                    CategoryChoice(
                        label = option.label,
                        active = option == scope,
                        onClick = { onSelect(selected, option) },
                        modifier = Modifier.weight(1f),
                        height = 34,
                    )
                }
            }
            Spacer(Modifier.height(2.dp))
            categories.chunked(3).forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    row.forEach { category ->
                        CategoryChoice(
                            label = category.categoryLabel(),
                            active = category == selected,
                            modifier = Modifier.weight(1f)
                                .then(if (category == selected) Modifier.focusRequester(selectedFocus) else Modifier),
                            onClick = { onSelect(category, scope) },
                        )
                    }
                    repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
            LaunchedEffect(selected) {
                // Wait for the dialog's focus targets to attach.
                delay(100)
                selectedFocus.requestFocus()
            }
        }
    }
}


/** The range buttons and categories share the same remote focus treatment. */
@Composable
private fun CategoryChoice(
    label: String,
    active: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    height: Int = 42,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    Box(
        modifier.height(height.dp)
            .clip(RoundedCornerShape(6.dp))
            .background(if (focused) Color.White else SurfaceColor)
            .border(1.dp, if (active && !focused) JellyfinBlue else SurfaceLight, RoundedCornerShape(6.dp))
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(horizontal = 10.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        Text(
            (if (active) "✓ " else "") + label,
            color = if (focused) Color.Black else if (active) JellyfinBlue else TextPrimary,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
