package com.antigravity.control.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.PI
import kotlin.math.sin

/**
 * Exact 2×2 animated dot-matrix pulse glyph (`∷`) matching Google Antigravity Desktop's
 * active step indicator (shown next to in-progress steps in the official checklist card).
 */
@Composable
fun FourDotPulseGlyph(
    color: Color,
    size: Dp = 15.dp,
    modifier: Modifier = Modifier
) {
    val transition = rememberInfiniteTransition(label = "agy_4dot")
    val phase by transition.animateFloat(
        initialValue = 0f,
        targetValue = (2f * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "agy_4dot_phase"
    )

    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val r = (minOf(w, h) * 0.145f).coerceAtLeast(1.4f)
        val lo = 0.30f
        val hi = 0.70f

        val positions = listOf(
            Offset(w * lo, h * lo) to 0f,
            Offset(w * hi, h * lo) to (PI * 0.5).toFloat(),
            Offset(w * hi, h * hi) to PI.toFloat(),
            Offset(w * lo, h * hi) to (PI * 1.5).toFloat()
        )
        positions.forEach { (center, offset) ->
            val wave = ((sin((phase - offset).toDouble()) + 1.0) * 0.5).toFloat()
            val alpha = 0.28f + 0.72f * wave
            drawCircle(
                color = color.copy(alpha = alpha),
                radius = r,
                center = center
            )
        }
    }
}

/**
 * Exact Google Antigravity Desktop live loading text shimmer sweep:
 * Smooth silver-white spotlight gliding continuously left-to-right across muted status text
 * (e.g. `Investigating drag-out disconnect and auto-reconnect logic   4m 26s ›`).
 */
@Composable
fun ShimmerFocusText(
    text: String,
    modifier: Modifier = Modifier,
    fontSize: TextUnit = 13.5.sp,
    fontWeight: FontWeight = FontWeight.Normal,
    maxLines: Int = 2,
    overflow: TextOverflow = TextOverflow.Ellipsis,
    durationMillis: Int = 1850
) {
    val cs = MaterialTheme.colorScheme
    val isDark = cs.background.luminance() < 0.5f
    val baseColor = if (isDark) Color(0xFF7B8291) else Color(0xFF6B7280)
    val midColor = if (isDark) Color(0xFFB5BCC9) else Color(0xFF374151)
    val peakColor = if (isDark) Color(0xFFF7F9FC) else Color(0xFF0F172A)

    val transition = rememberInfiniteTransition(label = "agy_text_shimmer")
    val progress by transition.animateFloat(
        initialValue = -0.45f,
        targetValue = 1.45f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = durationMillis, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "agy_text_shimmer_x"
    )

    val estimatedWidthPx = (text.length.coerceIn(14, 72) * fontSize.value * 1.65f).coerceAtLeast(220f)
    val bandPx = (estimatedWidthPx * 0.34f).coerceIn(110f, 260f)
    val centerPx = progress * estimatedWidthPx

    val brush = Brush.linearGradient(
        colors = listOf(baseColor, midColor, peakColor, midColor, baseColor),
        start = Offset(centerPx - bandPx, 0f),
        end = Offset(centerPx + bandPx, 0f)
    )

    Text(
        text = text,
        style = TextStyle(
            brush = brush,
            fontSize = fontSize,
            lineHeight = (fontSize.value + 5.5f).sp,
            fontWeight = fontWeight
        ),
        maxLines = maxLines,
        overflow = overflow,
        modifier = modifier
    )
}

fun formatLiveElapsed(startedAtMs: Long, nowMs: Long): String {
    if (startedAtMs <= 0L) return ""
    val sec = ((nowMs - startedAtMs) / 1000L).coerceAtLeast(0L)
    return when {
        sec < 60L -> "${sec}s"
        sec < 3600L -> "${sec / 60L}m ${sec % 60L}s"
        else -> "${sec / 3600L}h ${(sec % 3600L) / 60L}m"
    }
}
