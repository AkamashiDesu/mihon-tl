package eu.kanade.tachiyomi.ui.reader.translation

import eu.kanade.tachiyomi.ui.reader.model.InsertPage
import eu.kanade.tachiyomi.ui.reader.model.ReaderChapter
import eu.kanade.tachiyomi.ui.reader.model.ReaderPage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import java.io.Closeable

internal typealias SaveCorrection = suspend (ReaderPage, PageTranslation.Success, PageTranslation.Success) -> Unit

internal sealed interface PageTranslation {
    @Serializable
    data class Success(
        val text: String,
        val original: String = "",
        val source: String = "",
        val engine: Provider? = null,
        val fallback: Boolean = false,
        val overlay: PageOverlay? = null,
    ) : PageTranslation
    data object LoadError : PageTranslation
    data object RecognitionError : PageTranslation
    data object TranslationError : PageTranslation
}

internal data class TranslationState(
    val page: Int,
    val result: PageTranslation?,
    val completed: Int,
    val total: Int,
    val failed: Int,
    val paused: Boolean,
    val problem: TranslationProblem? = null,
    val showOriginal: Boolean = false,
    val editable: Boolean = false,
    val savedOnly: Boolean = false,
) {
    val working get() = !paused && (result == null || completed < total)
}

internal interface PageTranslator : Closeable {
    suspend fun translate(page: ReaderPage): PageTranslation
}

/** Confined to the reader's main scope. The cache belongs to one chapter and one language pair. */
internal class ReaderTranslation(
    private val scope: CoroutineScope,
    private val loadSaved: suspend (ReaderChapter, TranslationOptions?) -> SavedPages = { _, _ -> emptyMap() },
    private val onReading: (ReaderChapter, TranslationOptions) -> Unit = { _, _ -> },
    private val preferredFont: () -> ComicFont? = { null },
    private val saveCorrection: SaveCorrection? = null,
    private val createTranslator: (TranslationOptions) -> PageTranslator,
) {
    private val mutableState = MutableStateFlow<TranslationState?>(null)
    val state = mutableState.asStateFlow()

    var options = TranslationOptions()
        private set

    private var cachedOnly = false
    private var restoreJob: Job? = null
    private var lastChapter: ReaderChapter? = null
    private var selected: ReaderPage? = null
    private val results = mutableMapOf<Int, PageTranslation>()
    private var worker: Job? = null
    private var problem: TranslationProblem? = null
    private val enginePaused get() = problem != null

    fun overlays(page: ReaderPage) = state.map { current ->
        if (current == null || current.showOriginal || selected?.chapter !== page.chapter) return@map null
        (results[page.index] as? PageTranslation.Success)?.overlay?.copy(font = preferredFont() ?: options.comicFont)
    }.distinctUntilChanged().combine(page.statusFlow) { overlay, status ->
        overlay to (status == eu.kanade.tachiyomi.source.model.Page.State.Ready)
    }.distinctUntilChanged().map { (overlay, _) -> overlay?.reflow(page.stream) }

    fun toggleOriginal() {
        val current = state.value ?: return
        selected?.chapter?.prefersOriginal = !current.showOriginal
        mutableState.value = current.copy(showOriginal = !current.showOriginal)
    }

    fun start(page: ReaderPage, settings: TranslationOptions) {
        stop()
        page.chapter.prefersOriginal = false
        lastChapter = page.chapter
        options = settings
        if (settings.mode == TranslationMode.READING && settings.ahead > 0) {
            onReading(page.chapter, settings)
        }
        selected = page
        refresh()
    }

    val live get() = selected != null && !cachedOnly

    fun restoreAgain(page: ReaderPage) {
        if (!live && page.chapter.renderedPages == null) {
            lastChapter = null
            select(page)
        }
    }

    fun select(page: ReaderPage) {
        if (page.renderedFile != null || page.chapter.renderedPages != null) {
            stop()
            lastChapter = null
            return
        }
        val previous = selected
        if (previous == null || cachedOnly) {
            if (lastChapter !== page.chapter) {
                stop()
                lastChapter = page.chapter
                selected = page
                cachedOnly = true
                restoreJob = scope.launch {
                    val saved = loadSaved(page.chapter, null)
                    currentCoroutineContext().ensureActive()
                    if (saved.isNotEmpty() && page.chapter.pages?.all { it.index in saved } == true) {
                        results.putAll(saved)
                        selected?.let(::publish)
                    }
                }
            } else if (cachedOnly) {
                selected = page
                if (results.isNotEmpty()) publish(page)
            }
            return
        }
        if (previous === page || (previous.chapter === page.chapter && previous.index == page.index)) return
        if (page.chapter !== previous.chapter) {
            if (options.mode == TranslationMode.READING) {
                start(page, options)
            } else {
                stop()
                select(page)
            }
            return
        }
        if (options.mode == TranslationMode.PAGE) {
            stop()
            return
        }
        selected = page
        refresh()
    }

    suspend fun correct(expected: PageTranslation.Success, index: Int, text: String): Boolean {
        val save = saveCorrection ?: return false
        val page = selected ?: return false
        val overlay = expected.overlay ?: return false
        if (!cachedOnly || results[page.index] !== expected || text.isBlank() || text.length > 8192) return false
        val blocks = overlay.regions.toMutableList()
        blocks[index] = blocks[index].copy(text = text.trim())
        val replacement = expected.copy(
            text = blocks.joinToString("\n\n") { it.text },
            overlay = overlay.copy(regions = blocks),
        )
        try {
            save(page, expected, replacement)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return false
        }
        if (results[page.index] === expected) {
            results[page.index] = replacement
            selected?.let(::publish)
        }
        return true
    }

    fun retry() {
        problem = null
        results.entries.removeAll { it.value !is PageTranslation.Success }
        refresh()
    }

    fun stop() {
        restoreJob?.cancel()
        restoreJob = null
        cachedOnly = false
        worker?.cancel()
        worker = null
        problem = null
        selected = null
        results.clear()
        mutableState.value = null
    }

    private fun publish(page: ReaderPage) {
        mutableState.value = TranslationState(
            page = page.number,
            result = results[page.index] ?: PageTranslation.TranslationError.takeIf { enginePaused },
            completed = results.size,
            total = if (cachedOnly || options.mode == TranslationMode.CHAPTER) page.chapter.pages.orEmpty().size else 0,
            failed = results.values.count { it !is PageTranslation.Success } + if (enginePaused) 1 else 0,
            paused = enginePaused,
            problem = problem,
            showOriginal = page.chapter.prefersOriginal,
            editable = cachedOnly && saveCorrection != null,
            savedOnly = cachedOnly,
        )
    }

    private fun nextPage(): ReaderPage? {
        val page = selected ?: return null
        if (page.index !in results) return if (page is InsertPage) page.parent else page
        if (options.mode != TranslationMode.CHAPTER) return null
        return page.chapter.pages?.firstOrNull { it.index !in results }
    }

    private fun refresh() {
        publish(selected ?: return)
        if (enginePaused || worker?.isActive == true || nextPage() == null) return
        worker = scope.launch {
            try {
                if (results.isEmpty()) {
                    val first = selected ?: return@launch
                    val saved = loadSaved(first.chapter, options)
                    currentCoroutineContext().ensureActive()
                    if (options.mode == TranslationMode.PAGE) {
                        saved[first.index]?.let { results[first.index] = it }
                    } else {
                        results.putAll(saved)
                    }
                    publish(selected ?: return@launch)
                    if (nextPage() == null) return@launch
                }
                createTranslator(options).use { translator ->
                    while (true) {
                        val page = nextPage() ?: break
                        val result = translator.translate(page)
                        currentCoroutineContext().ensureActive()
                        results[page.index] = result
                        publish(selected ?: break)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                // A missing model or rejected credentials will also fail on every subsequent page.
                problem = (e as? EngineFailure)?.reason ?: TranslationProblem.ENGINE
                selected?.let(::publish)
            }
        }
    }
}
