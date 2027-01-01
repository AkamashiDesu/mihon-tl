package eu.kanade.tachiyomi.ui.reader.translation

import kotlinx.serialization.Serializable
import kotlin.math.roundToInt

@Serializable
internal data class TextBox(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val width get() = right - left
    val height get() = bottom - top
    val centerY get() = top + height / 2

    fun intersects(other: TextBox) =
        left < other.right && right > other.left && top < other.bottom && bottom > other.top

    fun union(other: TextBox) = TextBox(
        minOf(left, other.left),
        minOf(top, other.top),
        maxOf(right, other.right),
        maxOf(bottom, other.bottom),
    )

    fun clipped(width: Int, height: Int) = TextBox(
        left.coerceAtLeast(0),
        top.coerceAtLeast(0),
        right.coerceAtMost(width),
        bottom.coerceAtMost(height),
    ).takeIf { it.width > 0 && it.height > 0 }

    fun toPage(tile: TextBox, bitmapWidth: Int, bitmapHeight: Int): TextBox {
        fun x(value: Int) = tile.left + (value * tile.width.toDouble() / bitmapWidth).roundToInt()
        fun y(value: Int) = tile.top + (value * tile.height.toDouble() / bitmapHeight).roundToInt()
        return TextBox(x(left), y(top), x(right), y(bottom))
    }
}

internal enum class ComicFont { AUTO, REGULAR, BOLD, CONDENSED, SERIF, CASUAL, MONO }

@Serializable
internal data class DialogueBlock(
    val text: String,
    val box: TextBox,
    val background: Int = -1,
    val style: ComicFont = ComicFont.CONDENSED,
    val lettering: TextBox? = null,
    @kotlinx.serialization.Transient val firstReading: String? = null,
)

@Serializable
internal data class PageOverlay(
    val width: Int,
    val height: Int,
    val regions: List<DialogueBlock>,
    val font: ComicFont = ComicFont.AUTO,
    val imported: Boolean = false,
)

internal fun readingOrder(
    blocks: List<DialogueBlock>,
    language: String,
    layout: ComicLayout,
): List<DialogueBlock> {
    val rtl = layout == ComicLayout.VERTICAL || (layout == ComicLayout.AUTO && language == "ja")
    val pending = blocks.sortedBy { it.box.top }
    val result = mutableListOf<DialogueBlock>()
    var start = 0
    while (start < pending.size) {
        val mid = pending[start].box.centerY
        var end = start + 1
        while (end < pending.size && pending[end].box.top <= mid) end++
        result += pending.subList(start, end).sortedBy { if (rtl) -it.box.right else it.box.left }
        start = end
    }
    return result
}

// Link adjacent lines only when they overlap across the writing axis and have similar lettering sizes.
internal fun groupLines(lines: List<DialogueBlock>, layout: ComicLayout, language: String): List<DialogueBlock> {
    val cjk = language == "ja" || language == "zh"
    val join = if (cjk) "" else " "
    val valid = lines.filter { it.text.any(Char::isLetterOrDigit) }
        .map { line -> line.copy(text = line.text.lines().joinToString(join) { it.trim() }) }
    if (layout == ComicLayout.VERTICAL) {
        // Some recognizers report upright kanji one glyph at a time. Assemble each column before sorting columns.
        val (glyphs, columns) = valid.partition { it.text.length == 1 }
        return mergeLines(columns + mergeLines(glyphs, columns = false, ""), columns = true, join)
    }
    if (layout == ComicLayout.AUTO && cjk) {
        val (columns, rows) = valid.partition { it.box.height > it.box.width }
        return mergeLines(columns, columns = true, join) + mergeLines(rows, columns = false, join)
    }
    return mergeLines(valid, columns = false, join)
}

private fun mergeLines(lines: List<DialogueBlock>, columns: Boolean, separator: String): List<DialogueBlock> {
    val ordered = if (columns) lines.sortedByDescending { it.box.right } else lines.sortedBy { it.box.top }
    val groups = mutableListOf<MutableList<DialogueBlock>>()
    for (line in ordered) {
        val group = groups.lastOrNull { it.last().box.adjacent(line.box, columns) }
            ?: mutableListOf<DialogueBlock>().also { groups += it }
        group += line
    }
    return groups.map { group ->
        DialogueBlock(group.joinToString(separator) { it.text }, group.map { it.box }.reduce(TextBox::union))
    }
}

private fun TextBox.adjacent(other: TextBox, columns: Boolean): Boolean {
    val size = if (columns) width else height
    val nextSize = if (columns) other.width else other.height
    val small = minOf(size, nextSize)
    if (small * 2 < maxOf(size, nextSize)) return false
    val gap = if (columns) {
        maxOf(left, other.left) - minOf(right, other.right)
    } else {
        maxOf(top, other.top) - minOf(bottom, other.bottom)
    }
    if (gap !in -small / 3..small * 2 / 3) return false
    val overlap = if (columns) {
        minOf(bottom, other.bottom) - maxOf(top, other.top)
    } else {
        minOf(right, other.right) - maxOf(left, other.left)
    }
    val span = if (columns) minOf(height, other.height) else minOf(width, other.width)
    return overlap * 2 >= span
}

// Only the tile containing a region's center owns it. The overlap gives the OCR room to read across seams.
internal fun tiles(width: Int, height: Int) = sequence {
    val step = 1792
    val overlap = 208
    for (top in 0 until height step step) {
        for (left in 0 until width step step) {
            val core = TextBox(left, top, minOf(left + step, width), minOf(top + step, height))
            val tile = TextBox(
                maxOf(0, left - overlap),
                maxOf(0, top - overlap),
                minOf(width, core.right + overlap),
                minOf(height, core.bottom + overlap),
            )
            yield(tile to core)
        }
    }
}
