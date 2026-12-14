package se.napisz.metronomevisions

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

@Composable
internal fun MetronomeRing(beatCount: Int, playedBeat: BeatFrame?) {
    val colors = MaterialTheme.colorScheme
    val pulse = remember { Animatable(0f) }
    val description = stringResource(R.string.metronome_visualization)
    val beatDescription = playedBeat?.let { stringResource(R.string.visualization_beat, it.index + 1, beatCount) }

    LaunchedEffect(playedBeat?.primaryFrame) {
        pulse.snapTo(0f)
        if (playedBeat?.beat == Beat.ACCENT) {
            pulse.animateTo(1f, tween(durationMillis = 30, easing = FastOutSlowInEasing))
            pulse.animateTo(0f, tween(durationMillis = 90, easing = FastOutSlowInEasing))
        }
    }

    Box(
        modifier = Modifier
            .widthIn(max = 300.dp)
            .fillMaxWidth()
            .aspectRatio(1f)
            .semantics {
                contentDescription = description
                if (beatDescription != null) stateDescription = beatDescription
            },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            drawCircle(colors.surface, radius = size.minDimension * 0.16f)
            val thickness = size.minDimension * 0.18f
            val diameter = size.minDimension * 0.63f
            val topLeft = center - Offset(diameter / 2, diameter / 2)
            val arcSize = Size(diameter, diameter)
            val sectorAngle = 360f / beatCount
            val gap = if (beatCount == 1) 0f else 4f
            val stroke = Stroke(width = thickness)
            val highlight = when (playedBeat?.beat) {
                Beat.ACCENT -> colors.tertiary
                Beat.REST -> colors.onSurfaceVariant
                else -> colors.primary
            }

            val overlayCount = playedBeat?.overlayBeatsPerBar ?: 0
            if (overlayCount > 0) {
                val innerSize = size.minDimension * 0.38f
                val innerAngle = 360f / overlayCount
                val innerHighlight = when (playedBeat?.overlayBeat) {
                    Beat.ACCENT -> colors.tertiary
                    Beat.REST -> colors.onSurfaceVariant
                    else -> colors.onSurface
                }
                repeat(overlayCount) { index ->
                    drawArc(
                        color = if (index == playedBeat?.overlayIndex) innerHighlight else colors.secondary,
                        startAngle = -90f + (index - 0.5f) * innerAngle + 1f,
                        sweepAngle = innerAngle - 2f,
                        useCenter = false,
                        topLeft = center - Offset(innerSize / 2f, innerSize / 2f),
                        size = Size(innerSize, innerSize),
                        style = Stroke(size.minDimension * 0.046f),
                    )
                }
            }

            val intensity = pulse.value
            val ringScale = 1f + 0.13f * intensity
            if (intensity > 0f) {
                drawAccentRays(colors.tertiary, (diameter + thickness) * ringScale / 2f, intensity)
            }

            scale(ringScale) {
                repeat(beatCount) { index ->
                    drawArc(
                        color = if (index == playedBeat?.index) highlight else colors.secondary,
                        startAngle = -90f + (index - 0.5f) * sectorAngle + gap / 2,
                        sweepAngle = sectorAngle - gap,
                        useCenter = false,
                        topLeft = topLeft,
                        size = arcSize,
                        style = stroke,
                    )
                }
            }
        }
        Text(
            text = playedBeat?.let { (it.index + 1).toString() } ?: "–",
            modifier = Modifier.clearAndSetSemantics {},
            style = MaterialTheme.typography.displaySmall,
            color = colors.onSurface,
            fontWeight = FontWeight.Bold,
        )
    }
}

private fun DrawScope.drawAccentRays(color: Color, ringRadius: Float, intensity: Float) {
    val unit = size.minDimension
    val rayBase = ringRadius - unit * 0.025f
    val rayLength = unit * (0.045f + 0.032f * intensity)
    val rayTip = ringRadius + rayLength
    val gradient = Brush.radialGradient(
        ringRadius / rayTip to color,
        1f to color.copy(alpha = 0f),
        center = center,
        radius = rayTip,
    )
    val rays = Path().apply {
        repeat(24) { index ->
            val angle = 2 * PI * index / 24
            val direction = Offset(cos(angle).toFloat(), sin(angle).toFloat())
            val isLongRay = index % 2 == 0
            val halfWidth = unit * if (isLongRay) 0.016f else 0.01f
            val tangent = Offset(-direction.y, direction.x) * halfWidth
            val base = center + direction * rayBase
            val tip = center + direction * (ringRadius + rayLength * if (isLongRay) 1f else 0.65f)
            moveTo(base.x - tangent.x, base.y - tangent.y)
            lineTo(tip.x, tip.y)
            lineTo(base.x + tangent.x, base.y + tangent.y)
            close()
        }
    }
    drawPath(rays, brush = gradient, alpha = intensity)
}

