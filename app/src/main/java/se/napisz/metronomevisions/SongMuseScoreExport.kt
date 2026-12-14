package se.napisz.metronomevisions

import java.io.File
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal object SongMuseScoreExport {
    private const val DIVISION = 480
    private const val SCORE_ENTRY = "score.mscx"

    fun fileName(project: MetronomeProject, song: MetronomeSong): String =
        songExportFileName(project, song, "mscz")

    suspend fun write(song: MetronomeSong, file: File) {
        val sections = song.sections.map { Part(it.setup, it.repeats.toLong(), it.name) }
            .ifEmpty { listOf(Part(song.setup, DEFAULT_SONG_EXPORT_BARS, null)) }
        val totalTicks = sections.sumOf { (setup, bars) ->
            bars * setup.rhythm.size * (4 * DIVISION / setup.noteValue.denominator)
        }
        // MuseScore's measure positions use signed integer ticks.
        if (totalTicks > Int.MAX_VALUE) throw IOException("Song is too long for a MuseScore score")

        val coroutine = currentCoroutineContext()
        val title = xmlText(song.name)
        ZipOutputStream(file.outputStream().buffered()).use { archive ->
            archive.putNextEntry(ZipEntry("META-INF/container.xml"))
            archive.write("""
                <?xml version="1.0" encoding="UTF-8"?>
                <container><rootfiles><rootfile full-path="$SCORE_ENTRY"/></rootfiles></container>
            """.trimIndent().encodeToByteArray())
            archive.closeEntry()

            archive.putNextEntry(ZipEntry(SCORE_ENTRY))
            val score = archive.bufferedWriter(Charsets.UTF_8)
            score.appendLine("""
                <?xml version="1.0" encoding="UTF-8"?>
                <museScore version="2.06">
                  <Score>
                    <Division>$DIVISION</Division>
                    <Style><createMultiMeasureRests>0</createMultiMeasureRests></Style>
                    <metaTag name="workTitle">$title</metaTag>
            """.trimIndent())
            val hasOverlay = sections.any { it.setup.activePolyrhythm != null }
            val staffCount = if (hasOverlay) 2 else 1
            for (id in 1..staffCount) {
                val name = if (staffCount == 1) "" else if (id == 1) "Metronome" else "Polyrhythm"
                score.appendLine("    <Part><Staff id=\"$id\"><StaffType group=\"pitched\"/></Staff>" +
                    "<trackName>$name</trackName><Instrument><longName>$name</longName></Instrument></Part>")
            }
            score.appendLine("    <Staff id=\"1\">")
            score.appendLine("      <VBox><height>10</height><Text><style>Title</style><text>$title</text></Text></VBox>")
            score.writeStaff(sections, coroutine, overlayStaff = false)
            score.appendLine("    </Staff>")
            if (hasOverlay) {
                score.appendLine("    <Staff id=\"2\">")
                score.writeStaff(sections, coroutine, overlayStaff = true)
                score.appendLine("    </Staff>")
            }
            score.appendLine("  </Score></museScore>")
            score.flush()
            archive.closeEntry()
        }
    }

    private fun Appendable.writeStaff(sections: List<Part>, coroutine: CoroutineContext, overlayStaff: Boolean) {
        var previous: MetronomeSetup? = null
        var measureNumber = 1
        var tupletId = 1
        for ((setup, bars, name) in sections) {
            val numerator = setup.rhythm.size
            val denominator = setup.noteValue.denominator
            val meterChanged = previous?.rhythm?.size != numerator || previous.noteValue != setup.noteValue
            val tempoChanged = previous?.bpm != setup.bpm || previous.tempoNote != setup.tempoNote
            val quarterNotesPerSecond = setup.bpm * 4.0 / (setup.tempoNote.denominator * 60)
            val noteSymbol = when (setup.tempoNote) {
                NoteValue.WHOLE -> "unicodeNoteWhole"
                NoteValue.HALF -> "unicodeNoteHalfUp"
                NoteValue.QUARTER -> "unicodeNoteQuarterUp"
                NoteValue.EIGHTH -> "unicodeNote8thUp"
                NoteValue.SIXTEENTH -> "unicodeNote16thUp"
            }
            val durationType = setup.noteValue.name.lowercase()
            val sectionTitle = name?.let(::xmlText)
            val overlay = setup.activePolyrhythm
            val swing = setup.activeSwing
            val swingChanged = swing != (previous?.activeSwing ?: Swing.STRAIGHT)
            val rest = "<Rest><durationType>measure</durationType><duration z=\"$numerator\" n=\"$denominator\"/></Rest>"
            for (bar in 0 until bars) {
                coroutine.ensureActive()
                appendLine("      <Measure number=\"$measureNumber\">")
                measureNumber++
                if (bar == 0L && meterChanged) {
                    appendLine("        <TimeSig><sigN>$numerator</sigN><sigD>$denominator</sigD></TimeSig>")
                }
                if (!overlayStaff && bar == 0L) {
                    if (tempoChanged) {
                        appendLine("        <Tempo><tempo>$quarterNotesPerSecond</tempo>" +
                            "<text><sym>$noteSymbol</sym> = " + setup.bpm + "</text></Tempo>")
                    }
                    if (sectionTitle != null) {
                        appendLine("        <RehearsalMark><text>$sectionTitle</text></RehearsalMark>")
                    }
                    if (swingChanged) {
                        val marking = if (swing == Swing.STRAIGHT) "Straight" else "Swing ${swing.percent}%"
                        appendLine("        <StaffText><text>$marking</text></StaffText>")
                    }
                }
                when {
                    overlay == null -> appendLine("        $rest")
                    !overlayStaff -> setup.rhythm.forEach { writePulse(it, durationType) }
                    else -> repeat(numerator / overlay.ratio.main) {
                        val ratio = overlay.ratio
                        appendLine("        <Tuplet id=\"$tupletId\"><numberType>1</numberType>" +
                            "<normalNotes>" + ratio.main + "</normalNotes><actualNotes>" + ratio.extra +
                            "</actualNotes><baseNote>$durationType</baseNote></Tuplet>")
                        overlay.rhythm.forEach { writePulse(it, durationType, tupletId) }
                        tupletId++
                    }
                }
                appendLine("      </Measure>")
            }
            previous = setup
        }
    }

    private fun Appendable.writePulse(beat: Beat, duration: String, tupletId: Int? = null) {
        val element = if (beat == Beat.REST) "Rest" else "Chord"
        append("        <$element>")
        if (tupletId != null) append("<Tuplet>$tupletId</Tuplet>")
        append("<durationType>$duration</durationType>")
        if (beat == Beat.ACCENT) append("<Articulation><subtype>sforzato</subtype></Articulation>")
        if (beat != Beat.REST) append("<Note><pitch>60</pitch><tpc>14</tpc></Note>")
        appendLine("</$element>")
    }

    private data class Part(val setup: MetronomeSetup, val bars: Long, val name: String?)

    private fun xmlText(value: String): String = value
        .replace(Regex("""[\u0000-\u0008\u000B\u000C\u000E-\u001F\uFFFE\uFFFF]"""), "\uFFFD")
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
}
