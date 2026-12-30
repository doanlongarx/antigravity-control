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
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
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
 * active step indicator. Reads animation state strictly inside the Draw phase (ZERO recompositions!).
 */
@Composable
fun FourDotPulseGlyph(
    color: Color,
    size: Dp = 15.dp,
    modifier: Modifier = Modifier
) {
    val transition = rememberInfiniteTransition(label = "agy_4dot")
    val phaseState = transition.animateFloat(
        initialValue = 0f,
        targetValue = (2f * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "agy_4dot_phase"
    )

    Canvas(modifier = modifier.size(size)) {
        val phase = phaseState.value
        val w = this.size.width
        val h = this.size.height
        val r = (minOf(w, h) * 0.145f).coerceAtLeast(1.4f)
        val lo = 0.30f
        val hi = 0.70f

        val w0 = ((sin(phase.toDouble()) + 1.0) * 0.5).toFloat()
        val w1 = ((sin(phase - PI * 0.5) + 1.0) * 0.5).toFloat()
        val w2 = ((sin(phase - PI) + 1.0) * 0.5).toFloat()
        val w3 = ((sin(phase - PI * 1.5) + 1.0) * 0.5).toFloat()

        drawCircle(color = color.copy(alpha = 0.28f + 0.72f * w0), radius = r, center = Offset(w * lo, h * lo))
        drawCircle(color = color.copy(alpha = 0.28f + 0.72f * w1), radius = r, center = Offset(w * hi, h * lo))
        drawCircle(color = color.copy(alpha = 0.28f + 0.72f * w2), radius = r, center = Offset(w * hi, h * hi))
        drawCircle(color = color.copy(alpha = 0.28f + 0.72f * w3), radius = r, center = Offset(w * lo, h * hi))
    }
}

/**
 * Lightweight GPU-accelerated live loading text shimmer/breathing indicator matching
 * Google Antigravity Desktop.
 *
 * Uses a single RenderNode `graphicsLayer { alpha = ... }` property update (ZERO offscreen FBO
 * textures, ZERO BlendMode.SrcAtop passes, ZERO recompositions per frame) so 120Hz displays
 * stay buttery smooth with minimal RenderThread & battery overhead.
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
    val brightColor = if (isDark) Color(0xFFE5EAF2) else Color(0xFF1F2937)

    val transition = rememberInfiniteTransition(label = "agy_text_shimmer")
    val phaseState = transition.animateFloat(
        initialValue = 0f,
        targetValue = (2f * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = durationMillis, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "agy_text_shimmer_phase"
    )

    Text(
        text = text,
        style = TextStyle(
            color = brightColor,
            fontSize = fontSize,
            lineHeight = (fontSize.value + 5.5f).sp,
            fontWeight = fontWeight
        ),
        maxLines = maxLines,
        overflow = overflow,
        modifier = modifier.graphicsLayer {
            val wave = ((sin(phaseState.value.toDouble()) + 1.0) * 0.5).toFloat()
            alpha = 0.54f + 0.46f * wave
        }
    )
}

/**
 * Exact 1:1 tiny circular progress pie glyph (`◔`) from Antigravity Zin (`Worked for 14m › ◔ 4/5 steps`).
 */
@Composable
fun StepProgressPieGlyph(
    done: Int,
    total: Int,
    color: Color,
    size: Dp = 13.dp,
    modifier: Modifier = Modifier
) {
    val fraction = if (total > 0) (done.toFloat() / total.toFloat()).coerceIn(0f, 1f) else 0f
    Canvas(modifier = modifier.size(size)) {
        val strokeW = this.size.minDimension * 0.13f
        val inset = strokeW * 0.6f
        val arcSize = Size(this.size.width - inset * 2f, this.size.height - inset * 2f)
        drawArc(
            color = color.copy(alpha = 0.45f),
            startAngle = 0f,
            sweepAngle = 360f,
            useCenter = false,
            topLeft = Offset(inset, inset),
            size = arcSize,
            style = Stroke(width = strokeW)
        )
        if (fraction > 0f) {
            drawArc(
                color = color.copy(alpha = 0.85f),
                startAngle = -90f,
                sweepAngle = 360f * fraction,
                useCenter = true,
                topLeft = Offset(inset + strokeW * 0.6f, inset + strokeW * 0.6f),
                size = Size(arcSize.width - strokeW * 1.2f, arcSize.height - strokeW * 1.2f)
            )
        }
    }
}

fun formatWorkedDuration(durationMs: Long): String {
    if (durationMs <= 0L) return ""
    val sec = (durationMs / 1000L).coerceAtLeast(1L)
    return when {
        sec < 60L -> "Worked for ${sec}s"
        sec < 3600L -> "Worked for ${sec / 60L}m"
        else -> "Worked for ${sec / 3600L}h ${(sec % 3600L) / 60L}m"
    }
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
