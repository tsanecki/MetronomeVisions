package se.napisz.metronomevisions

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.util.AtomicFile
import android.util.Log
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal enum class UserClickSlot { REGULAR, ACCENT }

internal data class UserClickFile(val name: String, val audio: DecodedClick)

internal data class UserClicks(val regular: UserClickFile? = null, val accent: UserClickFile? = null) {
    val available: Boolean get() = regular != null || accent != null

    fun prepare(outputRate: Int): ClickSamples? {
        val regularAudio = regular?.audio
        val accentAudio = accent?.audio
        val source = regularAudio ?: accentAudio ?: return null
        return ClickSamples(
            regular = (regularAudio ?: source).resample(outputRate, 0.58, if (regularAudio == null) 1.0 / 1.5 else 1.0),
            accented = (accentAudio ?: source).resample(outputRate, 0.92, if (accentAudio == null) 1.5 else 1.0),
        )
    }
}

internal class UserClickStore(private val context: Context) {
    private val state = MutableStateFlow(UserClicks())
    val clicks = state.asStateFlow()

    @Synchronized
    fun load() {
        state.value = UserClicks(read(UserClickSlot.REGULAR), read(UserClickSlot.ACCENT))
    }

    fun importClick(slot: UserClickSlot, uri: Uri) {
        val displayName = runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
        }.getOrNull()
        val name = displayName?.take(160)?.takeIf { it.isNotBlank() }
            ?: context.getString(R.string.user_sound_unnamed)
        val temp = File.createTempFile("user-click-", ".audio", context.cacheDir)
        try {
            checkNotNull(context.contentResolver.openInputStream(uri)).use { input ->
                temp.outputStream().buffered().use { output ->
                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                    var size = 0L
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        size += count
                        if (size > 64L * 1024 * 1024) throw IOException("Audio file is too large")
                        output.write(buffer, 0, count)
                    }
                }
            }
            val clip = temp.inputStream().use { stream -> decodeClick { setDataSource(stream.fd) } }
            replace(slot, UserClickFile(name, clip))
        } finally {
            temp.delete()
        }
    }

    @Synchronized
    fun remove(slot: UserClickSlot) {
        val file = file(slot)
        file.delete()
        check(!file.baseFile.exists()) { "Could not remove custom audio" }
        update(slot, null)
    }

    @Synchronized
    private fun replace(slot: UserClickSlot, click: UserClickFile) {
        val file = file(slot)
        val raw = file.startWrite()
        try {
            val output = DataOutputStream(BufferedOutputStream(raw))
            output.writeUTF(click.name)
            output.writeInt(click.audio.sampleRate)
            output.writeInt(click.audio.pcm.size)
            click.audio.pcm.forEach { output.writeShort(it.toInt()) }
            output.flush()
            file.finishWrite(raw)
        } catch (error: Exception) {
            file.failWrite(raw)
            throw error
        }
        update(slot, click)
    }

    private fun update(slot: UserClickSlot, click: UserClickFile?) {
        val previous = state.value
        state.value = when (slot) {
            UserClickSlot.REGULAR -> previous.copy(regular = click)
            UserClickSlot.ACCENT -> previous.copy(accent = click)
        }
    }

    private fun read(slot: UserClickSlot): UserClickFile? {
        val file = file(slot)
        // openRead also recovers a previous version after an interrupted write.
        return try {
            DataInputStream(BufferedInputStream(file.openRead())).use { input ->
                val name = input.readUTF()
                val rate = input.readInt()
                val count = input.readInt()
                check(rate in CLICK_SAMPLE_RATES && count in 1..rate * MAX_CLICK_SECONDS)
                UserClickFile(name, DecodedClick(ShortArray(count) { input.readShort() }, rate))
            }
        } catch (_: java.io.FileNotFoundException) {
            null
        } catch (error: Exception) {
            Log.w("UserClickStore", "Could not load ${slot.name}", error)
            null
        }
    }

    private fun file(slot: UserClickSlot): AtomicFile {
        val name = when (slot) {
            UserClickSlot.REGULAR -> "user-click-regular.pcm"
            UserClickSlot.ACCENT -> "user-click-accent.pcm"
        }
        return AtomicFile(File(context.filesDir, name))
    }
}
