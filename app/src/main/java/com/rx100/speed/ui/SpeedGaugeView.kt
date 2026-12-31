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
 * Yamaha RX100-style analog speedometer: 0-120 km/h black dial, cream numerals,
 * red needle, chrome bezel, and a small red target marker.
 */
class SpeedGaugeView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private val bezel = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val face = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val tickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val numberPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
    }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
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
    private var maxScale = 120
    private var captionText = "km/h"

    private val dialDark = Color.rgb(14, 16, 16)
    private val dialMid = Color.rgb(34, 38, 38)
    private val cream = Color.rgb(246, 238, 214)
    private val needleRed = Color.rgb(220, 44, 32)
    private val chromeLight = Color.rgb(236, 238, 240)
    private val chromeDark = Color.rgb(96, 104, 110)

    fun setSpeed(
        kmh: Double,
        target: Int? = null,
        max: Int = 120,
        captionText: String = "km/h",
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
        rim.color = Color.rgb(70, 76, 80)
        rim.strokeWidth = size * 0.012f
        c.drawCircle(cx, cy, outerR - size * 0.018f, rim)
        rim.color = Color.rgb(185, 190, 194)
        rim.strokeWidth = size * 0.004f
        c.drawCircle(cx, cy, outerR - size * 0.034f, rim)

        // Dial face.
        val faceR = outerR - size * 0.046f
        face.shader = RadialGradient(
            cx, cy - faceR * 0.22f, faceR * 1.15f,
            intArrayOf(dialMid, dialDark, Color.rgb(6, 8, 8)),
            floatArrayOf(0f, 0.72f, 1f),
            Shader.TileMode.CLAMP
        )
        c.drawCircle(cx, cy, faceR, face)

        val arcR = faceR * 0.80f
        drawTarget(c, cx, cy, arcR, size)
        drawScale(c, cx, cy, arcR, size)

        // RX100-style labels.
        labelPaint.color = cream
        labelPaint.textSize = size * 0.058f
        labelPaint.letterSpacing = 0.18f
        c.drawText("YAMAHA", cx, cy - faceR * 0.28f, labelPaint)
        labelPaint.textSize = size * 0.048f
        labelPaint.letterSpacing = 0.10f
        c.drawText(captionText, cx, cy + faceR * 0.56f, labelPaint)

        // Needle.
        val angle = Math.toRadians((START + SWEEP * (speedKmh / maxScale).coerceIn(0.0, 1.0)).toDouble())
        drawNeedle(c, cx, cy, arcR, angle, size)

        // Centre hub.
        hubPaint.shader = RadialGradient(
            cx - size * 0.01f, cy - size * 0.01f, size * 0.06f,
            Color.rgb(210, 214, 216), Color.rgb(60, 66, 70), Shader.TileMode.CLAMP
        )
        c.drawCircle(cx, cy, size * 0.050f, hubPaint)
        hubRing.color = Color.rgb(36, 40, 42)
        hubRing.strokeWidth = size * 0.006f
        c.drawCircle(cx, cy, size * 0.050f, hubRing)
        hubPaint.shader = null
        hubPaint.color = Color.rgb(150, 154, 156)
        c.drawCircle(cx, cy, size * 0.014f, hubPaint)
    }

    private val majorStep: Int get() = if (maxScale <= 140) 20 else 40
    private val minorStep: Int get() = if (maxScale <= 140) 10 else 20

    private fun drawScale(c: Canvas, cx: Float, cy: Float, r: Float, size: Float) {
        // Minor ticks (10 km/h for RX100-style 0-120).
        for (v in 0..maxScale step minorStep) {
            val major = v % majorStep == 0
            val angle = Math.toRadians((START + SWEEP * v / maxScale.toFloat()).toDouble())
            val outer = r * 0.98f
            val inner = if (major) r * 0.80f else r * 0.90f
            tickPaint.color = cream
            tickPaint.strokeWidth = if (major) size * 0.012f else size * 0.006f
            c.drawLine(
                (cx + inner * cos(angle)).toFloat(), (cy + inner * sin(angle)).toFloat(),
                (cx + outer * cos(angle)).toFloat(), (cy + outer * sin(angle)).toFloat(),
                tickPaint
            )
        }
        // Numerals only on majors: 0,20,40,60,80,100,120.
        for (v in 0..maxScale step majorStep) {
            val angle = Math.toRadians((START + SWEEP * v / maxScale.toFloat()).toDouble())
            numberPaint.color = cream
            numberPaint.textSize = size * 0.11f
            val nr = r * 0.62f
            val x = (cx + nr * cos(angle)).toFloat()
            val y = (cy + nr * sin(angle)).toFloat() - (numberPaint.descent() + numberPaint.ascent()) / 2
            c.drawText(v.toString(), x, y, numberPaint)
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
        val tipR = r * 1.01f
        val baseR = r * 1.12f
        val half = size * 0.018f
        markerPath.reset()
        markerPath.moveTo(cx + tipR * tx, cy + tipR * ty)
        markerPath.lineTo(cx + baseR * tx + half * px, cy + baseR * ty + half * py)
        markerPath.lineTo(cx + baseR * tx - half * px, cy + baseR * ty - half * py)
        markerPath.close()
        targetPaint.color = needleRed
        c.drawPath(markerPath, targetPaint)
    }

    private fun drawNeedle(c: Canvas, cx: Float, cy: Float, r: Float, angle: Double, size: Float) {
        val tipR = r * 0.90f
        val halfW = size * 0.016f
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
        needlePath.moveTo(cx - r * 0.18f * nx, cy - r * 0.18f * ny)
        needlePath.lineTo(cx + size * 0.024f * px, cy + size * 0.024f * py)
        needlePath.lineTo(cx - size * 0.024f * px, cy - size * 0.024f * py)
        needlePath.close()
        needlePaint.color = Color.rgb(120, 30, 24)
        c.drawPath(needlePath, needlePaint)
    }

    private companion object {
        // RX100-style sweep: starts lower-left and ends lower-right.
        const val START = 135f
        const val SWEEP = 270f
    }
}
