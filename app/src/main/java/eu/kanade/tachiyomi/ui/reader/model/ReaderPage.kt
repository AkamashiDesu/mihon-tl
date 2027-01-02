package eu.kanade.tachiyomi.ui.reader.model

import eu.kanade.tachiyomi.source.model.Page
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import java.io.File
import java.io.InputStream

open class ReaderPage(
    @Suppress("OVERRIDE_DEPRECATION")
    override val index: Int,
    url: String = "",
    imageUrl: String? = null,
    musicKey: String? = null,
    var stream: (() -> InputStream)? = null,
) : Page(url, imageUrl, musicKey) {

    private val image = MutableStateFlow<File?>(null)
    private val sourcePage get() = (this as? InsertPage)?.parent ?: this
    internal val displayedImage get() = sourcePage.image.asStateFlow()
    internal val displayStatus get() = statusFlow.combine(sourcePage.image) { status, _ -> status }
    internal var renderedFile: File?
        get() = sourcePage.image.value
        set(value) {
            sourcePage.image.value = value
        }

    internal val displayStream: (() -> InputStream)?
        get() = renderedFile?.let { file ->
            { runCatching { file.inputStream() }.getOrElse { checkNotNull(stream)() } }
        }
            ?: stream

    val number: Int
        get() = index + 1

    open lateinit var chapter: ReaderChapter

    /** Set by a viewer before the download; filled during [Page.State.DownloadImage]. */
    @Volatile
    var downloadStream: DownloadStream? = null
}
