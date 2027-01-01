package com.rx100.speed.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.View

/** Slim rounded progress bar used for the GPS warm-up gate. */
class LineBarView(context: Context) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val rect = RectF()
    private var fraction = 0.0
    private var fill = Palette.green
    private var track = Palette.surfaceAlt

    fun set(value: Double, color: Int = Palette.green) {
        val f = value.coerceIn(0.0, 1.0)
        if (f == fraction && color == fill) return
        fraction = f
        fill = color
        invalidate()
    }

    fun refreshColors() {
        track = Palette.surfaceAlt
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val h = height.toFloat()
        val w = width.toFloat()
        val r = h / 2f
        rect.set(0f, 0f, w, h)
        paint.color = track
        canvas.drawRoundRect(rect, r, r, paint)
        if (fraction > 0.001) {
            rect.set(0f, 0f, (w * fraction.toFloat()).coerceAtLeast(h), h)
            paint.color = fill
            canvas.drawRoundRect(rect, r, r, paint)
        }
    }
}
