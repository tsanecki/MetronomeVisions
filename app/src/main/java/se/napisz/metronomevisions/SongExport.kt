package se.napisz.metronomevisions

internal const val DEFAULT_SONG_EXPORT_BARS = 32L

internal fun songExportFileName(project: MetronomeProject, song: MetronomeSong, extension: String): String {
    val title = "${project.name} - ${song.name}"
        .replace(Regex("""[\\/:*?"<>|\p{Cntrl}]"""), "_")
        .take(160)
        .trim(' ', '.')
    return "$title.$extension"
}
