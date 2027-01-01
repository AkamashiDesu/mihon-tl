package eu.kanade.tachiyomi.ui.reader.translation

import android.content.Context
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.util.AtomicFile
import androidx.core.util.writeBytes
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import eu.kanade.tachiyomi.ui.novel.NovelQueue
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
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import mihon.core.metro.AppCoroutineScope
import tachiyomi.domain.chapter.interactor.GetChaptersByMangaId
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.manga.interactor.GetFavorites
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
    private val favorites: GetFavorites,
    private val getChapters: GetChaptersByMangaId,
    private val processor: BatchProcessor,
) {
    internal val bridge = FolderBridge(context, scope, processor::downloaded)
    internal val store = TranslationStore(File(context.noBackupFilesDir, "translated-pages"))
    internal val novels = NovelQueue(context, scope, settings)
    internal val chapters = BatchQueue(
        context,
        scope,
        BatchChapter.serializer(),
        novel = false,
        options = { settings.options.filterNotNull().first() },
        profile = { it.profile() },
    ) { item, selected, progress ->
        processor.process(item, selected, store, progress)
    }
    internal val batch get() = chapters.batch
    internal val progress get() = chapters.progress

    internal suspend fun bridgeDownloads(book: Manga, chapters: List<Chapter>) = withContext(Dispatchers.IO) {
        val ids = processor.downloadedIds(book, chapters)
        chapters.filter { it.id in ids }
    }

    internal suspend fun bridgeChapters(manga: Manga) =
        getChapters.await(manga.id, applyScanlatorFilter = false)

    internal suspend fun archiveChapters() = favorites.await().flatMap { manga ->
        getChapters.await(manga.id).filter { it.url.isNotBlank() && manga.url.isNotBlank() }.map { chapter ->
            chapter.portableId(manga) to chapter
        }
    }.groupBy({ it.first }, { it.second }).mapNotNull { (key, matches) ->
        matches.singleOrNull()?.let { key to it }
    }.toMap()

    internal suspend fun collectChapters(manga: List<Manga>) = withContext(Dispatchers.IO) {
        manga.flatMap { title ->
            currentCoroutineContext().ensureActive()
            chaptersForBatch(title, getChapters.await(title.id))
        }
    }

    internal fun enqueue(items: List<BatchChapter>, options: TranslationOptions) {
        chapters.enqueue(items, options)
    }
}

internal class BatchQueue<T>(
    context: Context,
    private val scope: CoroutineScope,
    itemSerializer: KSerializer<T>,
    private val novel: Boolean,
    private val options: suspend () -> TranslationOptions?,
    private val profile: (TranslationOptions) -> String,
    private val process: suspend (T, TranslationOptions, (BatchProgress) -> Unit) -> Unit,
) {
    private val serializer = Batch.serializer(itemSerializer)
    private val workName = if (novel) "novel-queue" else "translation-queue"
    private val file = AtomicFile(File(context.noBackupFilesDir, workName))
    private val work by lazy { WorkManager.getInstance(context) }
    private val lock = Mutex()
    private val runner = Mutex()
    private val mutableBatch = MutableStateFlow(Batch<T>())
    internal val batch = mutableBatch.asStateFlow()
    private val mutableProgress = MutableStateFlow<BatchProgress?>(null)
    internal val progress = mutableProgress.asStateFlow()
    private val ready = scope.launch(Dispatchers.IO) {
        mutableBatch.value = try {
            Json.decodeFromString(serializer, file.readFully().decodeToString()).recovered()
        } catch (_: Exception) {
            Batch<T>()
        }
    }

    init {
        scope.launch(Dispatchers.IO) {
            ready.join()
            lock.withLock {
                val restored = batch.value
                if (restored.pending.isNotEmpty() && restored.paused == null) {
                    schedule(restored, ExistingWorkPolicy.KEEP)
                }
            }
        }
    }

    private fun schedule(state: Batch<T>, policy: ExistingWorkPolicy) {
        val constraints = Constraints.Builder().setRequiresCharging(state.chargingOnly)
        if (state.wifiOnly) {
            if (Build.VERSION.SDK_INT >= 28) {
                val wifi = NetworkRequest.Builder()
                    .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                    .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    .build()
                constraints.setRequiredNetworkRequest(wifi, NetworkType.UNMETERED)
            } else {
                constraints.setRequiredNetworkType(NetworkType.UNMETERED)
            }
        }
        val request = OneTimeWorkRequestBuilder<TranslationWorker>()
            .setConstraints(constraints.build())
            .setInputData(workDataOf("novel" to novel))
            .build()
        work.enqueueUniqueWork(workName, policy, request)
    }

    internal fun enqueue(items: List<T>, selected: TranslationOptions) {
        edit { current ->
            val key = profile(selected)
            if (current.pending.isNotEmpty() && current.profile != key) return@edit current
            val next = current.append(items, key)
            if (current.pending.isEmpty() && items.isNotEmpty()) {
                next.copy(wifiOnly = selected.wifiOnly, chargingOnly = selected.chargingOnly)
            } else {
                next
            }
        }
    }

    internal fun pause() = edit { it.copy(paused = BatchPause.USER) }

    internal fun cancel() = edit { Batch<T>() }

    internal fun skip() = edit { it.advance(success = false) }

    internal fun resume() = edit { it.copy(paused = null, problem = null, remotePending = false) }

    private fun edit(change: (Batch<T>) -> Batch<T>) {
        scope.launch(Dispatchers.IO) {
            ready.join()
            lock.withLock {
                val current = batch.value
                val updated = change(current)
                if (current == updated) return@withLock
                if (updated.pending.firstOrNull() != current.pending.firstOrNull()) mutableProgress.value = null
                save(updated)
                if (batch.value.pending.isEmpty() || batch.value.paused != null) {
                    work.cancelUniqueWork(workName)
                } else {
                    // Appending also covers submissions racing the previous worker's final empty check.
                    schedule(updated, ExistingWorkPolicy.APPEND_OR_REPLACE)
                }
            }
        }
    }

    private fun save(updated: Batch<T>) {
        mutableBatch.value = try {
            if (updated == Batch<T>()) {
                file.delete()
            } else {
                file.writeBytes(Json.encodeToString(serializer, updated).encodeToByteArray())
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
                val selected = options()
                var problem: TranslationProblem? = null
                val failure = try {
                    if (selected == null || profile(selected) != current.profile) {
                        BatchPause.SETTINGS
                    } else {
                        val remote = listOfNotNull(selected.primary, selected.fallback).any {
                            it != Provider.LOCAL && it != Provider.ML_KIT
                        } || (!novel && selected.ocr in listOf(OcrEngine.CLOUD_VISION, OcrEngine.OCR_SPACE))
                        if (remote) {
                            // A killed process cannot tell whether the provider billed the last request.
                            val allowed = lock.withLock guard@{
                                val latest = batch.value
                                if (latest.paused != null || latest.pending.firstOrNull() != item) return@guard false
                                if (latest.remotePending) {
                                    save(latest.recovered())
                                    return@guard false
                                }
                                save(latest.copy(remotePending = true))
                                batch.value.paused == null
                            }
                            if (!allowed) continue
                        }
                        process(item, selected) { mutableProgress.value = it }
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
}
