package com.antigravity.control.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.antigravity.control.data.model.LogoStyle

@Composable
fun AntigravityLogoMark(
    style: LogoStyle = LogoStyle.FULL_COLOR,
    size: Dp = 28.dp,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height

        val path = Path().apply {
            moveTo(w * 0.50f, h * 0.12f)
            lineTo(w * 0.88f, h * 0.86f)
            quadraticTo(w * 0.89f, h * 0.91f, w * 0.82f, h * 0.89f)
            lineTo(w * 0.59f, h * 0.74f)
            quadraticTo(w * 0.50f, h * 0.68f, w * 0.41f, h * 0.74f)
            lineTo(w * 0.18f, h * 0.89f)
            quadraticTo(w * 0.11f, h * 0.91f, w * 0.12f, h * 0.86f)
            close()
        }

        val brush = when (style) {
            LogoStyle.FULL_COLOR -> Brush.linearGradient(
                colors = listOf(
                    Color(0xFF4285F4),
                    Color(0xFF34A853),
                    Color(0xFFFBBC05),
                    Color(0xFFEA4335)
                ),
                start = Offset(0f, h),
                end = Offset(w, 0f)
            )
            LogoStyle.ZENITH -> Brush.linearGradient(
                colors = listOf(Color(0xFF60A5FA), Color(0xFFA78BFA), Color(0xFFE0E7FF)),
                start = Offset(0f, h),
                end = Offset(w, 0f)
            )
            LogoStyle.GRAPHITE -> Brush.linearGradient(
                colors = listOf(Color(0xFF9CA3AF), Color(0xFFF3F4F6)),
                start = Offset(0f, h),
                end = Offset(w, 0f)
            )
        }

        drawPath(path = path, brush = brush)
    }
}
