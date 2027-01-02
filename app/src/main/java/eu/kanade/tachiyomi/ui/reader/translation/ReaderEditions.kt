package eu.kanade.tachiyomi.ui.reader.translation

import eu.kanade.tachiyomi.ui.reader.model.ReaderChapter
import eu.kanade.tachiyomi.ui.reader.model.ReaderPage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

/** Only the reader display changes. Original streams remain available for OCR, sharing and export. */
internal class ReaderEditions(private val translation: ReaderTranslation) {
    private var current: ReaderPage? = null
    private val mutable = MutableStateFlow<Boolean?>(null)
    val showing = mutable.asStateFlow()

    fun select(page: ReaderPage) {
        current = page
        mutable.value = page.chapter.renderedPages?.let { page.renderedFile != null }
        translation.select(page)
    }

    fun resolve(chapter: ReaderChapter, pages: List<ReaderPage>, files: List<File>?) {
        val selected = current ?: return
        if (selected.chapter !== chapter || chapter.pages !== pages) return
        if (files == null || files.size != pages.size || files.isEmpty()) {
            if (chapter.renderedPages != null) {
                clear(chapter)
                translation.restoreAgain(selected)
            }
            return
        }
        if (translation.live) return
        chapter.renderedPages = files
        display(chapter, files)
    }

    fun switch() {
        val chapter = current?.chapter ?: return
        val files = chapter.renderedPages ?: return
        chapter.prefersOriginal = !chapter.prefersOriginal
        display(chapter, files)
    }

    private fun display(chapter: ReaderChapter, files: List<File>) {
        translation.stop()
        val translated = !chapter.prefersOriginal
        chapter.pages?.forEachIndexed { i, page -> page.renderedFile = files[i].takeIf { translated } }
        mutable.value = translated
    }

    fun startLive(page: ReaderPage) {
        clear(page.chapter)
    }

    private fun clear(chapter: ReaderChapter) {
        chapter.renderedPages = null
        chapter.pages?.forEach { it.renderedFile = null }
        mutable.value = null
    }
}
