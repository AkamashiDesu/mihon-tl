package eu.kanade.tachiyomi.ui.reader.translation

import android.graphics.Bitmap
import android.graphics.Color
import androidx.core.graphics.get
import kotlin.math.abs

// Estimate the paper from the perimeter, where there is less ink. Grow into flat space only.
internal fun Bitmap.letteringArea(block: DialogueBlock): DialogueBlock {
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
    return block.copy(box = area, background = paper)
}
