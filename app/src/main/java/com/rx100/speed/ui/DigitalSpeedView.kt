package com.rx100.speed.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.View
import kotlin.math.min

/** Clean digital speedometer panel: large readable digits, KM/H and a target progress bar. */
class DigitalSpeedView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val numberPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        textAlign = Paint.Align.CENTER
        textSize = 1f // set in onDraw via measured width
        typeface = Typeface.create("monospace", Typeface.BOLD)
    }
    private val unitPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
    }
    private val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
    }
    private val barTrack = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val barFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val targetRed = Color.rgb(232, 52, 34)

    private var speedKmh = 0.0
    private var targetKmh: Int? = null
    private var maxScale = 180
    private var captionText = "KM/H"
    private var subText = ""

    fun setSpeed(
        kmh: Double,
        target: Int? = null,
        max: Int = 180,
        captionText: String = "KM/H",
        sub: String = ""
    ) {
        speedKmh = kmh.coerceIn(0.0, max.toDouble())
        targetKmh = target
        maxScale = max
        this.captionText = captionText
        subText = sub
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val h = MeasureSpec.getSize(heightMeasureSpec)
        setMeasuredDimension(w, min(h, (w * 0.92f).toInt()))
    }

    override fun onDraw(c: Canvas) {
        super.onDraw(c)
        val w = width.toFloat()
        val h = height.toFloat()
        val pad = w * 0.055f

        // Instrument bezel + dark face.
        borderPaint.strokeWidth = w * 0.014f
        borderPaint.shader = LinearGradient(0f, 0f, 0f, h, Color.rgb(235, 238, 240), Color.rgb(104, 112, 118), Shader.TileMode.CLAMP)
        c.drawRoundRect(pad * 0.6f, pad * 0.6f, w - pad * 0.6f, h - pad * 0.6f, w * 0.06f, w * 0.06f, borderPaint)
        bgPaint.color = Color.rgb(16, 20, 21)
        c.drawRoundRect(pad, pad, w - pad, h - pad, w * 0.045f, w * 0.045f, bgPaint)

        // Large speed digits.
        val text = speedKmh.toInt().toString()
        var size = w * 0.34f
        numberPaint.textSize = size
        val maxWidth = w - pad * 2.4f
        while (numberPaint.measureText(text) > maxWidth && size > w * 0.14f) {
            size *= 0.92f
            numberPaint.textSize = size
        }
        numberPaint.color = Color.rgb(248, 240, 220)
        val baseline = h * 0.52f
        c.drawText(text, w / 2f, baseline, numberPaint)

        unitPaint.color = Color.rgb(255, 174, 76)
        unitPaint.textSize = w * 0.062f
        unitPaint.letterSpacing = 0.20f
        c.drawText(captionText, w / 2f, h * 0.63f, unitPaint)

        // Progress bar with target marker.
        val barL = pad * 1.6f
        val barR = w - pad * 1.6f
        val barY = h * 0.75f
        val barH = h * 0.022f
        barTrack.color = Color.rgb(58, 66, 68)
        c.drawRoundRect(barL, barY, barR, barY + barH, barH / 2, barH / 2, barTrack)
        val fraction = (speedKmh / maxScale).toFloat().coerceIn(0f, 1f)
        if (fraction > 0.003f) {
            barFill.color = targetRed
            c.drawRoundRect(barL, barY, barL + (barR - barL) * fraction, barY + barH, barH / 2, barH / 2, barFill)
        }
        targetKmh?.takeIf { it in 0..maxScale }?.let { target ->
            val tx = barL + (barR - barL) * (target / maxScale.toFloat())
            targetPaintVertical(c, tx, barY, barH, w)
        }

        if (subText.isNotEmpty()) {
            subPaint.color = Color.rgb(190, 196, 192)
            subPaint.textSize = w * 0.044f
            subPaint.letterSpacing = 0.08f
            c.drawText(subText, w / 2f, h * 0.88f, subPaint)
        }
    }

    private fun targetPaintVertical(c: Canvas, x: Float, barY: Float, barH: Float, w: Float) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = Color.rgb(248, 240, 220)
        }
        val half = w * 0.008f
        val top = barY - barH * 1.2f
        c.drawRect(x - half, top, x + half, barY + barH * 2.2f, p)
    }
}
