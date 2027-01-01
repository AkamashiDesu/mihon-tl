package eu.kanade.tachiyomi.ui.reader.translation

import eu.kanade.tachiyomi.ui.reader.model.ReaderChapter
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.Serializable
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.chapter.service.getChapterSort
import tachiyomi.domain.manga.model.Manga

@Serializable
internal data class BatchChapter(val mangaId: Long, val chapterId: Long)

internal fun chaptersForBatch(manga: Manga, chapters: List<Chapter>): List<BatchChapter> =
    chapters.filter { it.mangaId == manga.id }
        .sortedWith(getChapterSort(manga, sortDescending = false))
        .map { BatchChapter(manga.id, it.id) }

internal fun chaptersAhead(
    chapters: List<ReaderChapter>,
    current: ReaderChapter,
    count: Int,
): List<BatchChapter> {
    val index = chapters.indexOf(current)
    if (index < 0 || count <= 0) return emptyList()
    return chapters.asSequence().drop(index + 1).take(count)
        .map { BatchChapter(it.chapter.mangaId, it.chapter.id) }.toList()
}

internal enum class BatchPause { USER, DOWNLOAD, SETTINGS, CHAPTER, ENGINE, STORAGE, INTERRUPTED }

internal typealias TranslationBatch = Batch<BatchChapter>

@Serializable
internal data class Batch<T>(
    val pending: List<T> = emptyList(),
    val profile: String = "",
    val wifiOnly: Boolean = false,
    val chargingOnly: Boolean = false,
    val remotePending: Boolean = false,
    val completed: Int = 0,
    val paused: BatchPause? = null,
    val problem: TranslationProblem? = null,
) {
    fun recovered() = if (remotePending && paused == null) copy(paused = BatchPause.INTERRUPTED) else this

    fun percent(progress: BatchProgress?): Int {
        if (pending.isEmpty()) return if (completed > 0) 100 else 0
        val fraction = if (progress != null && progress.total > 0) {
            (progress.page.toDouble() / progress.total).coerceIn(0.0, 1.0)
        } else {
            0.0
        }
        return (100 * (completed + fraction) / (completed + pending.size)).toInt().coerceAtMost(99)
    }

    fun append(items: List<T>, key: String): Batch<T> {
        if (items.isEmpty()) return this
        if (pending.isEmpty()) return Batch(items.distinct(), key)
        require(profile == key)
        return copy(pending = (pending + items).distinct())
    }

    fun advance(success: Boolean) = copy(
        pending = pending.drop(1),
        remotePending = false,
        completed = if (success) completed + 1 else completed,
        paused = null,
        problem = null,
    )
}

internal suspend fun translateBatchChapter(
    book: ReaderChapter,
    profile: String,
    store: TranslationStore,
    translator: PageTranslator,
    onProgress: (Int, Int) -> Unit,
) {
    val pages = checkNotNull(book.pages)
    val saved = store.load(book, profile).toMutableMap()
    onProgress(saved.size, pages.size)
    for (page in pages) {
        currentCoroutineContext().ensureActive()
        if (page.index in saved) continue
        val result = translator.translate(page)
        check(result is PageTranslation.Success)
        saved[page.index] = result
        store.save(book, profile, saved)
        onProgress(saved.size, pages.size)
    }
}
