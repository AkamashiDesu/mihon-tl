package eu.kanade.tachiyomi.ui.reader.viewer

import android.app.AlertDialog
import android.graphics.Matrix
import android.view.View
import android.view.ViewGroup
import android.widget.ScrollView
import android.widget.TextView

internal fun ViewGroup.showDialogue(x: Float, y: Float): Boolean {
    if (!isAttachedToWindow) return false
    for (index in childCount - 1 downTo 0) {
        val child = getChildAt(index)
        if (child.visibility != View.VISIBLE || child !is ViewGroup) continue
        val point = floatArrayOf(x + scrollX - child.left, y + scrollY - child.top)
        if (!child.matrix.isIdentity) {
            val inverse = Matrix()
            if (!child.matrix.invert(inverse)) continue
            inverse.mapPoints(point)
        }
        val (localX, localY) = point
        if (localX < 0 || localX >= child.width || localY < 0 || localY >= child.height) continue
        if (child is ReaderPageImageView) {
            val dialogue = child.translationOverlay?.expandedText(localX, localY) ?: continue
            val dialog = AlertDialog.Builder(context).setPositiveButton(android.R.string.ok, null).create()
            val content = TextView(dialog.context).apply {
                text = dialogue
                textSize = 20f
                setTextIsSelectable(true)
                val inset = (24 * resources.displayMetrics.density).toInt()
                setPadding(inset, inset, inset, inset)
            }
            dialog.setView(ScrollView(dialog.context).apply { addView(content) })
            dialog.show()
            return true
        }
        if (child.showDialogue(localX, localY)) return true
    }
    return false
}
