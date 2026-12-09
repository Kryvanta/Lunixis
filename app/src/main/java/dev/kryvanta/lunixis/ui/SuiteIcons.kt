// Lunixis. SPDX-License-Identifier: AGPL-3.0-or-later
package dev.kryvanta.lunixis.ui

import dev.kryvanta.lunixis.*

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

@Composable
fun SuiteBrandIcon(
    modifier: Modifier = Modifier,
    size: Dp = 24.dp,
) {
    Canvas(modifier = modifier.size(size)) {
        val gap = this.size.width * 0.10f
        val cell = (this.size.width - gap) / 2f
        val r = CornerRadius(cell * 0.28f, cell * 0.28f)
        drawRoundRect(
            color = SuiteColors.Accent,
            topLeft = Offset(0f, 0f),
            size = Size(cell, cell),
            cornerRadius = r,
        )
        drawRoundRect(
            color = Color(0xFFFFFFFF),
            topLeft = Offset(cell + gap, 0f),
            size = Size(cell, cell),
            cornerRadius = r,
        )
        drawRoundRect(
            color = Color(0x88FFFFFF),
            topLeft = Offset(0f, cell + gap),
            size = Size(cell, cell),
            cornerRadius = r,
        )
        drawRoundRect(
            color = Color(0xFFFFFFFF),
            topLeft = Offset(cell + gap, cell + gap),
            size = Size(cell, cell),
            cornerRadius = r,
        )
    }
}

@Composable
fun MonitorIcon(
    tint: Color,
    modifier: Modifier = Modifier,
    size: Dp = 20.dp,
) {
    Canvas(modifier = modifier.size(size)) {
        val stroke = 1.7.dp.toPx()
        val w = this.size.width
        val h = this.size.height
        val screenH = h * 0.62f
        drawRoundRect(
            color = tint,
            topLeft = Offset(w * 0.08f, h * 0.12f),
            size = Size(w * 0.84f, screenH),
            cornerRadius = CornerRadius(w * 0.12f, w * 0.12f),
            style = Stroke(width = stroke, join = StrokeJoin.Round),
        )
        drawLine(
            color = tint,
            start = Offset(w * 0.50f, h * 0.12f + screenH),
            end = Offset(w * 0.50f, h * 0.88f),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
        drawLine(
            color = tint,
            start = Offset(w * 0.28f, h * 0.88f),
            end = Offset(w * 0.72f, h * 0.88f),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
    }
}

@Composable
fun TerminalIcon(
    tint: Color,
    modifier: Modifier = Modifier,
    size: Dp = 20.dp,
) {
    Canvas(modifier = modifier.size(size)) {
        val stroke = 1.7.dp.toPx()
        val w = this.size.width
        val h = this.size.height
        drawRoundRect(
            color = tint,
            topLeft = Offset(w * 0.08f, h * 0.14f),
            size = Size(w * 0.84f, h * 0.72f),
            cornerRadius = CornerRadius(w * 0.14f, w * 0.14f),
            style = Stroke(width = stroke, join = StrokeJoin.Round),
        )
        val prompt = Path().apply {
            moveTo(w * 0.28f, h * 0.38f)
            lineTo(w * 0.44f, h * 0.50f)
            lineTo(w * 0.28f, h * 0.62f)
        }
        drawPath(
            prompt,
            color = tint,
            style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
        drawLine(
            color = tint,
            start = Offset(w * 0.52f, h * 0.62f),
            end = Offset(w * 0.72f, h * 0.62f),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
    }
}

@Composable
fun SettingsGearIcon(
    tint: Color,
    modifier: Modifier = Modifier,
    size: Dp = 16.dp,
) {
    Canvas(modifier = modifier.size(size)) {
        val stroke = 1.6.dp.toPx()
        val cx = this.size.width / 2f
        val cy = this.size.height / 2f
        val ringR = this.size.minDimension * 0.28f
        val innerR = this.size.minDimension * 0.34f
        val outerR = this.size.minDimension * 0.46f

        drawCircle(
            color = tint,
            radius = ringR,
            center = Offset(cx, cy),
            style = Stroke(width = stroke),
        )
        for (i in 0 until 8) {
            val angle = (i * PI / 4.0)
            val cosA = cos(angle).toFloat()
            val sinA = sin(angle).toFloat()
            drawLine(
                color = tint,
                start = Offset(cx + cosA * innerR, cy + sinA * innerR),
                end = Offset(cx + cosA * outerR, cy + sinA * outerR),
                strokeWidth = stroke * 1.15f,
                cap = StrokeCap.Round,
            )
        }
    }
}

@Composable
fun PlayArrowIcon(
    tint: Color,
    modifier: Modifier = Modifier,
    size: Dp = 12.dp,
) {
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val path = Path().apply {
            moveTo(w * 0.22f, h * 0.14f)
            lineTo(w * 0.86f, h * 0.50f)
            lineTo(w * 0.22f, h * 0.86f)
            close()
        }
        drawPath(path, color = tint)
    }
}

@Composable
fun ChevronRightIcon(
    tint: Color,
    modifier: Modifier = Modifier,
    size: Dp = 15.dp,
) {
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val path = Path().apply {
            moveTo(w * 0.36f, h * 0.22f)
            lineTo(w * 0.66f, h * 0.50f)
            lineTo(w * 0.36f, h * 0.78f)
        }
        drawPath(
            path,
            color = tint,
            style = Stroke(width = 1.75.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
    }
}

@Composable
fun CheckIcon(
    tint: Color,
    modifier: Modifier = Modifier,
    size: Dp = 12.dp,
) {
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val path = Path().apply {
            moveTo(w * 0.20f, h * 0.52f)
            lineTo(w * 0.42f, h * 0.74f)
            lineTo(w * 0.82f, h * 0.28f)
        }
        drawPath(
            path,
            color = tint,
            style = Stroke(width = 1.9.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
    }
}

@Composable
fun AlertIcon(
    tint: Color,
    modifier: Modifier = Modifier,
    size: Dp = 12.dp,
) {
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        drawLine(
            color = tint,
            start = Offset(w * 0.50f, h * 0.22f),
            end = Offset(w * 0.50f, h * 0.58f),
            strokeWidth = 1.9.dp.toPx(),
            cap = StrokeCap.Round,
        )
        drawCircle(
            color = tint,
            radius = 1.1.dp.toPx(),
            center = Offset(w * 0.50f, h * 0.77f),
        )
    }
}

@Composable
fun DownloadArrowIcon(
    tint: Color,
    modifier: Modifier = Modifier,
    size: Dp = 12.dp,
) {
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val stroke = 1.4.dp.toPx()
        drawLine(
            color = tint,
            start = Offset(w * 0.50f, h * 0.16f),
            end = Offset(w * 0.50f, h * 0.68f),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
        val head = Path().apply {
            moveTo(w * 0.28f, h * 0.48f)
            lineTo(w * 0.50f, h * 0.70f)
            lineTo(w * 0.72f, h * 0.48f)
        }
        drawPath(
            head,
            color = tint,
            style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
        drawLine(
            color = tint,
            start = Offset(w * 0.22f, h * 0.86f),
            end = Offset(w * 0.78f, h * 0.86f),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
    }
}

@Composable
fun RefreshIcon(
    tint: Color,
    modifier: Modifier = Modifier,
    size: Dp = 16.dp,
) {
    Canvas(modifier = modifier.size(size)) {
        val stroke = 1.6.dp.toPx()
        val pad = this.size.width * 0.16f
        val arcSize = Size(this.size.width - pad * 2f, this.size.height - pad * 2f)
        drawArc(
            color = tint,
            startAngle = -50f,
            sweepAngle = 290f,
            useCenter = false,
            topLeft = Offset(pad, pad),
            size = arcSize,
            style = Stroke(width = stroke, cap = StrokeCap.Round),
        )
        val tipX = this.size.width * 0.78f
        val tipY = this.size.height * 0.30f
        val arrow = Path().apply {
            moveTo(tipX - 3.dp.toPx(), tipY - 0.5.dp.toPx())
            lineTo(tipX, tipY)
            lineTo(tipX + 0.5.dp.toPx(), tipY - 3.dp.toPx())
        }
        drawPath(
            arrow,
            color = tint,
            style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
    }
}

@Composable
fun TrashIcon(
    tint: Color,
    modifier: Modifier = Modifier,
    size: Dp = 16.dp,
) {
    Canvas(modifier = modifier.size(size)) {
        val stroke = 1.6.dp.toPx()
        val w = this.size.width
        val h = this.size.height
        drawLine(
            color = tint,
            start = Offset(w * 0.20f, h * 0.26f),
            end = Offset(w * 0.80f, h * 0.26f),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
        drawLine(
            color = tint,
            start = Offset(w * 0.38f, h * 0.16f),
            end = Offset(w * 0.62f, h * 0.16f),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
        val body = Path().apply {
            moveTo(w * 0.28f, h * 0.30f)
            lineTo(w * 0.32f, h * 0.84f)
            lineTo(w * 0.68f, h * 0.84f)
            lineTo(w * 0.72f, h * 0.30f)
        }
        drawPath(
            body,
            color = tint,
            style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
    }
}

@Composable
fun SlidersIcon(
    tint: Color,
    modifier: Modifier = Modifier,
    size: Dp = 18.dp,
) {
    Canvas(modifier = modifier.size(size)) {
        val stroke = 1.7.dp.toPx()
        val w = this.size.width
        val h = this.size.height
        val ys = floatArrayOf(h * 0.25f, h * 0.50f, h * 0.75f)
        val kx = floatArrayOf(w * 0.62f, w * 0.34f, w * 0.68f)
        val r = h * 0.08f
        for (i in 0..2) {
            drawLine(
                color = tint,
                start = Offset(w * 0.14f, ys[i]),
                end = Offset(w * 0.86f, ys[i]),
                strokeWidth = stroke,
                cap = StrokeCap.Round,
            )
            drawCircle(
                color = tint,
                radius = r,
                center = Offset(kx[i], ys[i]),
            )
        }
    }
}

@Composable
fun DownloadCircleIcon(
    tint: Color,
    modifier: Modifier = Modifier,
    size: Dp = 20.dp,
) {
    Canvas(modifier = modifier.size(size)) {
        val stroke = 1.75.dp.toPx()
        val w = this.size.width
        val h = this.size.height
        val cx = w / 2f
        val cy = h / 2f
        drawCircle(
            color = tint,
            radius = minOf(w, h) * 0.375f,
            center = Offset(cx, cy),
            style = Stroke(width = stroke),
        )
        drawLine(
            color = tint,
            start = Offset(cx, h * 0.31f),
            end = Offset(cx, h * 0.65f),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
        val arrow = Path().apply {
            moveTo(w * 0.35f, h * 0.52f)
            lineTo(cx, h * 0.67f)
            lineTo(w * 0.65f, h * 0.52f)
        }
        drawPath(
            arrow,
            color = tint,
            style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
    }
}
