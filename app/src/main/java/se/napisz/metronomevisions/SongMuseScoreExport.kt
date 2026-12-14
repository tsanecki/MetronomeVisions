package se.napisz.metronomevisions

import java.io.File
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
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
                    <Part>
                      <Staff id="1">
                        <StaffType group="pitched"/>
                      </Staff>
                    </Part>
                    <Staff id="1">
                      <VBox>
                        <height>10</height>
                        <Text><style>Title</style><text>$title</text></Text>
                      </VBox>
            """.trimIndent())

            var previous: MetronomeSetup? = null
            var measureNumber = 1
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
                val sectionTitle = name?.let(::xmlText)
                val rest = "<Rest><durationType>measure</durationType>" +
                    "<duration z=\"$numerator\" n=\"$denominator\"/></Rest>"
                for (bar in 0 until bars) {
                    coroutine.ensureActive()
                    score.appendLine("      <Measure number=\"$measureNumber\">")
                    measureNumber++
                    if (bar == 0L && meterChanged) {
                        score.appendLine("        <TimeSig><sigN>$numerator</sigN><sigD>$denominator</sigD></TimeSig>")
                    }
                    if (bar == 0L && tempoChanged) {
                        score.appendLine("        <Tempo><tempo>$quarterNotesPerSecond</tempo>" +
                            "<text><sym>$noteSymbol</sym> = " + setup.bpm + "</text></Tempo>")
                    }
                    if (bar == 0L && sectionTitle != null) {
                        score.appendLine("        <RehearsalMark><text>$sectionTitle</text></RehearsalMark>")
                    }
                    score.appendLine("        $rest")
                    score.appendLine("      </Measure>")
                }
                previous = setup
            }

            score.appendLine("    </Staff></Score></museScore>")
            score.flush()
            archive.closeEntry()
        }
    }

    private data class Part(val setup: MetronomeSetup, val bars: Long, val name: String?)

    private fun xmlText(value: String): String = value
        .replace(Regex("""[\u0000-\u0008\u000B\u000C\u000E-\u001F\uFFFE\uFFFF]"""), "\uFFFD")
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
}
