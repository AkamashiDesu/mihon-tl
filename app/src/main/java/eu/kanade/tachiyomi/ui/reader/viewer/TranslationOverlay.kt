package eu.kanade.tachiyomi.ui.reader.viewer

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.text.LineBreaker
import android.os.Build
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.core.graphics.withSave
import eu.kanade.tachiyomi.ui.reader.translation.ComicFont
import eu.kanade.tachiyomi.ui.reader.translation.DialogueBlock
import eu.kanade.tachiyomi.ui.reader.translation.PageOverlay
import kotlin.math.roundToInt

/** Layout stays in original page pixels. Panning and zooming only change the canvas transform. */
internal class TranslationOverlay(
    private val page: PageOverlay,
    private val settings: DualPageSettings,
    private val leftFirst: Boolean,
    private val strip: Boolean,
) {
    private val background = Paint(Paint.ANTI_ALIAS_FLAG)
    private val lettering = page.regions.map { region ->
        lazy {
            val (layout, bounds) = region.typeset(page.font)
            Triple(layout, bounds, layout.fragmentsWords())
        }
    }

    private val targets = mutableListOf<Pair<RectF, String>>()

    fun expandedText(x: Float, y: Float): String? = targets.firstOrNull { it.first.contains(x, y) }?.second

    fun draw(
        canvas: Canvas,
        width: Float,
        height: Float,
        minimum: Float = 11f,
        transform: Matrix = Matrix(),
    ) = canvas.withSave {
        targets.clear()
        val mapping = Matrix(transform)
        val w = page.width.toFloat()
        val h = page.height.toFloat()
        if (width <= 0 || height <= 0) return@withSave
        clipRect(0f, 0f, width, height)
        when {
            w > h && settings.dualPageRotateToFit -> {
                scale(width / h, height / w)
                mapping.preScale(width / h, height / w)
                if (settings.dualPageRotateToFitInvert) {
                    translate(0f, w)
                    mapping.preTranslate(0f, w)
                    rotate(-90f)
                    mapping.preRotate(-90f)
                } else {
                    translate(h, 0f)
                    mapping.preTranslate(h, 0f)
                    rotate(90f)
                    mapping.preRotate(90f)
                }
                drawText(this, mapping, minimum)
            }
            w > h && settings.dualPageSplit -> {
                val half = (page.width / 2).toFloat()
                scale(width / half, height / if (strip) 2 * h else h)
                mapping.preScale(width / half, height / if (strip) 2 * h else h)
                fun side(left: Boolean) = withSave {
                    clipRect(0f, 0f, half, h)
                    if (!left) translate(half - w, 0f)
                    val sideMapping = Matrix(mapping)
                    if (!left) sideMapping.preTranslate(half - w, 0f)
                    drawText(this, sideMapping, minimum)
                }
                val left = leftFirst != settings.dualPageInvert
                side(left)
                if (strip) {
                    translate(0f, h)
                    mapping.preTranslate(0f, h)
                    side(!left)
                }
            }
            else -> {
                scale(width / w, height / h)
                mapping.preScale(width / w, height / h)
                drawText(this, mapping, minimum)
            }
        }
    }

    private fun drawText(canvas: Canvas, mapping: Matrix, minimum: Float) {
        val scale = mapping.mapRadius(1f)
        for (region in page.regions) {
            val box = region.box
            val radius = minOf(box.width, box.height) * 0.12f
            background.color = region.background
            canvas.drawRoundRect(
                box.left.toFloat(),
                box.top.toFloat(),
                box.right.toFloat(),
                box.bottom.toFloat(),
                radius,
                radius,
                background,
            )
        }
        page.regions.forEachIndexed { index, region ->
            val area = region.lettering ?: region.box
            canvas.withSave {
                translate(area.left.toFloat(), area.top.toFloat())
                val width = area.width.toFloat()
                val height = area.height.toFloat()
                if (!clipRect(0f, 0f, width, height)) return@withSave
                val (layout, bounds, fragmented) = lettering[index].value
                val factor = 0.94f * minOf(height / bounds.height(), width / bounds.width())
                translate(width / 2, height / 2)
                val size = layout.paint.textSize * factor * scale
                val cramped = width * scale < 4 * minimum && layout.lineCount >= 6 && region.text.any { it.isLatin() }
                if (size < minimum || fragmented || cramped) {
                    val hit = RectF(
                        area.left.toFloat(),
                        area.top.toFloat(),
                        area.right.toFloat(),
                        area.bottom.toFloat(),
                    )
                    mapping.mapRect(hit)
                    targets += hit to region.text
                    val radius = minOf(width * 0.45f, height * 0.45f, minimum * 1.4f / scale)
                    background.color = Color.rgb(0, 77, 91)
                    drawCircle(0f, 0f, radius, background)
                    background.color = Color.WHITE
                    background.strokeWidth = radius * 0.19f
                    drawLine(-radius / 2, 0f, radius / 2, 0f, background)
                    drawLine(0f, -radius / 2, 0f, radius / 2, background)
                    return@withSave
                }
                scale(factor, factor)
                translate(-bounds.centerX(), -bounds.centerY())
                layout.draw(this)
            }
        }
    }
}

private fun StaticLayout.fragmentsWords(): Boolean {
    var broken = 0
    for (line in 1 until lineCount) {
        val i = getLineStart(line)
        if (i in 1 until text.length && text[i - 1].isLatin() && text[i].isLatin()) broken++
    }
    return broken >= 2 || (broken == 1 && lineCount >= 6)
}

private fun Char.isLatin() = Character.UnicodeScript.of(code) == Character.UnicodeScript.LATIN

internal fun DialogueBlock.typeset(font: ComicFont): Pair<StaticLayout, RectF> {
    val selected = if (font == ComicFont.AUTO) style else font
    val paint = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        color = if (Color.luminance(background) > 0.18f) Color.BLACK else Color.WHITE
        typeface = selected.typeface()
    }
    val area = lettering ?: box
    // Lay out tiny OCR boxes at a higher resolution so rounding never forces a one-pixel font.
    val resolution = (160f / minOf(area.width, area.height)).coerceIn(1f, 32f)
    val width = (area.width * resolution).roundToInt()
    val height = (area.height * resolution).roundToInt()
    fun layout(size: Int): StaticLayout {
        paint.textSize = size.toFloat()
        return StaticLayout.Builder.obtain(text, 0, text.length, paint, width)
            .setAlignment(Layout.Alignment.ALIGN_CENTER)
            .setIncludePad(true)
            .setHyphenationFrequency(Layout.HYPHENATION_FREQUENCY_NONE)
            .apply {
                if (Build.VERSION.SDK_INT >= 29) setBreakStrategy(LineBreaker.BREAK_STRATEGY_BALANCED)
                if (Build.VERSION.SDK_INT >= 28) setUseLineSpacingFromFallbacks(true)
                if (Build.VERSION.SDK_INT >= 35) setUseBoundsForWidth(true)
            }
            .build()
    }
    var low = 4
    var high = minOf(width, height)
    while (low < high) {
        val mid = low + (high - low + 1) / 2
        val measured = layout(mid)
        val fits = (0 until measured.lineCount).all { measured.getLineMax(it) <= width }
        if (fits && measured.height <= height && !measured.fragmentsWords()) {
            low = mid
        } else {
            high = mid - 1
        }
    }
    val result = layout(low)
    // Advance widths omit overhanging glyphs. Include their ink and any oversized unbreakable cluster.
    val bounds = RectF(0f, 0f, width.toFloat(), result.height.toFloat())
    val ink = Rect()
    for (line in 0 until result.lineCount) {
        paint.getTextBounds(text, result.getLineStart(line), result.getLineVisibleEnd(line), ink)
        val x = result.getLineLeft(line)
        val baseline = result.getLineBaseline(line)
        bounds.union(x + ink.left, (baseline + ink.top).toFloat())
        bounds.union(maxOf(result.getLineRight(line), x + ink.right), (baseline + ink.bottom).toFloat())
    }
    return result to bounds
}

internal fun ComicFont.typeface(): Typeface = when (this) {
    ComicFont.AUTO, ComicFont.CONDENSED -> Typeface.create("sans-serif-condensed", Typeface.BOLD)
    ComicFont.BOLD -> Typeface.DEFAULT_BOLD
    ComicFont.REGULAR -> Typeface.DEFAULT
    ComicFont.SERIF -> Typeface.SERIF
    ComicFont.CASUAL -> Typeface.create("casual", Typeface.NORMAL)
    ComicFont.MONO -> Typeface.MONOSPACE
}
