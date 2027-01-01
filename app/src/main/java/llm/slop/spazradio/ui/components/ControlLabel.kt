package llm.slop.spazradio.ui.components

import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density

private const val MAX_CONTROL_FONT_SCALE = 1.3f
private const val MIN_SHRINK = 0.6f

/** Tabs and toolbar buttons have a fixed width, so their text stops growing here. Everything else scales fully. */
@Composable
fun CappedFontScale(content: @Composable () -> Unit) {
    val density = LocalDensity.current
    val capped = if (density.fontScale > MAX_CONTROL_FONT_SCALE) {
        Density(density.density, MAX_CONTROL_FONT_SCALE)
    } else {
        density
    }
    CompositionLocalProvider(LocalDensity provides capped, content = content)
}

/** A one-line label that shrinks to fit its button instead of breaking mid-word. */
@Composable
fun ControlLabel(
    text: String,
    style: TextStyle = LocalTextStyle.current,
    fontWeight: FontWeight? = null,
    color: Color = Color.Unspecified
) {
    val density = LocalDensity.current
    var shrink by remember(text, density) { mutableFloatStateOf(1f) }
    Text(
        text = text,
        style = style.copy(fontSize = style.fontSize * shrink),
        fontWeight = fontWeight,
        color = color,
        maxLines = 1,
        softWrap = false,
        overflow = TextOverflow.Ellipsis,
        onTextLayout = { if (it.hasVisualOverflow && shrink > MIN_SHRINK) shrink *= 0.92f }
    )
}
