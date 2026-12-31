package eu.kanade.tachiyomi.ui.reader.viewer

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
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
        page.regions.forEachIndexed { index, region ->
            val box = region.box
            canvas.withSave {
                translate(box.left.toFloat(), box.top.toFloat())
                val width = box.width.toFloat()
                val height = box.height.toFloat()
                if (!clipRect(0f, 0f, width, height)) return@withSave
                val radius = minOf(width, height) * 0.12f
                background.color = region.background
                drawRoundRect(0f, 0f, width, height, radius, radius, background)
                val layout = lettering[index].value
                val factor = minOf(1f, height / layout.height, width / layout.width)
                translate((width - layout.width * factor) / 2, (height - layout.height * factor) / 2)
                scale(factor, factor)
                layout.draw(this)
            }
        }
    }
}

private fun DialogueBlock.typeset(font: ComicFont): StaticLayout {
    val selected = if (font == ComicFont.AUTO) style else font
    val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = if (Color.luminance(background) > 0.18f) Color.BLACK else Color.WHITE
        typeface = selected.typeface()
    }
    val width = maxOf(1, (box.width * 0.94f).toInt())
    fun layout(size: Int): StaticLayout {
        paint.textSize = size.toFloat()
        return StaticLayout.Builder.obtain(text, 0, text.length, paint, width)
            .setAlignment(Layout.Alignment.ALIGN_CENTER)
            .apply {
                if (Build.VERSION.SDK_INT >= 29) setBreakStrategy(LineBreaker.BREAK_STRATEGY_BALANCED)
            }
            .setIncludePad(false)
            .build()
    }
    var low = 1
    var high = minOf(width, box.height)
    while (low < high) {
        val mid = low + (high - low + 1) / 2
        val measured = layout(mid)
        if (measured.height <= box.height * 0.94f && (0 until measured.lineCount).all {
                measured.getLineWidth(it) <= width
            }
        ) {
            low = mid
        } else {
            high = mid - 1
        }
    }
    return layout(low)
}

internal fun ComicFont.typeface(): Typeface = when (this) {
    ComicFont.AUTO, ComicFont.CONDENSED -> Typeface.create("sans-serif-condensed", Typeface.BOLD)
    ComicFont.BOLD -> Typeface.DEFAULT_BOLD
    ComicFont.REGULAR -> Typeface.DEFAULT
    ComicFont.SERIF -> Typeface.SERIF
    ComicFont.CASUAL -> Typeface.create("casual", Typeface.NORMAL)
    ComicFont.MONO -> Typeface.MONOSPACE
}
