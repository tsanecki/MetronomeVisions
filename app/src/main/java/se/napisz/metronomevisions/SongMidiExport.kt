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

    fun fileName(project: MetronomeProject, song: MetronomeSong): String =
        songExportFileName(project, song, "mid")

    suspend fun write(song: MetronomeSong, file: File) {
        val sections = song.sections.map { Segment(it.name, it.setup, it.repeats.toLong()) }
            .ifEmpty { listOf(Segment(null, song.setup, DEFAULT_SONG_EXPORT_BARS)) }
        val minimumNoteBytes = sections.sumOf { it.soundingBeats.size * it.bars * 8 }
        if (minimumNoteBytes > MAX_TRACK_BYTES) throw IOException("Song is too long for a MIDI file")

        DataOutputStream(file.outputStream().buffered()).use { output ->
            output.writeBytes("MThd")
            output.writeInt(6)
            output.writeShort(0) // Format 0: a single track containing both music and metadata.
            output.writeShort(1)
            output.writeShort(TICKS_PER_QUARTER)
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
                val beatTicks = 4 * TICKS_PER_QUARTER / denominator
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

                if (section.soundingBeats.isNotEmpty()) {
                    val noteTicks = minOf(beatTicks / 2, 24)
                    for (bar in 0 until section.bars) {
                        coroutine.ensureActive()
                        val start = barTick + bar * barTicks
                        for ((index, beat) in section.soundingBeats) {
                            track.click(start + index * beatTicks, noteTicks, beat == Beat.ACCENT)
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

    private class Segment(val name: String?, val setup: MetronomeSetup, val bars: Long) {
        val soundingBeats = if (setup.sound == ClickSound.SILENCE) emptyList() else
            setup.rhythm.withIndex().filter { it.value != Beat.REST }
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

        fun click(tick: Long, duration: Int, accent: Boolean) {
            val note = if (accent) ACCENT_NOTE else CLICK_NOTE
            writeDelta(tick)
            output.writeByte(0x90 or PERCUSSION_CHANNEL)
            output.writeByte(note)
            output.writeByte(if (accent) 115 else 88)
            writeDelta(tick + duration)
            output.writeByte(0x80 or PERCUSSION_CHANNEL)
            output.writeByte(note)
            output.writeByte(0)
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
