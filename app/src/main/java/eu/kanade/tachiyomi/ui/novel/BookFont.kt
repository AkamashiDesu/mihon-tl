package eu.kanade.tachiyomi.ui.novel

import java.io.File
import java.util.zip.ZipFile

private val faces = Regex("""(?i)@font-face\s*\{([^{}]*)\}""")
private val family = Regex("""(?i)font-family\s*:\s*["']?([^;"',}]+)""")
private val source = Regex("""(?i)url\(\s*["']?([^"')]+)""")
private val bodyStyle = Regex("""(?i)(?:^|[},])\s*(?:html|body|p)\s*\{([^{}]*)\}""")
private val variant = Regex("""(?i)font-(?:weight|style)\s*:\s*(?:bold|[6-9]00|italic|oblique)""")
private val fontTypes = setOf(
    "font/ttf",
    "font/otf",
    "application/font-sfnt",
    "application/vnd.ms-opentype",
    "application/x-font-ttf",
)

// The reader flattens the spine into paragraphs. Select a single regular text face for the book.
internal fun ZipFile.extractBookFont(opf: String, items: List<Pair<String, String>>, output: File) {
    if (getEntry("META-INF/encryption.xml") != null) return
    fun local(base: String, value: String): String? {
        if (value.isBlank() || ':' in value || value.startsWith("/") || '\\' in value) return null
        return runCatching { resolveChapter(base, value) }.getOrNull()
            ?.takeUnless { ':' in it || it.startsWith("/") }
    }
    val manifest = items.mapNotNull { (href, mime) -> local(opf, href)?.let { it to mime } }.toMap()
    val candidates = linkedMapOf<String, String>()
    var preferred: String? = null
    var budget = 512_000L
    for ((path, type) in manifest) {
        if (type != "text/css") continue
        val entry = getEntry(path) ?: continue
        if (entry.size !in 1..minOf(budget, 200_000L)) continue
        budget -= entry.size
        val css = getInputStream(entry).use { it.bounded(entry.size.toInt()).decodeToString() }
        fun name(rule: String) = family.find(rule)?.groupValues?.get(1)?.trim()?.lowercase()
        for (match in faces.findAll(css)) {
            val rule = match.groupValues[1]
            if (variant.containsMatchIn(rule)) continue
            val label = name(rule) ?: continue
            val href = source.find(rule)?.groupValues?.get(1)?.trim() ?: continue
            val file = local(path, href) ?: continue
            if (manifest[file] in fontTypes) candidates.putIfAbsent(label, file)
        }
        for (match in bodyStyle.findAll(css)) name(match.value)?.let { preferred = it }
    }
    val selected = preferred?.let { candidates[it] } ?: candidates.values.singleOrNull() ?: return
    val font = getEntry(selected) ?: return
    if (font.size !in 12L..8_000_000L) return
    val bytes = getInputStream(font).use { it.bounded(font.size.toInt()) }
    if (java.nio.ByteBuffer.wrap(bytes).int !in listOf(0x00010000, 0x4f54544f)) return
    output.writeBytes(bytes)
}
