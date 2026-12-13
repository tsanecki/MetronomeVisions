package se.napisz.metronomevisions

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp

@Composable
internal fun RhythmStaff(beats: List<Beat>, noteValue: NoteValue, onBeatClick: (Int) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val changeLabel = stringResource(R.string.rhythm_change_beat)
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = colors.surface),
    ) {
        FlowRow(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            horizontalArrangement = Arrangement.Center,
        ) {
            beats.forEachIndexed { index, beat ->
                val positionLabel = stringResource(R.string.rhythm_beat_position, index + 1)
                val stateLabel = stringResource(
                    when (beat) {
                        Beat.ACCENT -> R.string.rhythm_accented
                        Beat.REGULAR -> R.string.rhythm_regular
                        Beat.REST -> R.string.rhythm_rest
                    },
                )
                val symbolColor = when (beat) {
                    Beat.ACCENT -> colors.tertiary
                    Beat.REGULAR -> colors.onSurface
                    Beat.REST -> colors.onSurfaceVariant
                }
                Canvas(
                    modifier = Modifier
                        .size(width = 48.dp, height = 60.dp)
                        .clickable(role = Role.Button, onClickLabel = changeLabel) { onBeatClick(index) }
                        .semantics {
                            contentDescription = positionLabel
                            stateDescription = stateLabel
                        },
                ) {
                    scale(size.width / 48, size.height / 60, pivot = Offset.Zero) {
                        val staffColor = colors.onSurface.copy(alpha = 0.30f)
                        repeat(5) { line ->
                            val y = 24f + 5 * line
                            drawLine(staffColor, Offset(0f, y), Offset(48f, y), strokeWidth = 0.8f)
                        }
                        if (index == beats.lastIndex) {
                            drawLine(staffColor, Offset(47f, 24f), Offset(47f, 44f), strokeWidth = 1.4f)
                        }

                        if (beat == Beat.REST) {
                            drawRest(noteValue, symbolColor)
                        } else {
                            drawNote(noteValue, symbolColor, colors.surface)
                            if (beat == Beat.ACCENT) {
                                val accent = Path().apply {
                                    moveTo(20f, 6f)
                                    lineTo(29f, 9.5f)
                                    lineTo(20f, 13f)
                                }
                                drawPath(accent, symbolColor, style = Stroke(1.7f, cap = StrokeCap.Round))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun TempoNoteGlyph(noteValue: NoteValue) {
    val colors = MaterialTheme.colorScheme
    Canvas(Modifier.size(32.dp)) {
        scale(size.width / 38f, size.height / 38f, pivot = Offset.Zero) {
            val top = if (noteValue == NoteValue.WHOLE) -20f else -9f
            translate(left = -4f, top = top) {
                drawNote(noteValue, colors.primary, colors.surface)
            }
        }
    }
}

private fun DrawScope.drawNote(noteValue: NoteValue, color: Color, background: Color) {
    if (noteValue == NoteValue.WHOLE) {
        drawOval(color, Offset(15f, 35f), Size(16f, 8f), style = Stroke(2.2f))
        return
    }
    val head = Offset(23f, 39f)
    val hollow = noteValue == NoteValue.HALF
    rotate(-20f, pivot = head) {
        val topLeft = head - Offset(5.5f, 3.6f)
        val headSize = Size(11f, 7.2f)
        drawOval(if (hollow) background else color, topLeft, headSize)
        if (hollow) drawOval(color, topLeft, headSize, style = Stroke(1.6f))
    }
    drawLine(color, Offset(28f, 16f), Offset(28f, 37f), strokeWidth = 1.5f)

    when (noteValue) {
        NoteValue.EIGHTH -> drawNoteFlag(color, 16f)
        NoteValue.SIXTEENTH -> {
            drawNoteFlag(color, 16f)
            drawNoteFlag(color, 22f)
        }
        else -> Unit
    }
}

private fun DrawScope.drawNoteFlag(color: Color, top: Float) {
    val flag = Path().apply {
        moveTo(27.5f, top)
        cubicTo(30f, top + 5f, 36f, top + 5f, 36f, top + 11f)
        quadraticTo(36f, top + 14f, 34f, top + 16f)
        cubicTo(36f, top + 10f, 31f, top + 8f, 28f, top + 7f)
        close()
    }
    drawPath(flag, color)
}

private fun DrawScope.drawRest(noteValue: NoteValue, color: Color) {
    when (noteValue) {
        NoteValue.WHOLE -> drawRect(color, Offset(18f, 24f), Size(12f, 5f))
        NoteValue.HALF -> drawRect(color, Offset(18f, 29f), Size(12f, 5f))
        NoteValue.QUARTER -> {
            val rest = Path().apply {
                moveTo(21f, 22f)
                lineTo(28f, 30f)
                lineTo(23f, 35f)
                lineTo(28f, 42f)
                cubicTo(23f, 39f, 20f, 43f, 25f, 47f)
            }
            drawPath(rest, color, style = Stroke(2.4f, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
        NoteValue.EIGHTH, NoteValue.SIXTEENTH -> {
            val doubleFlag = noteValue == NoteValue.SIXTEENTH
            val top = if (doubleFlag) 23f else 28f
            val bottom = if (doubleFlag) 48f else 44f
            val stemEnd = if (doubleFlag) 21f else 24f
            drawLine(color, Offset(31f, top), Offset(stemEnd, bottom), strokeWidth = 1.8f, cap = StrokeCap.Round)
            drawRestFlag(color, 31f, top)
            if (doubleFlag) drawRestFlag(color, 27.8f, top + 8f)
        }
    }
}

private fun DrawScope.drawRestFlag(color: Color, x: Float, y: Float) {
    val curl = Path().apply {
        moveTo(x, y)
        quadraticTo(x - 4f, y + 7f, x - 9f, y + 3f)
    }
    drawPath(curl, color, style = Stroke(1.6f, cap = StrokeCap.Round))
    drawCircle(color, radius = 2.8f, center = Offset(x - 9f, y + 2f))
}
