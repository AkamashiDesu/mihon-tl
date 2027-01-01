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
import eu.kanade.tachiyomi.ui.reader.translation.TranslationMode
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
    val queue = application.appGraph.translationQueue.novels
    private val shelf = queue.shelf
    private var previousWindow = emptySet<NovelSection>()
    private var readingAhead = false
    private var profile = ""
    val voices = VoiceDownloads(application, viewModelScope)
    val preferences = application.getSharedPreferences("novel-reader", 0)
    var books by mutableStateOf<List<Novel>>(emptyList())
        private set
    var book by mutableStateOf<Novel?>(null)
        private set
    var section by mutableIntStateOf(0)
        private set
    var embedded by mutableStateOf<android.graphics.Typeface?>(null)
        private set
    var lines by mutableStateOf<List<String>>(emptyList())
        private set
    var loading by mutableStateOf(false)
        private set
    var fileError by mutableStateOf(false)
    var mode by mutableStateOf(ReadingMode.ORIGINAL)
    var translated by mutableStateOf<Map<Int, String>>(emptyMap())
        private set
    var glossary by mutableStateOf(NovelGlossary())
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
        viewModelScope.launch {
            queue.latest.filterNotNull().collect { result ->
                if (book?.id == result.section.bookId && result.profile == profile) {
                    glossary = result.glossary
                    if (section == result.section.index) {
                        if (translated.isEmpty() && result.saved.isNotEmpty()) mode = ReadingMode.TRANSLATED
                        translated = result.saved
                    }
                }
            }
        }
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

    var archiveSkipped by mutableIntStateOf(0)
        private set

    var archiveCount by mutableIntStateOf(-1)
        private set

    fun transfer(uri: Uri, export: Boolean) = load {
        archiveCount = -1
        val archive = ReadingArchive(getApplication(), shelf)
        val transferred = if (export) archive.export(uri) else archive.restore(uri)
        archiveSkipped = archive.skipped
        archiveCount = transferred
        books = shelf.books()
    }

    fun importBook(uri: Uri) = load {
        val imported = shelf.importBook(uri)
        books = shelf.books()
        show(imported, shelf.chapter(imported), shelf.paragraph(imported))
    }

    fun remove(item: Novel) = load {
        if (queue.jobs.batch.value.pending.any { it.bookId == item.id }) return@load
        shelf.remove(item)
        books = shelf.books()
    }

    fun open(item: Novel) = load { show(item, shelf.chapter(item), shelf.paragraph(item)) }

    fun location(item: Novel) = shelf.chapter(item)

    fun go(index: Int) {
        val currentBook = book ?: return
        if (index in currentBook.sections.indices) {
            if (loading) return
            val resume = active
            cancelRequest()
            load { show(currentBook, index, 0, resume) }
        }
    }

    suspend fun nextForSpeech(): List<String>? {
        val item = book ?: return null
        val next = section + 1
        if (loading || next !in item.sections.indices) return null
        val previous = mode
        stop()
        show(item, next, 0)
        mode = previous
        return lines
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
        val result = queue.restore(item, index, options, text)
        profile = result.profile
        val saved = result.saved
        glossary = result.glossary
        if (book != item) embedded = shelf.typeface(item)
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

    fun enqueue(items: List<NovelSection>, options: TranslationOptions) {
        val currentBook = book
        if (currentBook != null) {
            stop()
            load {
                val result = queue.restore(currentBook, section, options, lines)
                profile = result.profile
                glossary = result.glossary
                translated = result.saved
                target = options.target
                if (NovelSection(currentBook.id, section) in items) mode = ReadingMode.TRANSLATED
                queue.jobs.enqueue(items, options)
            }
        } else {
            queue.jobs.enqueue(items, options)
        }
    }

    fun updateGlossary(changes: NovelGlossary) {
        val item = book ?: return
        val options = settings.novel.value ?: settings.options.value ?: return
        if (loading || changes == glossary || target != options.target) return
        val resume = active
        cancelRequest()
        load {
            queue.editGlossary(item, target, glossary, changes)
            val result = queue.restore(item, section, options, lines)
            glossary = result.glossary
            translated = result.saved
            if (resume) translate(options)
        }
    }

    fun close() {
        stop()
        glossary = NovelGlossary()
        book = null
        lines = emptyList()
        translated = emptyMap()
    }

    fun stop() {
        previousWindow = emptySet()
        readingAhead = false
        cancelRequest()
    }

    private fun cancelRequest() {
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
        cancelRequest()
        val nextProfile = options.novelProfile()
        if (profile != nextProfile) previousWindow = emptySet()
        profile = nextProfile
        readingAhead = options.mode == TranslationMode.READING && options.ahead > 0
        val window = item.sectionsAhead(chapter, if (readingAhead) options.ahead else 0)
        val additions = window.filterNot(previousWindow::contains)
        if (additions.isNotEmpty()) queue.jobs.enqueue(additions, options)
        previousWindow = window.toSet()
        if (target != options.target) glossary = NovelGlossary()
        target = options.target
        if (mode == ReadingMode.ORIGINAL) mode = ReadingMode.TRANSLATED
        translated = emptyMap()
        active = true
        busy = true
        job = viewModelScope.launch {
            try {
                queue.translate(item, chapter, options, text, position) { result ->
                    withContext(Dispatchers.Main) {
                        translated = result.saved
                        glossary = result.glossary
                        language = result.language
                        busy = !result.waiting
                        fallback = result.fallback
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
                    active = readingAhead && problem == null
                }
            }
        }
    }
}
