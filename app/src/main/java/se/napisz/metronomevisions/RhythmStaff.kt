package se.napisz.metronomevisions

import androidx.annotation.StringRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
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
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

@Composable
internal fun RhythmStaff(
    setup: MetronomeSetup,
    userSoundAvailable: Boolean,
    onBeatClick: (Int) -> Unit,
    onPolyrhythmChange: (Polyrhythm?) -> Unit,
    onSwingChange: (Swing) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val overlay = setup.activePolyrhythm
    val ratios = PolyrhythmRatio.entries.filter { it.fits(setup.rhythm.size) }
    var menuOpen by remember { mutableStateOf(false) }
    var soundMenuOpen by remember { mutableStateOf(false) }
    var selectingSwing by remember { mutableStateOf(false) }
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = colors.surface),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) {
                RhythmSymbols(setup.rhythm, setup.noteValue, R.string.rhythm_beat_position, onBeatClick)
            }
            Box {
                val description = stringResource(R.string.rhythm_options)
                IconButton(onClick = {
                    selectingSwing = false
                    menuOpen = true
                }, modifier = Modifier.semantics {
                    contentDescription = description
                }) {
                    Canvas(Modifier.size(24.dp)) {
                        for (dot in -1..1) {
                            drawCircle(colors.onSurface, size.width * 0.075f, center + Offset(dot * size.width / 4f, 0f))
                        }
                    }
                }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    if (selectingSwing) {
                        SwingOptions(setup.swing) {
                            onSwingChange(it)
                            menuOpen = false
                        }
                        return@DropdownMenu
                    }
                    DropdownMenuItem(
                        text = {
                            val swingPercent = if (setup.swing == Swing.TRIPLET) {
                                stringResource(R.string.swing_triplet_percent)
                            } else {
                                setup.swing.percent
                            }
                            Text(if (setup.canSwing) stringResource(R.string.swing_menu, swingPercent)
                                else stringResource(R.string.swing_requires_eighths))
                        },
                        enabled = setup.canSwing,
                        onClick = { selectingSwing = true },
                    )
                    HorizontalDivider()
                    DropdownMenuItem(
                        text = {
                            Text(stringResource(if (overlay == null) R.string.polyrhythm_enable else R.string.polyrhythm_disable))
                        },
                        enabled = overlay != null || ratios.isNotEmpty(),
                        onClick = {
                            menuOpen = false
                            onPolyrhythmChange(if (overlay == null) Polyrhythm(ratios.first()) else null)
                        },
                    )
                    if (ratios.isEmpty()) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.polyrhythm_unavailable)) },
                            enabled = false,
                            onClick = {},
                        )
                    }
                    if (overlay != null) {
                        for (ratio in ratios) {
                            DropdownMenuItem(
                                text = { Text(ratio.label) },
                                modifier = Modifier.semantics { selected = ratio == overlay.ratio },
                                onClick = {
                                    menuOpen = false
                                    onPolyrhythmChange(overlay.withRatio(ratio))
                                },
                            )
                        }
                    }
                }
            }
        }
        if (overlay != null) {
            HorizontalDivider()
            Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.polyrhythm_ratio, overlay.ratio.label), Modifier.weight(1f))
                    Box {
                        TextButton(onClick = { soundMenuOpen = true }) {
                            Text(stringResource(overlay.sound.labelId))
                        }
                        DropdownMenu(expanded = soundMenuOpen, onDismissRequest = { soundMenuOpen = false }) {
                            for (sound in ClickSound.entries.filter { it != ClickSound.USER || userSoundAvailable }) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(sound.labelId)) },
                                    onClick = {
                                        soundMenuOpen = false
                                        onPolyrhythmChange(overlay.copy(sound = sound))
                                    },
                                )
                            }
                        }
                    }
                }
                RhythmSymbols(overlay.rhythm, setup.noteValue, R.string.polyrhythm_beat_position) { position ->
                    val beats = overlay.rhythm.toMutableList()
                    beats[position] = beats[position].next()
                    onPolyrhythmChange(overlay.copy(rhythm = beats))
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val volumeLabel = stringResource(R.string.polyrhythm_volume)
                    Text(volumeLabel, modifier = Modifier.padding(end = 12.dp))
                    Slider(
                        value = overlay.volume.toFloat(),
                        onValueChange = { onPolyrhythmChange(overlay.copy(volume = it.roundToInt())) },
                        valueRange = 0f..100f,
                        modifier = Modifier.weight(1f).semantics { contentDescription = volumeLabel },
                    )
                }
            }
        }
    }
}

@Composable
private fun SwingOptions(current: Swing, onSelect: (Swing) -> Unit) {
    for (swing in Swing.entries) {
        val label = when (swing) {
            Swing.STRAIGHT -> R.string.swing_straight
            Swing.LIGHT -> R.string.swing_light
            Swing.TRIPLET -> R.string.swing_triplet
            Swing.SHUFFLE -> R.string.swing_shuffle
        }
        DropdownMenuItem(
            text = { Text(stringResource(label)) },
            leadingIcon = { RadioButton(selected = swing == current, onClick = null) },
            modifier = Modifier.semantics { selected = swing == current },
            onClick = { onSelect(swing) },
        )
    }
}

@Composable
private fun RhythmSymbols(beats: List<Beat>, noteValue: NoteValue, @StringRes label: Int, onBeatClick: (Int) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val changeLabel = stringResource(R.string.rhythm_change_beat)
    FlowRow(
        modifier = Modifier.fillMaxWidth().padding(12.dp),
        horizontalArrangement = Arrangement.Center,
    ) {
        beats.forEachIndexed { index, beat ->
            val positionLabel = stringResource(label, index + 1)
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
