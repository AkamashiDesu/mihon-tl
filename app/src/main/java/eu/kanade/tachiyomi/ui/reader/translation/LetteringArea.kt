package eu.kanade.tachiyomi.ui.reader.translation

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import androidx.core.graphics.get
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.InputStream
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
    var paper = edge.sortedBy(Color::luminance)[edge.size / 2]
    fun matches(color: Int) = abs(Color.red(color) - Color.red(paper)) +
        abs(Color.green(color) - Color.green(paper)) + abs(Color.blue(color) - Color.blue(paper)) < 72
    if (edge.count(::matches) < edge.size * 0.65) {
        // Vertical strokes can occupy most of a tight OCR perimeter. Sample the two outer margins.
        if (box.height <= box.width * 2 || box.left < 3 || box.right + 3 >= width) return block
        val margins = buildList {
            for (y in box.top + box.height / 4 until box.bottom - box.height / 4 step maxOf(1, box.height / 40)) {
                add(this@letteringArea[box.left - 3, y])
                add(this@letteringArea[box.right + 2, y])
            }
        }
        if (margins.isEmpty() || margins.count { Color.luminance(it) > 0.9f } < margins.size * 0.9) return block
        paper = Color.WHITE
    }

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
    val lettering = if (box.height > box.width) widerInterior(area, ::matches) else null
    return block.copy(box = area, background = paper, style = style, lettering = lettering)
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

// The tips of an oval may touch the original column even when its middle has ample room.
// Keep the full erasure mask and look for a wider text rectangle in the blank middle.
private fun Bitmap.widerInterior(mask: TextBox, matches: (Int) -> Boolean): TextBox? {
    val reach = minOf(mask.height / 2, 512)
    val left = maxOf(0, mask.left - reach)
    val right = minOf(width, mask.right + reach)
    val row = IntArray(right - left)
    val clear = BooleanArray(row.size) { true }
    val fringe = (mask.width / 12).coerceIn(1, 4)
    var best = mask
    fun score(area: TextBox) = area.width.toDouble() * area.height * minOf(1.0, 1.5 * area.width / area.height)
    for (percent in listOf(42, 54, 64, 74, 84, 100)) {
        val trim = mask.height * (100 - percent) / 200
        val top = mask.top + trim
        val bottom = mask.bottom - trim
        for (y in top until bottom step maxOf(1, (bottom - top) / 64)) {
            getPixels(row, 0, row.size, left, y, row.size, 1)
            for (i in row.indices) {
                if (clear[i] && i + left !in mask.left until mask.right && !matches(row[i])) {
                    // Ignore a faint antialiased fringe, never a solid boundary or neighbouring ink.
                    val near = i + left in mask.left - fringe until mask.right + fringe
                    clear[i] = near && Color.luminance(row[i]) > 0.68f
                }
            }
        }
        var start = mask.left
        var end = mask.right
        while (start > left && clear[start - left - 1]) start--
        while (end < right && clear[end - left]) end++
        val inset = maxOf(1, mask.height / 40)
        val candidate = TextBox(minOf(mask.left, start + inset), top, maxOf(mask.right, end - inset), bottom)
        if (score(candidate) > score(best)) best = candidate
    }
    return best.takeIf { it != mask }
}

internal fun PageOverlay.matchesImage(imageWidth: Int, imageHeight: Int) =
    width == imageWidth && height == imageHeight

internal suspend fun PageOverlay.reflow(stream: (() -> InputStream)?): PageOverlay? {
    val fallback = takeUnless { imported }
    if (stream == null) return fallback
    val refitNeeded = width.toLong() * height in 1L..4_000_000L && regions.size <= 256 &&
        regions.any { it.needsReflow() }
    if (!refitNeeded && !imported) return this
    return withContext(Dispatchers.IO) {
        try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            stream().use { BitmapFactory.decodeStream(it, null, bounds) }
            if (!matchesImage(bounds.outWidth, bounds.outHeight)) return@withContext fallback
            if (!refitNeeded) return@withContext this@reflow
            val bitmap = stream().use { BitmapFactory.decodeStream(it) } ?: return@withContext this@reflow
            try {
                refit(bitmap)
            } finally {
                bitmap.recycle()
            }
        } catch (_: Exception) {
            fallback
        }
    }
}

private fun DialogueBlock.needsReflow(): Boolean {
    val current = lettering ?: box
    return box.height > box.width && (lettering == null || current.height > current.width * 2)
}

internal fun PageOverlay.refit(bitmap: Bitmap): PageOverlay {
    val occupied = regions.map { it.lettering ?: it.box }.toMutableList()
    return copy(
        regions = regions.mapIndexed { index, block ->
            if (!block.needsReflow()) return@mapIndexed block
            val area = bitmap.letteringArea(block).lettering ?: return@mapIndexed block
            if (area.width <= (block.lettering ?: block.box).width) return@mapIndexed block
            if (regions.indices.any { other ->
                    other != index && (area.intersects(regions[other].box) || area.intersects(occupied[other]))
                }
            ) {
                return@mapIndexed block
            }
            occupied[index] = area
            block.copy(lettering = area)
        },
    )
}
