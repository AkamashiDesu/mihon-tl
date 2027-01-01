package eu.kanade.tachiyomi.ui.reader.translation

import eu.kanade.tachiyomi.ui.reader.model.ReaderChapter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.manga.model.Manga
import java.io.File
import java.security.MessageDigest

// A change of reading mode or credentials doesn't change the lettering on a page.
internal fun TranslationOptions.profile(): String {
    val active = listOfNotNull(primary, fallback).distinct()
    val output = copy(
        mode = TranslationMode.READING,
        ahead = 0,
        paragraphs = 1,
        wifiOnly = false,
        chargingOnly = false,
        comicFont = ComicFont.AUTO,
        visionKey = "",
        spaceKey = "",
        checkOcr = checkOcr && ocr == OcrEngine.HYBRID && primary == Provider.LOCAL,
        servers = active.filter { it.configurable }.associateWith { config(it).copy(token = "") },
        localStyle = if (Provider.LOCAL in active) localStyle else LocalStyle.DEFAULT,
        localModel = localModel.takeIf { Provider.LOCAL in active }.orEmpty(),
    )
    return Json.encodeToString(output).digest()
}

private fun String.digest() = MessageDigest.getInstance("SHA-256").digest(encodeToByteArray()).toHexString()

internal fun Chapter.cacheId(count: Int?) = "$mangaId/$id/$url/$language/$count".digest()

internal fun Chapter.portableId(manga: Manga): String {
    require(manga.id == mangaId)
    return Json.encodeToString(listOf(manga.source.toString(), manga.url, url, language)).digest()
}

internal typealias SavedPages = Map<Int, PageTranslation.Success>

internal class TranslationStore(private val directory: File) {
    private val lock = Mutex()

    private fun file(book: ReaderChapter, profile: String): File {
        val id = book.chapter.cacheId(book.pages?.size)
        return File(directory, "$id-$profile.json")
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

    suspend fun correct(
        book: ReaderChapter,
        profile: String,
        page: Int,
        expected: PageTranslation.Success,
        replacement: PageTranslation.Success,
    ) = withContext(Dispatchers.IO) {
        lock.withLock {
            val target = file(book, profile)
            val pages = Json.decodeFromString<SavedPages>(target.readText())
            check(pages[page] == expected)
            val temp = File(directory, "chapter.tmp")
            temp.writeText(Json.encodeToString(pages + (page to replacement)))
            check(temp.renameTo(target))
        }
    }

    suspend fun restoreMissing(staged: File, name: String) = lock.withLock {
        val target = File(directory, name)
        if (target.exists()) return@withLock false
        directory.mkdirs()
        check(staged.renameTo(target))
        true
    }

    suspend fun clear() = withContext(Dispatchers.IO) {
        lock.withLock { directory.deleteRecursively() }
    }
}
