package eu.kanade.tachiyomi.ui.reader.translation

import android.content.Context
import dev.zacsweers.metro.Inject
import eu.kanade.tachiyomi.data.download.DownloadManager
import eu.kanade.tachiyomi.data.download.DownloadProvider
import eu.kanade.tachiyomi.data.download.model.Download
import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.ui.reader.loader.ChapterLoader
import eu.kanade.tachiyomi.ui.reader.loader.DownloadPageLoader
import eu.kanade.tachiyomi.ui.reader.model.ReaderChapter
import eu.kanade.tachiyomi.ui.reader.model.ReaderPage
import eu.kanade.tachiyomi.util.system.activeNetworkState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.withTimeoutOrNull
import mihon.core.metro.AppCoroutineScope
import mihon.data.cache.ChapterCache
import tachiyomi.domain.chapter.interactor.GetChapter
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.download.service.DownloadPreferences
import tachiyomi.domain.manga.interactor.GetManga
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.source.service.SourceManager
import tachiyomi.source.local.isLocal
import kotlin.time.Duration.Companion.minutes

internal class DownloadFailure : Exception()

@Inject
class BatchProcessor(
    private val context: Context,
    private val getManga: GetManga,
    private val getChapter: GetChapter,
    private val sources: SourceManager,
    private val downloads: DownloadManager,
    private val preferences: DownloadPreferences,
    private val provider: DownloadProvider,
    private val cache: ChapterCache,
    @AppCoroutineScope private val scope: CoroutineScope,
    private val settings: TranslationSettings,
) {
    internal fun downloadedIds(book: Manga, chapters: List<Chapter>) = downloads.getDownloadedChapterIds(chapters, book)

    internal suspend fun downloaded(job: BridgeJob, action: suspend (List<ReaderPage>) -> Unit) {
        val manga = checkNotNull(getManga.await(job.item.mangaId))
        val chapter = checkNotNull(getChapter.await(job.item.chapterId))
        check(chapter.portableId(manga) == job.key)
        val loader = DownloadPageLoader(
            context,
            ReaderChapter(chapter),
            manga,
            sources.getOrStub(manga.source),
            downloads,
            provider,
        )
        try {
            action(loader.getPages())
        } finally {
            loader.recycle()
        }
    }

    internal suspend fun process(
        item: BatchChapter,
        options: TranslationOptions,
        store: TranslationStore,
        progress: (BatchProgress) -> Unit,
    ) {
        val manga = checkNotNull(getManga.await(item.mangaId))
        val chapter = checkNotNull(getChapter.await(item.chapterId))
        check(chapter.mangaId == manga.id)
        val source = sources.getOrStub(manga.source)
        val title = "${manga.title} · ${chapter.name}"
        progress(BatchProgress(title))
        if (!manga.isLocal()) ensureDownloaded(manga, source, chapter)
        val loader = ChapterLoader(context, downloads, provider, cache, scope, { false }, { false }, manga, source)
        val book = ReaderChapter(chapter)
        book.ref()
        try {
            loader.loadChapter(book)
            check(book.pageLoader?.isLocal == true)
            MangaTranslator(options, settings, manga.language ?: source.language).use { translator ->
                translateBatchChapter(book, options.profile(), store, translator) { done, total ->
                    progress(BatchProgress(title, done, total))
                }
            }
        } finally {
            book.unref()
        }
    }

    private suspend fun ensureDownloaded(manga: Manga, source: Source, chapter: Chapter) {
        suspend fun exists() = downloads.isChapterDownloadedOnDisk(
            chapter.name,
            chapter.scanlator,
            chapter.url,
            manga.title,
            source,
        )
        if (exists()) return
        val network = context.activeNetworkState()
        if (!network.isOnline || (preferences.downloadOnlyOverWifi.get() && !network.isWifi)) {
            throw DownloadFailure()
        }
        downloads.downloadChapters(manga, listOf(chapter))
        // The downloader removes successful items. A removal can also mean the user cancelled it.
        withTimeoutOrNull(30.minutes) {
            downloads.queueState.flatMapLatest { queue ->
                queue.find { it.chapter.id == chapter.id }?.statusFlow ?: flowOf(null)
            }.first { it == null || it == Download.State.DOWNLOADED || it == Download.State.ERROR }
        }
        if (!exists()) throw DownloadFailure()
    }
}
