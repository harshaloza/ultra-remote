package net.ultraremote.app.ui

import androidx.compose.foundation.layout.Spacer
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** For labels in places that can't grow: text gets larger with the phone's setting, but only up to [most] times. */
@Composable
fun LimitedText(most: Float, content: @Composable () -> Unit) {
    val now = LocalDensity.current
    CompositionLocalProvider(LocalDensity provides Density(now.density, now.fontScale.coerceAtMost(most)), content = content)
}

/** The height a bar needs for a title and a smaller line below it, at the phone's text size. */
@Composable
fun twoLineBarHeight() = with(LocalDensity.current) { (28.sp.toDp() + 16.sp.toDp() + 16.dp).coerceAtLeast(64.dp) }

/** A file name that is too long loses its middle, because names often differ only at the end. */
@Composable
fun FileName(name: String, maxLines: Int, modifier: Modifier = Modifier) {
    val measurer = rememberTextMeasurer()
    val style = LocalTextStyle.current
    val color = LocalContentColor.current
    var drawn by remember { mutableStateOf<TextLayoutResult?>(null) }
    Spacer(
        modifier.semantics { text = AnnotatedString(name) } // a screen reader gets all of it
            .layout { measurable, room ->
                fun lay(s: String) = measurer.measure(s, style, maxLines = maxLines, constraints = Constraints(maxWidth = room.maxWidth))
                val result = lay(withoutMiddle(name) { !lay(it).hasVisualOverflow })
                drawn = result
                val size = result.size
                val spacer = measurable.measure(Constraints.fixed(size.width.coerceAtLeast(room.minWidth), size.height.coerceAtLeast(room.minHeight)))
                layout(spacer.width, spacer.height) { spacer.place(0, 0) }
            }
            .drawBehind { drawn?.let { drawText(it, color) } }
    )
}

/** [name], or as much of its start and end as [fits] with … between them. */
fun withoutMiddle(name: String, fits: (String) -> Boolean): String {
    if (fits(name)) return name
    fun keep(n: Int): String {
        var head = (n + 1) / 2
        var tail = name.length - n / 2
        // Never half of a character that takes two places, such as an emoji.
        if (head in 1 until name.length && name[head - 1].isHighSurrogate()) head--
        if (tail in 1 until name.length && name[tail].isLowSurrogate()) tail++
        return name.take(head).trimEnd() + "…" + name.drop(tail).trimStart()
    }
    var low = 0
    var high = name.length - 1
    while (low < high) {
        val middle = (low + high + 1) / 2
        if (fits(keep(middle))) low = middle else high = middle - 1
    }
    return keep(low)
}
