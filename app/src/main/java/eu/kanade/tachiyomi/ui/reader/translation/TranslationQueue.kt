package eu.kanade.tachiyomi.ui.reader.translation

import android.content.Context
import android.util.AtomicFile
import androidx.core.util.writeBytes
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import mihon.core.metro.AppCoroutineScope
import tachiyomi.domain.chapter.interactor.GetChaptersByMangaId
import tachiyomi.domain.manga.model.Manga
import java.io.File
import java.io.IOException

internal data class BatchProgress(val title: String, val page: Int = 0, val total: Int = 0)

@Inject
@SingleIn(AppScope::class)
class TranslationQueue(
    context: Context,
    @AppCoroutineScope private val scope: CoroutineScope,
    private val settings: TranslationSettings,
    private val getChapters: GetChaptersByMangaId,
    private val processor: BatchProcessor,
) {
    internal val store = TranslationStore(File(context.noBackupFilesDir, "translated-pages"))
    private val file = AtomicFile(File(context.noBackupFilesDir, "translation-queue"))
    private val work by lazy { WorkManager.getInstance(context) }
    private val lock = Mutex()
    private val runner = Mutex()
    private val mutableBatch = MutableStateFlow(TranslationBatch())
    internal val batch = mutableBatch.asStateFlow()
    private val mutableProgress = MutableStateFlow<BatchProgress?>(null)
    internal val progress = mutableProgress.asStateFlow()
    private val ready = scope.launch(Dispatchers.IO) {
        mutableBatch.value = try {
            Json.decodeFromString<TranslationBatch>(file.readFully().decodeToString())
        } catch (_: Exception) {
            TranslationBatch()
        }
    }

    internal suspend fun collectChapters(manga: List<Manga>) = withContext(Dispatchers.IO) {
        manga.flatMap { title ->
            currentCoroutineContext().ensureActive()
            chaptersForBatch(title, getChapters.await(title.id))
        }
    }

    internal fun enqueue(chapters: List<BatchChapter>, options: TranslationOptions) {
        edit { current ->
            val profile = options.profile()
            if (current.pending.isNotEmpty() && current.profile != profile) return@edit current
            current.append(chapters, profile)
        }
    }

    internal fun pause() = edit { it.copy(paused = BatchPause.USER) }

    internal fun cancel() = edit { TranslationBatch() }

    internal fun skip() = edit { it.advance(success = false) }

    internal fun resume() = edit { it.copy(paused = null, problem = null) }

    private fun edit(change: (TranslationBatch) -> TranslationBatch) {
        scope.launch(Dispatchers.IO) {
            ready.join()
            lock.withLock {
                val current = batch.value
                val updated = change(current)
                if (current == updated) return@withLock
                if (updated.pending.firstOrNull() != current.pending.firstOrNull()) mutableProgress.value = null
                save(updated)
                if (batch.value.pending.isEmpty() || batch.value.paused != null) {
                    work.cancelUniqueWork(WORK)
                } else {
                    // Appending also covers submissions racing the previous worker's final empty check.
                    work.enqueueUniqueWork(
                        WORK,
                        ExistingWorkPolicy.APPEND_OR_REPLACE,
                        OneTimeWorkRequestBuilder<TranslationWorker>().build(),
                    )
                }
            }
        }
    }

    private fun save(updated: TranslationBatch) {
        mutableBatch.value = try {
            if (updated == TranslationBatch()) {
                file.delete()
            } else {
                file.writeBytes(Json.encodeToString(updated).encodeToByteArray())
            }
            updated
        } catch (_: IOException) {
            updated.copy(paused = BatchPause.STORAGE)
        }
    }

    internal suspend fun drain() = withContext(Dispatchers.IO) {
        ready.join()
        runner.withLock {
            var started = false
            while (true) {
                val current = batch.value
                val item = current.pending.firstOrNull() ?: break
                if (current.paused != null) break
                started = true
                val options = settings.options.filterNotNull().first()
                var problem: TranslationProblem? = null
                val failure = try {
                    if (options.profile() != current.profile) {
                        BatchPause.SETTINGS
                    } else {
                        processor.process(item, options, store) { mutableProgress.value = it }
                        null
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: EngineFailure) {
                    problem = e.reason
                    BatchPause.ENGINE
                } catch (_: DownloadFailure) {
                    BatchPause.DOWNLOAD
                } catch (_: Exception) {
                    BatchPause.CHAPTER
                }
                lock.withLock {
                    currentCoroutineContext().ensureActive()
                    val latest = batch.value
                    if (latest.paused == null && latest.pending.firstOrNull() == item) {
                        if (failure == null) mutableProgress.value = null
                        save(
                            if (failure == null) {
                                latest.advance(success = true)
                            } else {
                                latest.copy(paused = failure, problem = problem)
                            },
                        )
                    }
                }
            }
            started
        }
    }

    private companion object {
        const val WORK = "translation-queue"
    }
}
