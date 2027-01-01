package eu.kanade.tachiyomi.ui.novel

import kotlinx.serialization.Serializable
import org.jsoup.Jsoup
import org.jsoup.parser.Parser
import java.io.File
import java.io.InputStream
import java.net.URLDecoder
import java.util.zip.ZipFile

@Serializable
internal data class Novel(
    val id: String,
    val title: String,
    val author: String,
    val language: String,
    val sections: List<String>,
)

internal const val MAX_UPLOAD = 128 * 1024 * 1024
private const val MAX_TEXT = 24 * 1024 * 1024
private const val MAX_SECTION = 48_000
private val headingPattern = Regex(
    """(?i)^(?:(?:chapter|part|book|volume|ch\.?|chương|chapitre|capítulo|kapitel)""" +
        """\s+[\p{L}\d]+|第.{1,12}[章节回話话巻]|(?:prologue|epilogue)\b).*""",
)

internal fun passages(text: String, limit: Int = 900): List<String> {
    require(limit >= 4)
    val result = mutableListOf<String>()
    for (line in text.lineSequence()) {
        val paragraph = line.trim()
        var start = 0
        while (start < paragraph.length) {
            var bytes = 0
            var end = start
            var sentence = start
            var space = start
            while (end < paragraph.length) {
                val cp = paragraph.codePointAt(end)
                bytes += when {
                    cp <= 127 -> 1
                    cp <= 2047 -> 2
                    cp <= 65535 -> 3
                    else -> 4
                }
                if (bytes > limit) break
                end += Character.charCount(cp)
                if (Character.isWhitespace(cp)) space = end
                if (cp.toChar() in ".!?。！？…") sentence = end
            }
            val cut = when {
                end == paragraph.length -> end
                sentence > start -> sentence
                space > start -> space
                else -> end
            }
            paragraph.substring(start, cut).trim().takeIf(String::isNotEmpty)?.let(result::add)
            start = cut
        }
    }
    return result
}

private class Sections(private val output: File) {
    val names = mutableListOf<String>()
    private val content = StringBuilder()
    private var heading = ""
    private var length = 0

    fun add(text: String, split: Boolean = false) {
        val line = text.trim()
        if (line.isEmpty()) return
        length += line.length
        require(length <= MAX_TEXT)
        val named = split && line.length <= 140 && headingPattern.matches(line)
        if (named) flush()
        if (named || heading.isEmpty()) heading = line.take(80)
        for (part in passages(line)) {
            if (content.length + part.length > MAX_SECTION) flush()
            if (heading.isEmpty()) heading = part.take(80)
            content.appendLine(part)
        }
    }

    fun flush() {
        if (content.isEmpty()) return
        require(names.size < 5000)
        File(output, "${names.size}.txt").writeText(content.toString())
        names += heading
        content.clear()
        heading = ""
    }
}

internal fun importNovel(input: File, title: String, id: String, output: File): Novel {
    val sections = Sections(output)
    var name = title
    var author = ""
    var language = ""
    val epub = input.inputStream().use { it.read() == 80 && it.read() == 75 }
    if (epub) {
        ZipFile(input).use { archive ->
            require(archive.size() <= 30_000)
            var budget = 64L * 1024 * 1024
            fun document(path: String, xml: Boolean = true): org.jsoup.nodes.Document {
                val entry = requireNotNull(archive.getEntry(path) ?: archive.getEntry(path.replace('/', '\\')))
                require(entry.size in 1..minOf(budget, 6_000_000L))
                budget -= entry.size
                val bytes = archive.getInputStream(entry).use { it.bounded(entry.size.toInt()) }
                val parser = if (xml) Parser.xmlParser() else Parser.htmlParser()
                return Jsoup.parse(bytes.inputStream(), null, "", parser)
            }
            val opf = document("META-INF/container.xml").selectFirst("rootfile")?.attr("full-path")
            require(!opf.isNullOrBlank())
            val pkg = document(opf)
            fun metadata(key: String) = pkg.getElementsByTag("metadata").first()?.children()
                ?.firstOrNull { it.tagName().substringAfter(':') == key }?.text().orEmpty()
            name = metadata("title").take(300).ifBlank { title }
            author = metadata("creator").take(200)
            language = metadata("language").trim().take(24)
            val items = pkg.select("manifest > item").associateBy { it.attr("id") }
            val font = File(output, "embedded.font")
            try {
                archive.extractBookFont(opf, items.values.map { it.attr("href") to it.attr("media-type") }, font)
            } catch (_: Exception) {
                font.delete()
            }
            for (ref in pkg.select("spine > itemref")) {
                val item = items[ref.attr("idref")] ?: continue
                if (item.attr("media-type") !in listOf("application/xhtml+xml", "text/html")) continue
                if ("nav" in item.attr("properties").split(' ')) continue
                val href = item.attr("href").substringBefore('#')
                val path = resolveChapter(opf, href)
                val page = document(path, xml = false)
                val body = page.body()
                body.select("script,style,nav,rt,rp,svg,aside[hidden],[hidden]").remove()
                body.select("br").forEach { it.after(org.jsoup.nodes.TextNode("\n")) }
                body.select("p,div,li,section,blockquote,h1,h2,h3,h4,h5,h6,pre,hr").forEach {
                    it.before(org.jsoup.nodes.TextNode("\n"))
                    it.after(org.jsoup.nodes.TextNode("\n"))
                }
                body.wholeText().lineSequence().forEach { sections.add(it) }
                sections.flush()
            }
        }
    } else {
        require(input.length() in 1..MAX_TEXT.toLong())
        val data = input.readBytes()
        val charset = when (data.take(2)) {
            listOf((-1).toByte(), (-2).toByte()) -> Charsets.UTF_16LE
            listOf((-2).toByte(), (-1).toByte()) -> Charsets.UTF_16BE
            else -> Charsets.UTF_8
        }
        val text = charset.newDecoder().decode(java.nio.ByteBuffer.wrap(data)).toString().removePrefix("\uFEFF")
        require('\u0000' !in text)
        text.lineSequence().forEach { sections.add(it, split = true) }
        sections.flush()
    }
    require(sections.names.isNotEmpty())
    return Novel(id, name, author, language, sections.names)
}

internal fun InputStream.bounded(size: Int): ByteArray {
    val bytes = ByteArray(size)
    var offset = 0
    while (offset < size) {
        val count = read(bytes, offset, size - offset)
        require(count > 0)
        offset += count
    }
    require(read() == -1)
    return bytes
}

internal fun resolveChapter(opf: String, href: String): String {
    val path = URLDecoder.decode(href.replace("+", "%2B"), "UTF-8").replace('\\', '/')
    val parts = mutableListOf<String>()
    val base = if (path.startsWith('/')) "" else opf.substringBeforeLast('/', "")
    for (part in "$base/$path".split('/')) {
        when (part) {
            "", "." -> Unit
            ".." -> parts.removeAt(parts.lastIndex)
            else -> parts += part
        }
    }
    return parts.joinToString("/")
}
