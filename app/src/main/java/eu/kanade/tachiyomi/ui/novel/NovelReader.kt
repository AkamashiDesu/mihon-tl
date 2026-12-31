package eu.kanade.tachiyomi.ui.novel

import android.app.Application
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import eu.kanade.tachiyomi.ui.reader.translation.EngineFailure
import eu.kanade.tachiyomi.ui.reader.translation.Provider
import eu.kanade.tachiyomi.ui.reader.translation.TranslationOptions
import eu.kanade.tachiyomi.ui.reader.translation.TranslationProblem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import mihon.app.di.appGraph

internal enum class ReadingMode { ORIGINAL, TRANSLATED, PARALLEL }

internal class NovelReader(application: Application) : AndroidViewModel(application) {
    private val settings = application.appGraph.translationSettings
    private val shelf = NovelShelf(application)
    val voices = VoiceDownloads(application, viewModelScope)
    val preferences = application.getSharedPreferences("novel-reader", 0)
    var books by mutableStateOf<List<Novel>>(emptyList())
        private set
    var book by mutableStateOf<Novel?>(null)
        private set
    var section by mutableIntStateOf(0)
        private set
    var lines by mutableStateOf<List<String>>(emptyList())
        private set
    var loading by mutableStateOf(false)
        private set
    var fileError by mutableStateOf(false)
    var mode by mutableStateOf(ReadingMode.ORIGINAL)
    var translated by mutableStateOf<Map<Int, String>>(emptyMap())
        private set
    var busy by mutableStateOf(false)
        private set
    var active by mutableStateOf(false)
        private set
    var problem by mutableStateOf<TranslationProblem?>(null)
        private set
    var fallback by mutableStateOf<Provider?>(null)
        private set
    var language by mutableStateOf("")
        private set
    var target by mutableStateOf("")
        private set
    private var job: Job? = null
    private val position = MutableStateFlow(0)
    val current get() = position.value

    init {
        load { books = shelf.books() }
    }

    private fun load(action: suspend () -> Unit) {
        if (loading) return
        loading = true
        viewModelScope.launch {
            try {
                action()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                fileError = true
            } finally {
                loading = false
            }
        }
    }

    fun importBook(uri: Uri) = load {
        val imported = shelf.importBook(uri)
        books = shelf.books()
        show(imported, shelf.chapter(imported), shelf.paragraph(imported))
    }

    fun remove(item: Novel) = load {
        shelf.remove(item)
        books = shelf.books()
    }

    fun open(item: Novel) = load { show(item, shelf.chapter(item), shelf.paragraph(item)) }

    fun location(item: Novel) = shelf.chapter(item)

    fun go(index: Int) {
        val currentBook = book ?: return
        if (index in currentBook.sections.indices) {
            val resume = active
            stop()
            load { show(currentBook, index, 0, resume) }
        }
    }

    fun move(index: Int) {
        val currentBook = book ?: return
        if (index !in lines.indices || position.value == index) return
        position.value = index
        shelf.remember(currentBook, section, index)
    }

    private suspend fun show(item: Novel, index: Int, offset: Int, resume: Boolean = false) {
        val text = shelf.lines(item, index)
        require(text.isNotEmpty())
        val defaults = settings.options.filterNotNull().first()
        val options = settings.novel.value ?: defaults
        val saved = shelf.cached(item, index, options.novelProfile())
        book = item
        section = index
        lines = text
        translated = saved
        language = item.language
        target = options.target
        position.value = offset.coerceIn(text.indices)
        shelf.remember(item, index, current)
        if (!resume) mode = if (saved.isEmpty()) ReadingMode.ORIGINAL else ReadingMode.TRANSLATED
        if (resume) translate(options)
    }

    fun close() {
        stop()
        book = null
        lines = emptyList()
        translated = emptyMap()
    }

    fun stop() {
        job?.cancel()
        job = null
        active = false
        busy = false
        problem = null
        fallback = null
    }

    fun retry() {
        settings.novel.value?.let(::translate)
    }

    fun translate(options: TranslationOptions) {
        val item = book ?: return
        val chapter = section
        val text = lines
        stop()
        target = options.target
        if (mode == ReadingMode.ORIGINAL) mode = ReadingMode.TRANSLATED
        translated = emptyMap()
        active = true
        busy = true
        job = viewModelScope.launch {
            try {
                val profile = options.novelProfile()
                translated = shelf.cached(item, chapter, profile)
                if (translated.size == text.size) return@launch
                val source = if (options.source == "auto") {
                    novelLanguage(item.language, text.take(10).joinToString(" ").take(1000))
                } else {
                    options.source
                }
                language = source
                NovelTranslator(settings, options, source).use { translator ->
                    while (translated.size < text.size) {
                        currentCoroutineContext().ensureActive()
                        val index = nextPassage(text.size, current, options.mode, translated.keys)
                        if (index == null) {
                            busy = false
                            position.first { nextPassage(text.size, it, options.mode, translated.keys) != null }
                            continue
                        }
                        busy = true
                        val (engine, result) = withContext(Dispatchers.IO) { translator.translate(text[index]) }
                        if (engine != options.primary) fallback = engine
                        val updated = translated + (index to result)
                        shelf.save(item, chapter, profile, updated)
                        translated = updated
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                problem = (e as? EngineFailure)?.reason ?: TranslationProblem.ENGINE
            } finally {
                if (currentCoroutineContext()[Job]?.isActive == true) {
                    busy = false
                    active = false
                }
            }
        }
    }
}
