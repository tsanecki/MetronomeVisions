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
import org.json.JSONException
import org.json.JSONObject

internal object ProjectArchive {
    private const val VERSION = 1
    private const val ENTRY = "project.json"
    private const val MAX_PROJECT_BYTES = 4 * 1024 * 1024
    private const val MAX_ARCHIVE_BYTES = MAX_PROJECT_BYTES + 64 * 1024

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
            val payload = JSONObject()
                .put("version", VERSION)
                .put("project", ProjectJson.encode(project))
                .toString()
                .encodeToByteArray()
            if (payload.size > MAX_PROJECT_BYTES) throw IOException("Project is too large")
            zip.putNextEntry(ZipEntry(ENTRY))
            zip.write(payload)
            zip.closeEntry()
        }
    }

    fun read(input: InputStream, cacheDir: File): MetronomeProject {
        val file = File.createTempFile("mvpz-import-", ".zip", cacheDir)
        try {
            file.outputStream().use { input.copyLimitedTo(it, MAX_ARCHIVE_BYTES) }
            val payload = ZipFile(file).use { zip ->
                val entry = zip.getEntry(ENTRY) ?: throw IOException("Missing project entry")
                if (zip.size() != 1 || entry.size !in 0L..MAX_PROJECT_BYTES.toLong()) {
                    throw IOException("Invalid project archive")
                }
                val bytes = ByteArrayOutputStream()
                zip.getInputStream(entry).use { it.copyLimitedTo(bytes, MAX_PROJECT_BYTES) }
                val data = bytes.toByteArray()
                val checksum = CRC32().apply { update(data) }.value
                if (data.size.toLong() != entry.size || checksum != entry.crc) {
                    throw IOException("Damaged project entry")
                }
                data
            }
            val document = JSONObject(payload.decodeToString(throwOnInvalidSequence = true))
            if (document.getInt("version") != VERSION) throw IOException("Unsupported project version")
            val project = ProjectJson.decode(UUID.randomUUID().toString(), document.getJSONObject("project"))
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
