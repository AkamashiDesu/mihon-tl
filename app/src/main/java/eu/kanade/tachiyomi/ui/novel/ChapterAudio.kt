package eu.kanade.tachiyomi.ui.novel

import java.io.File
import java.security.MessageDigest

internal data class SpokenPart(val line: Int, val start: Int, val text: String)

internal fun spokenParts(index: Int, text: String, from: Int): List<SpokenPart> {
    var cursor = from.coerceIn(0, text.length)
    return passages(text.substring(cursor), 120).mapNotNull { chunk ->
        val start = text.indexOf(chunk, cursor)
        check(start >= 0)
        cursor = start + chunk.length
        if (chunk.any(Char::isLetterOrDigit)) SpokenPart(index, start, chunk) else null
    }
}

internal class ChapterAudio(private val directory: File) {
    private var bytes = 0L

    fun inspect() {
        directory.mkdirs()
        bytes = directory.listFiles().orEmpty().sumOf {
            if (it.extension == "part") it.delete()
            it.length()
        }
    }

    // Rate and pitch are applied by MediaPlayer, after synthesis.
    fun file(digest: String, speaker: Int, text: String): File {
        val input = "v1/$digest/$speaker/$text".encodeToByteArray()
        val hash = MessageDigest.getInstance("SHA-256").digest(input).toHexString()
        return File(directory, "$hash.wav")
    }

    fun store(clip: File, target: File, available: Long): Boolean {
        val size = clip.length()
        if (bytes + size > 256_000_000L || available < 128_000_000L) return false
        if (!clip.renameTo(target)) return false
        bytes += size
        return true
    }

    fun clear() = directory.deleteRecursively()
}
