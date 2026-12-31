package eu.kanade.tachiyomi.ui.novel

import android.content.Context
import eu.kanade.tachiyomi.ui.reader.translation.BatchProgress
import eu.kanade.tachiyomi.ui.reader.translation.BatchQueue
import eu.kanade.tachiyomi.ui.reader.translation.Provider
import eu.kanade.tachiyomi.ui.reader.translation.TranslationMode
import eu.kanade.tachiyomi.ui.reader.translation.TranslationOptions
import eu.kanade.tachiyomi.ui.reader.translation.TranslationSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable

@Serializable
internal data class NovelSection(val bookId: String, val index: Int)

internal fun Novel.sectionsAhead(index: Int, count: Int) =
    sections.indices.asSequence().drop(index + 1).take(count.coerceIn(0, 50)).map { NovelSection(id, it) }.toList()

internal data class NovelResult(
    val section: NovelSection,
    val profile: String,
    val saved: Map<Int, String>,
    val glossary: NovelGlossary,
    val language: String,
    val fallback: Provider? = null,
    val waiting: Boolean = false,
)

internal class NovelQueue(
    context: Context,
    scope: CoroutineScope,
    private val settings: TranslationSettings,
) {
    val shelf = NovelShelf(context)
    private val gate = Mutex()
    private var revision = 0L
    private val updates = MutableStateFlow<NovelResult?>(null)
    val latest = updates.asStateFlow()
    val jobs = BatchQueue(
        context,
        scope,
        NovelSection.serializer(),
        novel = true,
        options = {
            settings.options.filterNotNull().first()
            settings.novel.value
        },
        profile = { it.novelProfile() },
    ) { item, options, report ->
        val book = shelf.find(item.bookId)
        val text = shelf.lines(book, item.index)
        val title = "${book.title} · ${book.sections[item.index]}"
        translate(book, item.index, options.copy(mode = TranslationMode.CHAPTER), text, MutableStateFlow(0)) {
            updates.value = it
            report(BatchProgress(title, it.saved.size, text.size))
        }
    }

    suspend fun restore(book: Novel, index: Int, options: TranslationOptions, text: List<String>) =
        withContext(Dispatchers.IO) {
            val profile = options.novelProfile()
            val stored = shelf.cached(book, index, profile)
            val terms = shelf.glossary(book, options.target)
            val saved = terms.review(text, stored, options.prompt)
            NovelResult(NovelSection(book.id, index), profile, saved, terms, book.language)
        }

    suspend fun editGlossary(book: Novel, target: String, original: NovelGlossary, changes: NovelGlossary) =
        withContext(Dispatchers.IO) {
            gate.withLock {
                // Keep terms learned in the background while the editor was open.
                val learned = shelf.glossary(book, target).terms - original.terms.keys - changes.ignored
                shelf.saveGlossary(book, target, changes.copy(terms = learned + changes.terms))
                revision += 1
            }
        }

    suspend fun translate(
        book: Novel,
        section: Int,
        options: TranslationOptions,
        text: List<String>,
        position: StateFlow<Int>,
        report: suspend (NovelResult) -> Unit,
    ) = withContext(Dispatchers.IO) {
        require(text.isNotEmpty())
        var version: Long
        var result = gate.withLock {
            version = revision
            restore(book, section, options, text)
        }
        report(result)
        if (result.saved.size == text.size) return@withContext
        val source = if (options.source == "auto") {
            novelLanguage(book.language, text.take(10).joinToString(" ").take(1000))
        } else {
            options.source
        }
        NovelTranslator(settings, options, source).use { translator ->
            while (result.saved.size < text.size) {
                currentCoroutineContext().ensureActive()
                // Share one request at a time with the reader. Never hold the lock while waiting for a scroll.
                gate.withLock {
                    if (version != revision) {
                        result = restore(book, section, options, text)
                        version = revision
                    }
                    val from = position.value
                    val index = nextPassage(text.size, from, options.mode, result.saved.keys)
                    if (index == null) {
                        result = result.copy(waiting = true)
                    } else {
                        val group = nextGroup(text, index, from, options, result.saved.keys)
                        val (engine, replies) = translator.translate(group, result.glossary)
                        currentCoroutineContext().ensureActive()
                        val saved = result.saved + replies.indices.associate { index + it to replies[it] }
                        val learned = replies.indices.fold(result.glossary) { terms, offset ->
                            terms.learn(group[offset], replies[offset])
                        }
                        revision++
                        version = revision
                        if (learned !== result.glossary) shelf.saveGlossary(book, options.target, learned)
                        shelf.save(book, section, result.profile, saved)
                        result = result.copy(
                            saved = saved,
                            glossary = learned,
                            language = source,
                            fallback = engine.takeIf { it != options.primary } ?: result.fallback,
                            waiting = false,
                        )
                    }
                }
                report(result)
                if (result.waiting && result.saved.size < text.size) {
                    position.first { nextPassage(text.size, it, options.mode, result.saved.keys) != null }
                }
            }
        }
    }
}
