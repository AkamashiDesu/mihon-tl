package eu.kanade.tachiyomi.ui.reader.viewer

import android.graphics.Canvas
import android.graphics.Color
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
    private val lettering = page.regions.map { region -> lazy { region.typeset(page.font) } }

    fun draw(canvas: Canvas, width: Float, height: Float) = canvas.withSave {
        val w = page.width.toFloat()
        val h = page.height.toFloat()
        if (width <= 0 || height <= 0) return@withSave
        clipRect(0f, 0f, width, height)
        when {
            w > h && settings.dualPageRotateToFit -> {
                scale(width / h, height / w)
                if (settings.dualPageRotateToFitInvert) {
                    translate(0f, w)
                    rotate(-90f)
                } else {
                    translate(h, 0f)
                    rotate(90f)
                }
                drawText(this)
            }
            w > h && settings.dualPageSplit -> {
                val half = (page.width / 2).toFloat()
                scale(width / half, height / if (strip) 2 * h else h)
                fun side(left: Boolean) = withSave {
                    clipRect(0f, 0f, half, h)
                    if (!left) translate(half - w, 0f)
                    drawText(this)
                }
                val left = leftFirst != settings.dualPageInvert
                side(left)
                if (strip) {
                    translate(0f, h)
                    side(!left)
                }
            }
            else -> {
                scale(width / w, height / h)
                drawText(this)
            }
        }
    }

    private fun drawText(canvas: Canvas) {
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
                val (layout, bounds) = lettering[index].value
                val factor = 0.94f * minOf(height / bounds.height(), width / bounds.width())
                translate(width / 2, height / 2)
                scale(factor, factor)
                translate(-bounds.centerX(), -bounds.centerY())
                layout.draw(this)
            }
        }
    }
}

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
            .setHyphenationFrequency(Layout.HYPHENATION_FREQUENCY_NORMAL)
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
        if (measured.height <= height && (0 until measured.lineCount).all { measured.getLineMax(it) <= width }) {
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
