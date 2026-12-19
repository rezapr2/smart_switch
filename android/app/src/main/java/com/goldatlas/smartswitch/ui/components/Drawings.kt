package com.goldatlas.smartswitch.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import com.goldatlas.smartswitch.ui.theme.Palette
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/** A table lamp, glowing when [on]. */
@Composable
fun LampIllustration(on: Boolean, modifier: Modifier = Modifier) {
    val glow by animateFloatAsState(if (on) 1f else 0f, tween(600), label = "glow")
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val cx = w / 2
        val shadeTop = h * 0.04f
        val shadeBottom = h * 0.40f
        val topHalf = h * 0.25f
        val bottomHalf = h * 0.36f

        // Light: a halo and a cone falling from the shade.
        if (glow > 0f) {
            drawCircle(
                Brush.radialGradient(
                    listOf(Color(0xFFFFD58A).copy(alpha = 0.55f * glow), Color(0xFFFFD58A).copy(alpha = 0f)),
                    center = Offset(cx, shadeBottom * 0.8f),
                    radius = h * 0.62f,
                ),
                radius = h * 0.62f,
                center = Offset(cx, shadeBottom * 0.8f),
            )
            val cone = Path().apply {
                moveTo(cx - bottomHalf * 0.92f, shadeBottom)
                lineTo(cx + bottomHalf * 0.92f, shadeBottom)
                lineTo(cx + bottomHalf * 1.45f, h * 0.98f)
                lineTo(cx - bottomHalf * 1.45f, h * 0.98f)
                close()
            }
            drawPath(
                cone,
                Brush.verticalGradient(
                    listOf(Color(0xFFFFE2A6).copy(alpha = 0.55f * glow), Color(0xFFFFE2A6).copy(alpha = 0f)),
                    startY = shadeBottom, endY = h,
                ),
            )
        }

        // Stand: a thin stem flaring into a tulip base.
        val stemColor = Color(0xFF1C1C1C)
        drawRoundRect(
            stemColor,
            topLeft = Offset(cx - w * 0.012f, shadeBottom - h * 0.02f),
            size = Size(w * 0.024f, h * 0.42f),
            cornerRadius = CornerRadius(w * 0.012f),
        )
        val base = Path().apply {
            val top = h * 0.66f
            val bottom = h * 0.96f
            moveTo(cx - w * 0.014f, top)
            cubicTo(cx - w * 0.02f, h * 0.84f, cx - w * 0.17f, h * 0.88f, cx - w * 0.19f, bottom)
            lineTo(cx + w * 0.19f, bottom)
            cubicTo(cx + w * 0.17f, h * 0.88f, cx + w * 0.02f, h * 0.84f, cx + w * 0.014f, top)
            close()
        }
        drawPath(base, Brush.verticalGradient(listOf(Color(0xFF2A2A2A), Color(0xFF0E0E0E))))
        drawOval(
            Color.Black.copy(alpha = 0.10f),
            topLeft = Offset(cx - w * 0.26f, h * 0.955f),
            size = Size(w * 0.52f, h * 0.04f),
        )

        // Shade.
        val shade = Path().apply {
            moveTo(cx - topHalf, shadeTop)
            lineTo(cx + topHalf, shadeTop)
            lineTo(cx + bottomHalf, shadeBottom)
            lineTo(cx - bottomHalf, shadeBottom)
            close()
        }
        val offColor = Color(0xFFEDE4CF)
        val onColor = Color(0xFFFFF1D2)
        drawPath(
            shade,
            Brush.horizontalGradient(
                listOf(
                    lerp(Color(0xFFD9CDB2), Color(0xFFFFE3A8), glow),
                    lerp(offColor, onColor, glow),
                    lerp(Color(0xFFE4D9BF), Color(0xFFFFE7B5), glow),
                ),
                startX = cx - bottomHalf, endX = cx + bottomHalf,
            ),
        )
        val rim = w * 0.012f
        drawLine(stemColor, Offset(cx - topHalf, shadeTop), Offset(cx + topHalf, shadeTop), rim, StrokeCap.Round)
        drawLine(stemColor, Offset(cx - bottomHalf, shadeBottom), Offset(cx + bottomHalf, shadeBottom), rim * 1.4f, StrokeCap.Round)
    }
}

private const val ARC_START = 160f
private const val ARC_SWEEP = 220f

/**
 * A dial over an arc open at the bottom, like the temperature dial of the design. [value] is from 0 to 1; drag or
 * tap the arc to change it.
 */
@Composable
fun ArcDial(value: Float, onValueChange: (Float) -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, content: @Composable BoxScope.() -> Unit = {}) {
    val onChange by rememberUpdatedState(onValueChange)
    val shown by animateFloatAsState(value, tween(150), label = "dial")
    Box(modifier) {
        fun pick(position: Offset, width: Float, height: Float) {
            val center = Offset(width / 2, height * 0.58f)
            var angle = Math.toDegrees(atan2((position.y - center.y).toDouble(), (position.x - center.x).toDouble())).toFloat()
            if (angle < 0) angle += 360f
            var relative = (angle - ARC_START + 360f) % 360f
            if (relative > ARC_SWEEP) relative = if (relative > ARC_SWEEP + (360f - ARC_SWEEP) / 2) 0f else ARC_SWEEP
            onChange(relative / ARC_SWEEP)
        }
        Canvas(
            Modifier
                .fillMaxSize()
                .then(
                    if (!enabled) Modifier else Modifier
                        .pointerInput(Unit) { detectTapGestures { pick(it, size.width.toFloat(), size.height.toFloat()) } }
                        .pointerInput(Unit) {
                            detectDragGestures { pointer, _ -> pick(pointer.position, size.width.toFloat(), size.height.toFloat()) }
                        },
                ),
        ) {
            val stroke = 14.dp.toPx()
            val radius = minOf(size.width / 2, size.height * 0.58f) - stroke * 1.2f
            val center = Offset(size.width / 2, size.height * 0.58f)
            val topLeft = Offset(center.x - radius, center.y - radius)
            val arcSize = Size(radius * 2, radius * 2)
            drawArc(Palette.Track, ARC_START, ARC_SWEEP, false, topLeft, arcSize, style = Stroke(stroke, cap = StrokeCap.Round))
            if (shown > 0.001f) {
                drawArc(
                    if (enabled) Palette.Orange else Palette.InkSoft,
                    ARC_START, ARC_SWEEP * shown, false, topLeft, arcSize,
                    style = Stroke(stroke, cap = StrokeCap.Round),
                )
            }
            val angle = Math.toRadians((ARC_START + ARC_SWEEP * shown).toDouble())
            val knob = Offset(center.x + radius * cos(angle).toFloat(), center.y + radius * sin(angle).toFloat())
            drawCircle(Color.Black.copy(alpha = 0.10f), stroke * 1.05f, knob + Offset(0f, 2.dp.toPx()))
            drawCircle(Color.White, stroke * 1.0f, knob)
            drawCircle(if (enabled) Palette.Orange else Palette.InkSoft, stroke * 0.5f, knob)
        }
        Box(Modifier.fillMaxSize()) { content() }
    }
}

/** The glowing orange cloud of the voice screen, swelling with [level] (0 to 1). */
@Composable
fun VoiceGlow(level: Float, active: Boolean, modifier: Modifier = Modifier) {
    val transition = rememberInfiniteTransition(label = "voice")
    val breath by transition.animateFloat(
        0f, 1f, infiniteRepeatable(tween(2400, easing = LinearEasing), RepeatMode.Reverse), label = "breath",
    )
    val phase by transition.animateFloat(
        0f, (2 * PI).toFloat(), infiniteRepeatable(tween(1400, easing = LinearEasing)), label = "phase",
    )
    val shownLevel by animateFloatAsState(if (active) level else 0f, tween(120), label = "level")
    val strength by animateFloatAsState(if (active) 1f else 0.55f, tween(500), label = "strength")
    Canvas(modifier) {
        val center = Offset(size.width / 2, size.height / 2)
        val base = size.minDimension * 0.5f
        val outer = base * (0.88f + 0.06f * breath + 0.12f * shownLevel)
        drawCircle(
            Brush.radialGradient(
                0f to Palette.Orange.copy(alpha = 0.95f * strength),
                0.45f to Color(0xFFF36A2C).copy(alpha = 0.75f * strength),
                0.75f to Palette.OrangeLight.copy(alpha = 0.35f * strength),
                1f to Palette.OrangeLight.copy(alpha = 0f),
                center = center, radius = outer,
            ),
            radius = outer, center = center,
        )
        // The glass disc.
        val disc = base * 0.46f
        drawCircle(
            Brush.radialGradient(
                listOf(Color.White.copy(alpha = 0.10f), Color.White.copy(alpha = 0.22f)),
                center = center, radius = disc,
            ),
            radius = disc, center = center,
        )
        drawCircle(Color.White.copy(alpha = 0.35f), disc, center, style = Stroke(1.dp.toPx()))

        // Waveform bars.
        val bars = 7
        val gap = disc * 0.14f
        val barWidth = 3.dp.toPx()
        for (i in 0 until bars) {
            val x = center.x + (i - (bars - 1) / 2f) * gap
            val shape = 1f - kotlin.math.abs(i - (bars - 1) / 2f) / bars
            val wave = 0.5f + 0.5f * sin(phase + i * 0.9f)
            val height = disc * (0.18f + shape * (0.25f + 0.55f * shownLevel * wave))
            drawLine(
                Color.White.copy(alpha = 0.9f),
                Offset(x, center.y - height / 2), Offset(x, center.y + height / 2),
                barWidth, StrokeCap.Round,
            )
        }
    }
}
