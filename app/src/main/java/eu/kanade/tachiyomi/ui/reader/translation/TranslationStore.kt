package eu.kanade.tachiyomi.ui.reader.translation

import eu.kanade.tachiyomi.ui.reader.model.ReaderChapter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.io.File
import java.security.MessageDigest

// A change of reading mode or credentials doesn't change the lettering on a page.
internal fun TranslationOptions.profile(): String {
    val active = listOfNotNull(primary, fallback).distinct()
    val output = copy(
        mode = TranslationMode.READING,
        ahead = 0,
        paragraphs = 1,
        comicFont = ComicFont.AUTO,
        visionKey = "",
        servers = active.filter { it.configurable }.associateWith { config(it).copy(token = "") },
        localStyle = if (Provider.LOCAL in active) localStyle else LocalStyle.DEFAULT,
        localModel = localModel.takeIf { Provider.LOCAL in active }.orEmpty(),
    )
    return Json.encodeToString(output).digest()
}

private fun String.digest() = MessageDigest.getInstance("SHA-256").digest(encodeToByteArray()).toHexString()

internal typealias SavedPages = Map<Int, PageTranslation.Success>

internal class TranslationStore(private val directory: File) {
    private val lock = Mutex()

    private fun file(book: ReaderChapter, profile: String): File {
        val chapter = book.chapter
        val id = "${chapter.mangaId}/${chapter.id}/${chapter.url}/${chapter.language}/${book.pages?.size}"
        return File(directory, "${id.digest()}-$profile.json")
    }

    suspend fun load(book: ReaderChapter, profile: String): SavedPages = withContext(Dispatchers.IO) {
        lock.withLock {
            val file = file(book, profile)
            if (!file.isFile) return@withLock emptyMap()
            try {
                Json.decodeFromString<SavedPages>(file.readText())
            } catch (_: Exception) {
                emptyMap()
            }
        }
    }

    suspend fun save(book: ReaderChapter, profile: String, pages: SavedPages) = withContext(Dispatchers.IO) {
        lock.withLock {
            directory.mkdirs()
            val temp = File(directory, "chapter.tmp")
            temp.writeText(Json.encodeToString(pages))
            check(temp.renameTo(file(book, profile)))
        }
    }

    suspend fun clear() = withContext(Dispatchers.IO) {
        lock.withLock { directory.deleteRecursively() }
    }
}
