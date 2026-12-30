package com.rx100.speed.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.View
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * Clean retro RX100-style analog speedometer: chrome bezel, black dial, a few large cream
 * numerals, a red sweep needle and a small red target notch. No extra text inside the dial.
 */
class SpeedGaugeView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private val bezel = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val face = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val tickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val numberPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
    }
    private val unitPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
    }
    private val needlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val hubPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val hubRing = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val targetPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val markerPath = Path()
    private val needlePath = Path()

    private var speedKmh = 0.0
    private var targetKmh: Int? = null
    private var maxScale = 180
    private var captionText = "KM/H"

    private val dialDark = Color.rgb(18, 22, 23)
    private val dialMid = Color.rgb(36, 42, 43)
    private val cream = Color.rgb(248, 240, 220)
    private val needleRed = Color.rgb(232, 52, 34)
    private val chromeLight = Color.rgb(240, 242, 244)
    private val chromeDark = Color.rgb(104, 112, 118)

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
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val h = MeasureSpec.getSize(heightMeasureSpec)
        val size = min(w, if (MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.UNSPECIFIED) w else h)
        setMeasuredDimension(size, size)
    }

    override fun onDraw(c: Canvas) {
        super.onDraw(c)
        val size = min(width, height).toFloat()
        val cx = width / 2f
        val cy = height / 2f
        val outerR = size * 0.47f

        // Chrome bezel.
        bezel.shader = LinearGradient(cx, cy - outerR, cx, cy + outerR, chromeLight, chromeDark, Shader.TileMode.CLAMP)
        c.drawCircle(cx, cy, outerR, bezel)
        rim.color = Color.rgb(72, 78, 82)
        rim.strokeWidth = size * 0.012f
        c.drawCircle(cx, cy, outerR - size * 0.018f, rim)
        rim.color = Color.rgb(180, 186, 190)
        rim.strokeWidth = size * 0.004f
        c.drawCircle(cx, cy, outerR - size * 0.034f, rim)

        // Dial face.
        val faceR = outerR - size * 0.045f
        face.shader = RadialGradient(
            cx, cy - faceR * 0.25f, faceR * 1.2f,
            intArrayOf(dialMid, dialDark, Color.rgb(8, 10, 11)),
            floatArrayOf(0f, 0.7f, 1f),
            Shader.TileMode.CLAMP
        )
        c.drawCircle(cx, cy, faceR, face)

        val arcR = faceR * 0.78f

        drawTarget(c, cx, cy, arcR, size)
        drawScale(c, cx, cy, arcR, size)

        // Single small unit label at the bottom of the dial.
        unitPaint.color = cream
        unitPaint.textSize = size * 0.062f
        unitPaint.letterSpacing = 0.14f
        c.drawText(captionText, cx, cy + faceR * 0.60f, unitPaint)

        // Needle.
        val angle = Math.toRadians((START + SWEEP * (speedKmh / maxScale).coerceIn(0.0, 1.0)).toDouble())
        drawNeedle(c, cx, cy, arcR, angle, size)

        // Centre hub.
        hubPaint.shader = RadialGradient(
            cx - size * 0.01f, cy - size * 0.01f, size * 0.065f,
            Color.rgb(220, 224, 226), Color.rgb(70, 76, 80), Shader.TileMode.CLAMP
        )
        c.drawCircle(cx, cy, size * 0.052f, hubPaint)
        hubRing.color = Color.rgb(42, 46, 48)
        hubRing.strokeWidth = size * 0.007f
        c.drawCircle(cx, cy, size * 0.052f, hubRing)
        hubPaint.shader = null
        hubPaint.color = Color.rgb(160, 164, 166)
        c.drawCircle(cx, cy, size * 0.016f, hubPaint)
    }

    /** Seven evenly spaced, large numerals so every number is immediately legible. */
    private val majorStep: Int get() = if (maxScale <= 180) 30 else 40
    private val minorStep: Int get() = majorStep / 3

    private fun drawScale(c: Canvas, cx: Float, cy: Float, r: Float, size: Float) {
        for (v in 0..maxScale step minorStep) {
            val major = v % majorStep == 0
            val angle = Math.toRadians((START + SWEEP * v / maxScale.toFloat()).toDouble())
            val outer = r * 0.98f
            val inner = if (major) r * 0.82f else r * 0.90f
            tickPaint.color = if (major) cream else Color.rgb(150, 145, 132)
            tickPaint.strokeWidth = if (major) size * 0.013f else size * 0.006f
            c.drawLine(
                (cx + inner * cos(angle)).toFloat(), (cy + inner * sin(angle)).toFloat(),
                (cx + outer * cos(angle)).toFloat(), (cy + outer * sin(angle)).toFloat(),
                tickPaint
            )
            if (major) {
                numberPaint.color = cream
                numberPaint.textSize = size * 0.105f
                val nr = r * 0.63f
                val x = (cx + nr * cos(angle)).toFloat()
                val y = (cy + nr * sin(angle)).toFloat() - (numberPaint.descent() + numberPaint.ascent()) / 2
                c.drawText(v.toString(), x, y, numberPaint)
            }
        }
    }

    private fun drawTarget(c: Canvas, cx: Float, cy: Float, r: Float, size: Float) {
        val target = targetKmh ?: return
        if (target !in 0..maxScale) return
        val angle = Math.toRadians((START + SWEEP * target / maxScale.toFloat()).toDouble())
        val tx = cos(angle).toFloat()
        val ty = sin(angle).toFloat()
        val px = -ty
        val py = tx
        val tipR = r * 1.02f
        val baseR = r * 1.13f
        val half = size * 0.020f
        markerPath.reset()
        markerPath.moveTo(cx + tipR * tx, cy + tipR * ty)
        markerPath.lineTo(cx + baseR * tx + half * px, cy + baseR * ty + half * py)
        markerPath.lineTo(cx + baseR * tx - half * px, cy + baseR * ty - half * py)
        markerPath.close()
        targetPaint.color = needleRed
        c.drawPath(markerPath, targetPaint)
    }

    private fun drawNeedle(c: Canvas, cx: Float, cy: Float, r: Float, angle: Double, size: Float) {
        val tipR = r * 0.92f
        val halfW = size * 0.017f
        val nx = cos(angle).toFloat()
        val ny = sin(angle).toFloat()
        val px = -ny
        val py = nx
        needlePath.reset()
        needlePath.moveTo(cx + tipR * nx, cy + tipR * ny)
        needlePath.lineTo(cx + halfW * px, cy + halfW * py)
        needlePath.lineTo(cx - halfW * px, cy - halfW * py)
        needlePath.close()
        needlePaint.color = needleRed
        c.drawPath(needlePath, needlePaint)

        needlePath.reset()
        needlePath.moveTo(cx - r * 0.16f * nx, cy - r * 0.16f * ny)
        needlePath.lineTo(cx + size * 0.026f * px, cy + size * 0.026f * py)
        needlePath.lineTo(cx - size * 0.026f * px, cy - size * 0.026f * py)
        needlePath.close()
        needlePaint.color = Color.rgb(130, 34, 28)
        c.drawPath(needlePath, needlePaint)
    }

    private companion object {
        const val START = 135f
        const val SWEEP = 270f
    }
}
