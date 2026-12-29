package com.rx100.speed.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.SweepGradient
import android.util.AttributeSet
import android.view.View
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.roundToInt

/** Circular speedometer with a target-speed marker, drawn directly on Canvas. */
class SpeedGaugeView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private val track = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val progress = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val tick = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val number = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val caption = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val sub = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val marker = Paint(Paint.ANTI_ALIAS_FLAG)

    private val arc = RectF()
    private var speedKmh = 0.0
    private var targetKmh: Int? = null
    private var maxScale = 180
    private var captionText = "KM/H"
    private var subText = ""

    fun setSpeed(kmh: Double, target: Int? = null, max: Int = 180, captionText: String = "KM/H", sub: String = "") {
        speedKmh = kmh.coerceIn(0.0, max.toDouble())
        targetKmh = target
        maxScale = max
        this.captionText = captionText
        subText = sub
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val size = MeasureSpec.getSize(widthMeasureSpec)
        setMeasuredDimension(size, size)
    }

    override fun onDraw(c: Canvas) {
        super.onDraw(c)
        val w = width.toFloat()
        val h = height.toFloat()
        val cx = w / 2
        val cy = h / 2
        val pad = w * 0.08f
        val r = minOf(cx, cy) - pad
        arc.set(cx - r, cy - r, cx + r, cy + r)

        val stroke = (w * 0.065f).coerceIn(8f, 22f)
        track.color = Palette.surfaceAlt
        track.strokeWidth = stroke
        c.drawArc(arc, START, SWEEP, false, track)

        val fraction = (speedKmh / maxScale).toFloat().coerceIn(0f, 1f)
        if (fraction > 0.004f) {
            progress.shader = SweepGradient(
                cx, cy,
                intArrayOf(Palette.green, Palette.blue, Palette.orange, Palette.red),
                floatArrayOf(0f, 0.45f, 0.75f, 1f)
            )
            progress.strokeWidth = stroke
            c.drawArc(arc, START, SWEEP * fraction, false, progress)
        }

        // Tick marks around the outside of the arc.
        val steps = 10
        tick.color = Palette.muted
        tick.strokeWidth = 2f
        for (i in 0..steps) {
            val a = Math.toRadians((START + SWEEP * i / steps).toDouble())
            val major = i % 2 == 0
            val inner = r - stroke / 2 - (if (major) 8f else 4f)
            val outer = r - stroke / 2 - 1f
            c.drawLine(
                (cx + inner * cos(a)).toFloat(), (cy + inner * sin(a)).toFloat(),
                (cx + outer * cos(a)).toFloat(), (cy + outer * sin(a)).toFloat(),
                tick
            )
        }

        // Target marker: a contrasting notch on the scale.
        val target = targetKmh
        if (target != null && target in 1..maxScale) {
            val a = Math.toRadians((START + SWEEP * (target / maxScale.toFloat())).toDouble())
            marker.color = Palette.orange
            val p1 = r - stroke / 2 - 12f
            val p2 = r + stroke / 2 + 6f
            c.drawLine(
                (cx + p1 * cos(a)).toFloat(), (cy + p1 * sin(a)).toFloat(),
                (cx + p2 * cos(a)).toFloat(), (cy + p2 * sin(a)).toFloat(),
                marker.apply { this.strokeWidth = 4f; this.strokeCap = Paint.Cap.ROUND }
            )
        }

        number.color = Palette.ink
        number.textSize = w * 0.28f
        number.typeface = android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.BOLD)
        val shown = speedKmh.roundToInt().toString()
        val fm = number.fontMetrics
        val numberY = cy - (fm.ascent + fm.descent) / 2 - w * 0.03f
        c.drawText(shown, cx, numberY, number)

        caption.color = Palette.muted
        caption.textSize = w * 0.06f
        caption.letterSpacing = 0.14f
        c.drawText(captionText, cx, numberY + w * 0.18f, caption)

        if (subText.isNotEmpty()) {
            sub.color = Palette.orangeDark
            sub.textSize = w * 0.055f
            c.drawText(subText, cx, cy + r * 0.78f, sub)
        }
    }

    private companion object {
        const val START = 135f
        const val SWEEP = 270f
    }
}
