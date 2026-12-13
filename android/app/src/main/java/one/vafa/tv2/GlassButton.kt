package one.vafa.tv2

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.IconButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

// Translucent layers keep the video visible without sampling or blurring the playback surface.
private val glass = Brush.verticalGradient(listOf(Color(0x55FFFFFF), Color(0x23FFFFFF)))
private val rim = Brush.verticalGradient(listOf(Color(0x99FFFFFF), Color(0x30FFFFFF)))

@Composable
fun GlassButton(label: String, click: () -> Unit, modifier: Modifier = Modifier,
                selected: Boolean = false, content: @Composable (Color) -> Unit) {
    var focus by remember { mutableStateOf(false) }
    val highlighted = focus && LocalInputModeManager.current.inputMode == InputMode.Keyboard
    val style = if (highlighted) Modifier.background(Color.White, CircleShape)
        .border(3.dp, Lime, CircleShape)
    else Modifier.background(glass, CircleShape).border(1.dp, rim, CircleShape)
    IconButton(onClick = click, modifier = modifier.size(48.dp)
        .semantics { contentDescription = label }
        .onFocusChanged { focus = it.isFocused }.then(style)) {
        content(if (highlighted) Ink else if (selected) Lime else Color.White)
    }
}
