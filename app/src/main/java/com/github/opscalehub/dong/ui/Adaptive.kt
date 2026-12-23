package com.github.opscalehub.dong.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.foundation.layout.ime
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/*
 * Layout decisions by available room, never by device model (docs/16). Room is counted in text, not
 * only in dp: a 360dp phone at font size 1.5 has the room of a 240dp phone.
 */

/** From this window width the tabs move to a rail at the side and content stops stretching. */
const val WIDE_DP = 600
/** Widest readable column of cards and forms. */
val MAX_CONTENT = 640.dp
private const val CRAMPED_DP = 340f

@Composable
fun wideWindow(): Boolean = LocalConfiguration.current.screenWidthDp >= WIDE_DP

/** Too little room for a name and an amount side by side: small phone, split screen or large text. */
@Composable
fun cramped(): Boolean = LocalConfiguration.current.screenWidthDp / LocalDensity.current.fontScale < CRAMPED_DP

/** [main] with [trailing] (an amount, a field) beside it, or under it when [cramped]. */
@Composable
fun RowScope.MainAndTrailing(main: @Composable () -> Unit, trailing: @Composable () -> Unit) {
    if (cramped()) Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) { main(); trailing() }
    else {
        Column(Modifier.weight(1f)) { main() }
        Spacer(Modifier.width(8.dp))
        trailing()
    }
}

/** Two tiles side by side, or stacked when [cramped]. Each gets the modifier to use. */
@Composable
fun TilePair(first: @Composable (Modifier) -> Unit, second: (@Composable (Modifier) -> Unit)? = null) {
    if (cramped() || second == null) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        first(Modifier.fillMaxWidth())
        second?.invoke(Modifier.fillMaxWidth())
    } else Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        first(Modifier.weight(1f))
        second(Modifier.weight(1f))
    }
}

/**
 * One line that is never cut: the text shrinks (down to 10sp) until it fits. For amounts, where a
 * missing digit would be a wrong number.
 */
@Composable
fun FitText(text: String, modifier: Modifier = Modifier, style: TextStyle = LocalTextStyle.current, fontWeight: FontWeight? = null, color: Color = Color.Unspecified, textAlign: TextAlign? = null) {
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    BoxWithConstraints(modifier, contentAlignment = if (textAlign == TextAlign.Center) Alignment.Center else Alignment.CenterStart) {
        val room = constraints.maxWidth
        val weighted = if (fontWeight != null) style.copy(fontWeight = fontWeight) else style
        val fitted = remember(text, weighted, room, density) {
            if (room == Constraints.Infinity) return@remember weighted
            var size = weighted.fontSize.value
            fun at(s: Float) = weighted.copy(fontSize = s.sp, lineHeight = (s * 1.6f).sp)
            while (size > 10f && measurer.measure(text, at(size), softWrap = false, maxLines = 1, density = density).size.width > room) size -= 1f
            at(size)
        }
        Text(text, style = fitted, color = color, textAlign = textAlign, maxLines = 1, softWrap = false)
    }
}

/** The keyboard is open in a window too low for it and the usual headings and buttons together. */
@Composable
fun keyboardLeavesLittleRoom(): Boolean {
    val low = androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp < 480
    return low && androidx.compose.foundation.layout.WindowInsets.ime.getBottom(androidx.compose.ui.platform.LocalDensity.current) > 0
}
