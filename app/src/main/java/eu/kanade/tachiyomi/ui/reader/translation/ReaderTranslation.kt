package eu.kanade.tachiyomi.ui.reader.translation

import eu.kanade.tachiyomi.ui.reader.model.ReaderPage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.Closeable

internal enum class TranslationMode { PAGE, READING, CHAPTER }

internal data class TranslationOptions(
    val source: String = "ja",
    val target: String = "en",
    val mode: TranslationMode = TranslationMode.READING,
    val server: TranslationServer? = null,
)

internal data class TranslationServer(val endpoint: String, val model: String, val token: String)

internal sealed interface PageTranslation {
    data class Success(val text: String) : PageTranslation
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
)

internal interface PageTranslator : Closeable {
    suspend fun translate(page: ReaderPage): PageTranslation
}

/** Confined to the reader's main scope. The cache belongs to one chapter and one language pair. */
internal class ReaderTranslation(
    private val scope: CoroutineScope,
    private val createTranslator: (TranslationOptions) -> PageTranslator = ::MangaTranslator,
) {
    private val mutableState = MutableStateFlow<TranslationState?>(null)
    val state = mutableState.asStateFlow()

    var options = TranslationOptions()
        private set

    private var selected: ReaderPage? = null
    private val results = mutableMapOf<Int, PageTranslation>()
    private var worker: Job? = null
    private var enginePaused = false

    fun start(page: ReaderPage, settings: TranslationOptions) {
        stop()
        options = settings
        selected = page
        refresh()
    }

    fun select(page: ReaderPage) {
        val previous = selected ?: return
        if (previous === page) return
        if (page.chapter !== previous.chapter || options.mode == TranslationMode.PAGE) {
            if (options.mode == TranslationMode.READING) {
                start(page, options)
            } else {
                stop()
            }
            return
        }
        selected = page
        refresh()
    }

    fun retry() {
        enginePaused = false
        results.entries.removeAll { it.value !is PageTranslation.Success }
        refresh()
    }

    fun stop() {
        worker?.cancel()
        worker = null
        enginePaused = false
        selected = null
        results.clear()
        mutableState.value = null
    }

    private fun publish(page: ReaderPage) {
        mutableState.value = TranslationState(
            page = page.number,
            result = results[page.index] ?: PageTranslation.TranslationError.takeIf { enginePaused },
            completed = results.size,
            total = if (options.mode == TranslationMode.CHAPTER) page.chapter.pages.orEmpty().size else 0,
            failed = results.values.count { it !is PageTranslation.Success } + if (enginePaused) 1 else 0,
            paused = enginePaused,
        )
    }

    private fun nextPage(): ReaderPage? {
        val page = selected ?: return null
        if (page.index !in results) return page
        if (options.mode != TranslationMode.CHAPTER) return null
        return page.chapter.pages?.firstOrNull { it.index !in results }
    }

    private fun refresh() {
        publish(selected ?: return)
        if (enginePaused || worker?.isActive == true || nextPage() == null) return
        worker = scope.launch {
            try {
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
            } catch (_: Exception) {
                currentCoroutineContext().ensureActive()
                // A missing model or rejected credentials will also fail on every subsequent page.
                enginePaused = true
                selected?.let(::publish)
            }
        }
    }
}
