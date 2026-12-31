package eu.kanade.tachiyomi.ui.reader.translation

import android.graphics.Bitmap
import android.graphics.Color
import androidx.core.graphics.get
import kotlin.math.abs

// Estimate the paper from the perimeter, where there is less ink. Grow into flat space only.
internal fun Bitmap.letteringArea(block: DialogueBlock, lines: List<DialogueBlock> = listOf(block)): DialogueBlock {
    val box = block.box
    fun samples(area: TextBox): List<Int> = buildList {
        val dx = maxOf(1, area.width / 24)
        val dy = maxOf(1, area.height / 24)
        for (x in area.left until area.right step dx) {
            add(this@letteringArea[x, area.top])
            add(this@letteringArea[x, area.bottom - 1])
        }
        for (y in area.top until area.bottom step dy) {
            add(this@letteringArea[area.left, y])
            add(this@letteringArea[area.right - 1, y])
        }
    }

    val edge = samples(box)
    val paper = edge.sortedBy(Color::luminance)[edge.size / 2]
    fun matches(color: Int) = abs(Color.red(color) - Color.red(paper)) +
        abs(Color.green(color) - Color.green(paper)) + abs(Color.blue(color) - Color.blue(paper)) < 72
    if (edge.count(::matches) < edge.size * 0.65) return block

    var area = box
    val dx = maxOf(1, box.height / 36)
    val dy = maxOf(1, box.width / 48)
    for (step in 1..8) {
        val candidate = TextBox(
            box.left - step * dx,
            box.top - step * dy,
            box.right + step * dx,
            box.bottom + step * dy,
        ).clipped(width, height) ?: break
        val border = samples(candidate)
        if (border.count(::matches) < border.size * 0.95) break
        area = candidate
    }
    val style = estimateStyle(box, lines, paper)
    return block.copy(box = area, background = paper, style = style)
}

// OCR returns line geometry, but no reliable typeface. Bound the scan cost even for large panels.
private fun Bitmap.estimateStyle(box: TextBox, lines: List<DialogueBlock>, paper: Int): ComicFont {
    val light = Color.luminance(paper) > 0.18f
    var ink = 0
    var samples = 0
    for (y in box.top until box.bottom step maxOf(1, box.height / 48)) {
        for (x in box.left until box.right step maxOf(1, box.width / 48)) {
            val pixel = this[x, y]
            val brightness = (Color.red(pixel) + 2 * Color.green(pixel) + Color.blue(pixel)) / 4
            if (if (light) brightness < 112 else brightness > 160) ink++
            samples++
        }
    }
    val line = lines.filter { it.box.intersects(box) }.maxByOrNull { it.text.length }
    val narrow = line != null && line.text.length >= 3 && line.box.width >= line.box.height &&
        line.box.width < line.text.length * line.box.height * 0.48
    return when {
        ink == 0 || narrow -> ComicFont.CONDENSED
        ink > samples * 0.28 -> ComicFont.BOLD
        else -> ComicFont.REGULAR
    }
}
