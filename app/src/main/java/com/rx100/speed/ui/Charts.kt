package com.rx100.speed.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.graphics.Typeface
import android.view.MotionEvent
import android.view.View
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.max

private fun niceTop(value: Double, step: Int) = max(step.toDouble(), ceil(value / step) * step)

/** Speed (km/h) against minutes since the ride started, with a shaded area. */
class SpeedChartView(context: Context) : View(context) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val d = resources.displayMetrics.density
    private var points: List<Pair<Float, Float>> = emptyList()

    /** [data] is (minutes, km/h) in time order. */
    fun setData(data: List<Pair<Float, Float>>) {
        // Keep the drawing light on long rides: the highest reading in each slice.
        points = if (data.size <= 600) data else {
            val per = (data.size + 599) / 600
            data.chunked(per).map { slice -> slice.maxByOrNull { it.second }!! }
        }
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val left = 34 * d
        val right = width - 8 * d
        val top = 10 * d
        val bottom = height - 22 * d
        p.typeface = Typeface.DEFAULT_BOLD
        p.textSize = 11 * d
        p.style = Paint.Style.FILL

        if (points.size < 2) {
            p.color = Palette.muted
            p.textAlign = Paint.Align.CENTER
            canvas.drawText("Not enough movement to draw a graph", width / 2f, height / 2f, p)
            return
        }
        val maxY = niceTop(points.maxOf { it.second }.toDouble(), 20).toFloat()
        val maxX = max(points.last().first, 0.1f)
        fun x(m: Float) = left + (right - left) * m / maxX
        fun y(v: Float) = bottom - (bottom - top) * v / maxY

        p.textAlign = Paint.Align.RIGHT
        for (i in 0..4) {
            val v = maxY * i / 4
            p.color = Palette.line
            p.strokeWidth = d
            canvas.drawLine(left, y(v), right, y(v), p)
            p.color = Palette.muted
            canvas.drawText(String.format(Locale.US, "%.0f", v), left - 5 * d, y(v) + 4 * d, p)
        }
        for (i in 0..4) {
            p.textAlign = when (i) { 0 -> Paint.Align.LEFT; 4 -> Paint.Align.RIGHT; else -> Paint.Align.CENTER }
            val m = maxX * i / 4
            val text = String.format(Locale.US, if (maxX < 8) "%.1f min" else "%.0f min", m)
            canvas.drawText(text, x(m), height - 6 * d, p)
        }

        val line = Path()
        val area = Path()
        var previous = -10f
        points.forEach { (m, v) ->
            if (m - previous > 1.5f) {
                line.moveTo(x(m), y(v))
                area.moveTo(x(m), bottom)
                area.lineTo(x(m), y(v))
            } else {
                line.lineTo(x(m), y(v))
                area.lineTo(x(m), y(v))
            }
            previous = m
        }
        area.lineTo(x(points.last().first), bottom)
        area.close()
        fill.shader = LinearGradient(0f, top, 0f, bottom, Palette.orange, android.graphics.Color.TRANSPARENT, Shader.TileMode.CLAMP)
        fill.alpha = 70
        canvas.drawPath(area, fill)
        p.style = Paint.Style.STROKE
        p.strokeWidth = 2.4f * d
        p.strokeJoin = Paint.Join.ROUND
        p.color = Palette.orange
        canvas.drawPath(line, p)
    }
}

/** Kilometres per day, week or month; tap a bar to select it. */
class BarChartView(context: Context, private val onSelect: (Int) -> Unit) : View(context) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val d = resources.displayMetrics.density
    private var values: List<Double> = emptyList()
    private var labels: List<String> = emptyList()
    private var selected = 0

    fun setData(km: List<Double>, names: List<String>, selectedIndex: Int) {
        values = km
        labels = names
        selected = selectedIndex
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (values.isEmpty()) return
        val slot = width / values.size.toFloat()
        val bottom = height - 20 * d
        val top = 22 * d
        val max = niceTop(values.maxOrNull() ?: 0.0, 5)
        p.style = Paint.Style.FILL
        p.typeface = Typeface.DEFAULT_BOLD
        p.textAlign = Paint.Align.CENTER
        values.forEachIndexed { i, v ->
            val h = (bottom - top) * (v / max).toFloat()
            val x = slot * i + slot * 0.16f
            p.color = if (i == selected) Palette.orange else Palette.blueSoft
            canvas.drawRoundRect(x, bottom - max(h, 2 * d), x + slot * 0.68f, bottom, 3 * d, 3 * d, p)
            p.textSize = 9 * d
            p.color = if (i == selected) Palette.orangeDark else Palette.muted
            // Label every other bar when they are narrow, always the selected one.
            if (values.size <= 8 || i == selected || (i - selected) % 2 == 0) {
                canvas.drawText(labels[i], slot * i + slot / 2, height - 6 * d, p)
            }
            if (i == selected) {
                p.textSize = 12 * d
                p.color = Palette.ink
                val text = String.format(Locale.US, "%.1f km", v)
                val half = p.measureText(text) / 2
                val centre = (slot * i + slot / 2).coerceIn(half, width - half)
                canvas.drawText(text, centre, bottom - h - 6 * d, p)
            }
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.action == MotionEvent.ACTION_UP && values.isNotEmpty()) {
            val index = (event.x / (width / values.size.toFloat())).toInt().coerceIn(0, values.size - 1)
            performClick()
            onSelect(index)
        }
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }
}
