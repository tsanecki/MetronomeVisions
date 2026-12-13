package se.napisz.metronomevisions

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

internal object ProjectArchive {
    private const val VERSION = 2
    private const val PROJECT_ENTRY = "project.json"
    private const val MAX_PROJECT_BYTES = 32 * 1024 * 1024
    private const val MAX_ARCHIVE_BYTES = MAX_PROJECT_BYTES + 4 * 1024 * 1024

    fun fileName(project: MetronomeProject): String {
        val safeName = project.name
            .replace(Regex("""[^\p{L}\p{N} ._-]"""), "_")
            .take(80)
            .trim(' ', '.')
            .ifEmpty { "projekt" }
        return "$safeName.mvpz"
    }

    fun write(project: MetronomeProject, output: OutputStream) {
        ZipOutputStream(output).use { zip ->
            var remainingBytes = MAX_PROJECT_BYTES
            fun writeEntry(path: String, data: ByteArray) {
                if (data.size > remainingBytes) throw IOException("Project is too large")
                remainingBytes -= data.size
                zip.putNextEntry(ZipEntry(path))
                zip.write(data)
                zip.closeEntry()
            }

            val manifest = JSONObject()
                .put("version", VERSION)
                .put("name", project.name)
                .put("songs", JSONArray(project.songs.indices.map { "songs/${it + 1}.json" }))
            writeEntry(PROJECT_ENTRY, manifest.toString().encodeToByteArray())

            project.songs.forEachIndexed { index, song ->
                val base = "songs/${index + 1}"
                fun cuePath(sectionIndex: Int) = "$base/cues/${sectionIndex + 1}.wav"
                val json = ProjectJson.encodeSong(song, ::cuePath)
                writeEntry("$base.json", json.toString().encodeToByteArray())
                song.sections.forEachIndexed { sectionIndex, section ->
                    section.cue?.let { writeEntry(cuePath(sectionIndex), CueWave.encode(it)) }
                }
            }
        }
    }

    fun read(input: InputStream, cacheDir: File): MetronomeProject {
        val file = File.createTempFile("mvpz-import-", ".zip", cacheDir)
        try {
            file.outputStream().use { input.copyLimitedTo(it, MAX_ARCHIVE_BYTES) }
            val project = ZipFile(file).use { zip ->
                val archive = ArchiveReader(zip)
                val document = archive.readJson(PROJECT_ENTRY)
                val id = UUID.randomUUID().toString()
                val imported = when (document.getInt("version")) {
                    1 -> ProjectJson.decode(id, document.getJSONObject("project"))
                    VERSION -> readProject(id, document, archive)
                    else -> throw IOException("Unsupported project version")
                }
                archive.checkAllEntriesReferenced()
                imported
            }
            return project.copy(songs = project.songs.map { song ->
                song.copy(
                    id = UUID.randomUUID().toString(),
                    sections = song.sections.map { section -> section.copy(id = UUID.randomUUID().toString()) },
                )
            })
        } catch (error: JSONException) {
            throw IOException("Invalid project data", error)
        } finally {
            file.delete()
        }
    }

    private fun readProject(id: String, document: JSONObject, archive: ArchiveReader): MetronomeProject {
        val paths = document.getJSONArray("songs")
        val songs = List(paths.length()) { index ->
            val path = validateSongPath(paths.getString(index), ".json")
            ProjectJson.decodeSong(archive.readJson(path)) { section ->
                if (section.has("cue")) {
                    val cuePath = validateSongPath(section.getString("cue"), ".wav")
                    CueWave.decode(archive.readEntry(cuePath, CueWave.MAX_BYTES))
                } else {
                    null
                }
            }
        }
        return ProjectJson.project(id, document.getString("name"), songs)
    }

    private fun validateSongPath(path: String, extension: String): String {
        if (!path.startsWith("songs/") || !path.endsWith(extension) || '\\' in path ||
            path.split('/').any { it.isEmpty() || it == "." || it == ".." }
        ) {
            throw IOException("Invalid project entry path")
        }
        return path
    }

    private class ArchiveReader(private val zip: ZipFile) {
        private val readPaths = mutableSetOf<String>()
        private var remainingBytes = MAX_PROJECT_BYTES

        fun readJson(path: String): JSONObject =
            JSONObject(readEntry(path).decodeToString(throwOnInvalidSequence = true))

        fun readEntry(path: String, limit: Int = MAX_PROJECT_BYTES): ByteArray {
            if (!readPaths.add(path)) throw IOException("Duplicate project entry")
            val entry = zip.getEntry(path) ?: throw IOException("Missing project entry: $path")
            val maxBytes = minOf(limit, remainingBytes)
            if (entry.isDirectory || entry.size !in 0L..maxBytes.toLong()) {
                throw IOException("Invalid project entry")
            }
            val data = ByteArrayOutputStream().use { bytes ->
                zip.getInputStream(entry).use { it.copyLimitedTo(bytes, maxBytes) }
                bytes.toByteArray()
            }
            val checksum = CRC32().apply { update(data) }.value
            if (data.size.toLong() != entry.size || checksum != entry.crc) {
                throw IOException("Damaged project entry")
            }
            remainingBytes -= data.size
            return data
        }

        fun checkAllEntriesReferenced() {
            if (readPaths.size != zip.size()) throw IOException("Unexpected project entries")
        }
    }

    private fun InputStream.copyLimitedTo(output: OutputStream, limit: Int) {
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        var total = 0
        while (true) {
            val count = read(buffer)
            if (count < 0) return
            total += count
            if (total > limit) throw IOException("Project archive is too large")
            output.write(buffer, 0, count)
        }
    }
}
