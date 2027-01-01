package eu.kanade.tachiyomi.ui.reader.translation

import android.content.Context
import android.util.AtomicFile
import androidx.core.util.writeBytes
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import eu.kanade.tachiyomi.ui.reader.model.ReaderPage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import mihon.app.di.appGraph
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.manga.model.Manga
import java.io.File
import java.util.UUID
import java.util.concurrent.TimeUnit

@Serializable
internal data class BridgeJob(
    val item: BatchChapter,
    val key: String,
    val title: String,
    val root: String,
    val folder: String = "Ink-" + UUID.randomUUID().toString(),
    val pages: List<BridgePage> = emptyList(),
    val exported: Int = 0,
    val found: Int = 0,
    val hashes: List<String> = emptyList(),
    val paused: Boolean = false,
    val issue: Boolean = false,
) {
    val complete get() = pages.isNotEmpty() && hashes.size == pages.size
    val ready get() = pages.isNotEmpty() && exported == pages.size
}

@Serializable
internal data class BridgeState(
    val tree: String = "",
    val automatic: Boolean = false,
    val jobs: List<BridgeJob> = emptyList(),
)

internal class FolderBridge(
    private val context: Context,
    private val scope: CoroutineScope,
    private val downloaded: suspend (BridgeJob, suspend (List<ReaderPage>) -> Unit) -> Unit,
    private val directory: File = File(context.noBackupFilesDir, "gaminik"),
    private val schedule: Boolean = true,
    private val treeFor: (String) -> BridgeTree = { BridgeFolder.root(context.contentResolver, it) },
) {
    private val disk = AtomicFile(File(directory, "jobs.json"))
    private val lock = Mutex()
    private val worker = Mutex()
    private val mutable = MutableStateFlow(BridgeState())
    val state = mutable.asStateFlow()
    val failed = MutableStateFlow(false)
    private val loaded = scope.launch(Dispatchers.IO) {
        try {
            if (disk.baseFile.exists() || File(directory, "jobs.json.bak").exists()) {
                mutable.value = Json.decodeFromString<BridgeState>(disk.readFully().decodeToString())
            }
            scan()
        } catch (_: Exception) {
            failed.value = true
        }
    }

    private suspend fun edit(change: (BridgeState) -> BridgeState) = withContext(Dispatchers.IO) {
        loaded.join()
        lock.withLock {
            check(!failed.value)
            val updated = change(state.value)
            if (updated != state.value) {
                try {
                    directory.mkdirs()
                    disk.writeBytes(Json.encodeToString(BridgeState.serializer(), updated).encodeToByteArray())
                    mutable.value = updated
                } catch (e: Exception) {
                    failed.value = true
                    throw e
                }
            }
        }
    }

    fun perform(action: suspend () -> Unit) {
        scope.launch(Dispatchers.IO) {
            try {
                action()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                failed.value = true
            }
        }
    }

    suspend fun configure(tree: String, automatic: Boolean) {
        edit { it.copy(tree = tree, automatic = automatic && tree.isNotEmpty()) }
    }

    suspend fun afterDownload(manga: Manga, chapter: Chapter) = enqueue(manga, chapter, true)

    suspend fun enqueue(manga: Manga, chapter: Chapter, automatic: Boolean = false) =
        enqueueAll(manga, listOf(chapter), automatic)

    suspend fun enqueueAll(manga: Manga, chapters: List<Chapter>, automatic: Boolean = false) {
        edit { current ->
            if (current.tree.isBlank() || (automatic && !current.automatic)) return@edit current
            val existing = current.jobs.mapTo(mutableSetOf()) { it.key }
            val additions = chapters.mapNotNull { chapter ->
                val key = chapter.portableId(manga)
                if (!existing.add(key)) return@mapNotNull null
                BridgeJob(BatchChapter(manga.id, chapter.id), key, manga.title + " · " + chapter.name, current.tree)
            }
            current.copy(jobs = current.jobs + additions)
        }
        if (!automatic || state.value.automatic) scan()
    }

    suspend fun pause(job: BridgeJob) {
        edit { current ->
            current.copy(
                jobs = current.jobs.map {
                    if (it.folder == job.folder && !it.complete) it.copy(paused = !job.paused, issue = false) else it
                },
            )
        }
        scan()
    }

    suspend fun remove(job: BridgeJob) {
        edit { current -> current.copy(jobs = current.jobs.filterNot { it.folder == job.folder }) }
        worker.withLock { File(directory, job.folder).deleteRecursively() }
        scan()
    }

    fun scan() {
        if (!schedule || state.value.jobs.isEmpty()) return
        val work = WorkManager.getInstance(context)
        if (state.value.jobs.none { !it.paused && !it.complete }) {
            work.cancelUniqueWork("bridge-poll")
            return
        }
        val limits = Constraints.Builder().setRequiresStorageNotLow(true).build()
        work.enqueueUniquePeriodicWork(
            "bridge-poll",
            ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<BridgeWorker>(30, TimeUnit.MINUTES).setInitialDelay(30, TimeUnit.MINUTES)
                .setConstraints(limits).build(),
        )
        work.enqueueUniqueWork(
            "bridge-scan",
            ExistingWorkPolicy.APPEND_OR_REPLACE,
            OneTimeWorkRequestBuilder<BridgeWorker>().setConstraints(limits).build(),
        )
    }

    private suspend fun update(job: BridgeJob) {
        edit { current ->
            check(current.jobs.any { it.folder == job.folder && !it.paused })
            current.copy(jobs = current.jobs.map { if (it.folder == job.folder) job else it })
        }
    }

    suspend fun drain() = withContext(Dispatchers.IO) {
        loaded.join()
        worker.withLock {
            for (job in state.value.jobs) {
                if (job.paused || job.complete || job !in state.value.jobs) continue
                try {
                    process(job)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    edit { current ->
                        current.copy(
                            jobs = current.jobs.map {
                                if (it.folder == job.folder && !it.paused) it.copy(issue = true) else it
                            },
                        )
                    }
                }
            }
            if (schedule &&
                state.value.jobs.none { !it.paused && !it.complete }
            ) {
                WorkManager.getInstance(context).cancelUniqueWork("bridge-poll")
            }
        }
    }

    private suspend fun process(initial: BridgeJob) {
        var job = initial.copy(issue = false)
        val parent = treeFor(job.root).folder(job.folder, !job.ready)
        val output = parent.folder("Results", !job.ready)
        if (!job.ready) {
            val source = parent.folder("Source", true)
            downloaded(job) { originals ->
                check(originals.size in 1..2000)
                if (job.pages.isEmpty()) {
                    val manifest = originals.map { page ->
                        currentCoroutineContext().ensureActive()
                        describePage(checkNotNull(page.stream))
                    }
                    job = job.copy(pages = manifest)
                    update(job)
                } else {
                    verifySources(originals, job.pages)
                }
                val existing = source.entries()
                val expected = job.pages.mapIndexed { index, page ->
                    pageStem(index) + "." +
                        if (page.format == "jpeg") "jpg" else page.format
                }
                check(existing.keys.all { it in expected })
                originals.forEachIndexed { index, page ->
                    currentCoroutineContext().ensureActive()
                    check(state.value.jobs.any { it.folder == job.folder && !it.paused })
                    val name = expected[index]
                    val entry = existing[name]
                    val meta = job.pages[index]
                    if (entry == null) {
                        source.write(name, meta.format, checkNotNull(page.stream), meta)
                    } else {
                        check(source.read(entry).hashCopy().first == meta.hash)
                    }
                    job = job.copy(exported = index + 1)
                    if (job.ready || job.exported % 4 == 1) update(job)
                }
            }
        }
        val results = output.entries()
        val mapped = outputMap(results.keys, job.pages.size)
        job = job.copy(found = mapped.size)
        update(job)
        if (mapped.size != job.pages.size) return
        val target = File(directory, job.folder).apply { mkdirs() }
        val hashes = job.pages.mapIndexed { index, page ->
            currentCoroutineContext().ensureActive()
            check(state.value.jobs.any { it.folder == job.folder && !it.paused })
            check(android.os.StatFs(target.path).availableBytes > 96L * 1024 * 1024)
            val file = File(target, index.toString())
            val entry = results.getValue(mapped.getValue(index))
            val copied = file.outputStream().use { out -> output.read(entry).hashCopy(out) }
            verifiedOutput(file, page).also { check(it == copied.first) }
        }
        check(output.entries() == results && hashes != job.pages.map { it.hash })
        downloaded(job) { verifySources(it, job.pages) }
        update(job.copy(hashes = hashes))
    }

    suspend fun rendered(job: BridgeJob, pages: List<ReaderPage>) = withContext(Dispatchers.IO) {
        check(job.complete && state.value.jobs.contains(job))
        verifySources(pages, job.pages)
        job.hashes.mapIndexed { index, hash ->
            val file = File(File(directory, job.folder), index.toString())
            check(file.inputStream().hashCopy().first == hash)
            file
        }
    }
}

class BridgeWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        applicationContext.appGraph.translationQueue.bridge.drain()
        return Result.success()
    }
}
