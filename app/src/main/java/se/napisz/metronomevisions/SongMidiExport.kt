package se.napisz.metronomevisions

import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import kotlin.math.roundToInt
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal object SongMidiExport {
    private const val TICKS_PER_QUARTER = 480
    private const val MAX_TRACK_BYTES = 0xffff_ffffL
    private const val TRACK_SIZE_OFFSET = 18L
    private const val MAX_DELTA = 0x0fff_ffff
    private const val PERCUSSION_CHANNEL = 9
    private const val CLICK_NOTE = 33
    private const val ACCENT_NOTE = 34
    private const val OVERLAY_CLICK_NOTE = 77
    private const val OVERLAY_ACCENT_NOTE = 76

    fun fileName(project: MetronomeProject, song: MetronomeSong): String =
        songExportFileName(project, song, "mid")

    suspend fun write(song: MetronomeSong, file: File) {
        val setups = song.sections.map { it.setup }.ifEmpty { listOf(song.setup) }
        // 480 PPQ divides the existing subdivisions, but seven needs another factor.
        val tickScale = if (setups.any { it.activePolyrhythm?.ratio?.extra == 7 }) 7 else 1
        val ticksPerQuarter = TICKS_PER_QUARTER * tickScale
        val sections = song.sections.map { Segment(it.name, it.setup, it.repeats.toLong(), ticksPerQuarter) }
            .ifEmpty { listOf(Segment(null, song.setup, DEFAULT_SONG_EXPORT_BARS, ticksPerQuarter)) }
        val minimumNoteBytes = sections.sumOf { it.pulses.sumOf { group -> group.value.size } * it.bars * 8 }
        if (minimumNoteBytes > MAX_TRACK_BYTES) throw IOException("Song is too long for a MIDI file")

        DataOutputStream(file.outputStream().buffered()).use { output ->
            output.writeBytes("MThd")
            output.writeInt(6)
            output.writeShort(0) // Format 0: a single track containing both music and metadata.
            output.writeShort(1)
            output.writeShort(ticksPerQuarter)
            output.writeBytes("MTrk")
            output.writeInt(0) // Fill in the track size after writing its events.

            val track = MidiTrack(output)
            track.meta(0, 0x03, song.name.encodeToByteArray())

            var barTick = 0L
            var previousTempo = 0
            var previousMeter: Pair<Int, Int>? = null
            val coroutine = currentCoroutineContext()
            for (section in sections) {
                coroutine.ensureActive()
                val setup = section.setup
                val denominator = setup.noteValue.denominator
                val numerator = setup.rhythm.size
                val beatTicks = section.beatTicks
                val barTicks = beatTicks * numerator
                val tempo = (60_000_000.0 * setup.tempoNote.denominator / (setup.bpm * 4)).roundToInt()
                if (tempo != previousTempo) {
                    track.meta(barTick, 0x51, byteArrayOf(
                        (tempo ushr 16).toByte(),
                        (tempo ushr 8).toByte(),
                        tempo.toByte(),
                    ))
                    previousTempo = tempo
                }
                val meter = numerator to denominator
                if (meter != previousMeter) {
                    track.meta(barTick, 0x58, byteArrayOf(
                        numerator.toByte(),
                        Integer.numberOfTrailingZeros(denominator).toByte(),
                        (96 / denominator).toByte(),
                        8,
                    ))
                    previousMeter = meter
                }
                section.name?.let { track.meta(barTick, 0x06, it.encodeToByteArray()) }

                if (section.pulses.isNotEmpty()) {
                    for (bar in 0 until section.bars) {
                        coroutine.ensureActive()
                        val start = barTick + bar * barTicks
                        for ((index, group) in section.pulses.withIndex()) {
                            val (offset, notes) = group
                            val next = section.pulses.getOrNull(index + 1)?.key ?: barTicks
                            val duration = minOf(beatTicks / 2, 24 * tickScale, next - offset)
                            track.clicks(start + offset, duration, notes)
                        }
                    }
                }
                barTick += section.bars * barTicks
            }
            track.meta(barTick, 0x2f, byteArrayOf())
        }

        val trackBytes = file.length() - (TRACK_SIZE_OFFSET + Int.SIZE_BYTES)
        if (trackBytes > MAX_TRACK_BYTES) throw IOException("Song is too long for a MIDI file")
        RandomAccessFile(file, "rw").use { output ->
            output.seek(TRACK_SIZE_OFFSET)
            output.writeInt(trackBytes.toInt())
        }
    }

    private data class Note(val key: Int, val velocity: Int)

    private class Segment(val name: String?, val setup: MetronomeSetup, val bars: Long, ticksPerQuarter: Int) {
        val beatTicks = 4 * ticksPerQuarter / setup.noteValue.denominator
        val pulses = buildList {
            if (setup.sound != ClickSound.SILENCE) {
                val swing = setup.activeSwing
                for ((index, beat) in setup.rhythm.withIndex()) {
                    if (beat != Beat.REST) {
                        val note = if (beat == Beat.ACCENT) Note(ACCENT_NOTE, 115) else Note(CLICK_NOTE, 88)
                        val tick = index * beatTicks + (swing.delayAt(index) * beatTicks).roundToInt()
                        add(tick to note)
                    }
                }
            }
            val overlay = setup.activePolyrhythm
            if (overlay != null && overlay.sound != ClickSound.SILENCE && overlay.volume > 0) {
                val ratio = overlay.ratio
                for (index in 0 until ratio.pulsesPerBar(setup.rhythm.size)) {
                    val beat = overlay.beatAt(index)
                    if (beat != Beat.REST) {
                        val key = if (beat == Beat.ACCENT) OVERLAY_ACCENT_NOTE else OVERLAY_CLICK_NOTE
                        val velocity = ((if (beat == Beat.ACCENT) 115 else 88) * overlay.volume / 100).coerceAtLeast(1)
                        add(index * ratio.main * beatTicks / ratio.extra to Note(key, velocity))
                    }
                }
            }
        }.groupBy({ it.first }, { it.second }).toSortedMap().entries.toList()
    }

    private class MidiTrack(private val output: DataOutputStream) {
        private var previousTick = 0L

        fun meta(tick: Long, type: Int, data: ByteArray) {
            writeDelta(tick)
            output.writeByte(0xff)
            output.writeByte(type)
            writeVariableLength(data.size)
            output.write(data)
        }

        fun clicks(tick: Long, duration: Int, notes: List<Note>) {
            for (note in notes) {
                writeDelta(tick)
                output.writeByte(0x90 or PERCUSSION_CHANNEL)
                output.writeByte(note.key)
                output.writeByte(note.velocity)
            }
            for (note in notes) {
                writeDelta(tick + duration)
                output.writeByte(0x80 or PERCUSSION_CHANNEL)
                output.writeByte(note.key)
                output.writeByte(0)
            }
        }

        private fun writeDelta(tick: Long) {
            var delta = tick - previousTick
            while (delta > MAX_DELTA) {
                // Extend silence beyond one MIDI delta using an empty text event.
                writeVariableLength(MAX_DELTA)
                output.writeByte(0xff)
                output.writeByte(0x01)
                output.writeByte(0)
                delta -= MAX_DELTA
            }
            writeVariableLength(delta.toInt())
            previousTick = tick
        }

        private fun writeVariableLength(value: Int) {
            var shift = 21
            while (shift > 0 && value ushr shift == 0) shift -= 7
            while (shift > 0) {
                output.writeByte(((value ushr shift) and 0x7f) or 0x80)
                shift -= 7
            }
            output.writeByte(value and 0x7f)
        }
    }
}
