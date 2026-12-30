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
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Retro analog motorcycle speedometer inspired by classic RX100-style gauges:
 * black dial, cream markings, sweep needle, chrome bezel and target marker.
 */
class SpeedGaugeView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private val bezelOuter = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val bezelInner = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val face = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val faceSheen = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val tickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.BUTT }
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
    private val needleTailPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val hubPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val hubRing = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val targetPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val windowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val windowBorder = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val digitalPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("monospace", Typeface.BOLD)
    }
    private val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
    }

    private val arc = RectF()
    private val needlePath = Path()
    private val tailPath = Path()
    private val markerPath = Path()

    private var speedKmh = 0.0
    private var targetKmh: Int? = null
    private var maxScale = 180
    private var captionText = "KM/H"
    private var subText = ""

    private val dialDark = Color.rgb(20, 24, 24)
    private val dialMid = Color.rgb(38, 44, 44)
    private val cream = Color.rgb(244, 236, 214)
    private val creamDim = Color.rgb(190, 182, 160)
    private val amber = Color.rgb(255, 176, 72)
    private val needleRed = Color.rgb(227, 52, 34)
    private val chromeLight = Color.rgb(235, 238, 240)
    private val chromeDark = Color.rgb(110, 118, 124)

    fun setSpeed(kmh: Double, target: Int? = null, max: Int = 180, captionText: String = "KM/H", sub: String = "") {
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
        bezelOuter.shader = LinearGradient(
            cx, cy - outerR, cx, cy + outerR,
            chromeLight, chromeDark, Shader.TileMode.CLAMP
        )
        c.drawCircle(cx, cy, outerR, bezelOuter)

        bezelInner.shader = null
        bezelInner.color = Color.rgb(70, 76, 80)
        bezelInner.strokeWidth = size * 0.012f
        c.drawCircle(cx, cy, outerR - size * 0.018f, bezelInner)
        bezelInner.color = Color.rgb(170, 176, 180)
        bezelInner.strokeWidth = size * 0.004f
        c.drawCircle(cx, cy, outerR - size * 0.034f, bezelInner)

        // Dial face.
        val faceR = outerR - size * 0.045f
        face.shader = RadialGradient(
            cx, cy - faceR * 0.25f, faceR * 1.2f,
            intArrayOf(dialMid, dialDark, Color.rgb(10, 12, 12)),
            floatArrayOf(0f, 0.7f, 1f),
            Shader.TileMode.CLAMP
        )
        c.drawCircle(cx, cy, faceR, face)

        // Subtle top sheen.
        faceSheen.shader = LinearGradient(
            cx, cy - faceR, cx, cy,
            Color.argb(45, 255, 255, 255), Color.argb(0, 255, 255, 255),
            Shader.TileMode.CLAMP
        )
        c.drawCircle(cx, cy, faceR, faceSheen)

        val arcR = faceR * 0.78f
        arc.set(cx - arcR, cy - arcR, cx + arcR, cy + arcR)

        // Target marker behind ticks.
        val target = targetKmh
        if (target != null && target in 0..maxScale) {
            drawTarget(c, cx, cy, arcR, target, size)
        }

        drawTicksAndNumbers(c, cx, cy, arcR, size)

        // Branding / labels.
        labelPaint.color = cream
        labelPaint.textSize = size * 0.058f
        labelPaint.letterSpacing = 0.18f
        c.drawText("2STROKE", cx, cy - faceR * 0.42f, labelPaint)

        labelPaint.color = amber
        labelPaint.textSize = size * 0.034f
        labelPaint.letterSpacing = 0.12f
        c.drawText("AUTOMATIC SPEED TEST", cx, cy - faceR * 0.30f, labelPaint)

        labelPaint.color = creamDim
        labelPaint.textSize = size * 0.05f
        labelPaint.letterSpacing = 0.08f
        c.drawText(captionText, cx, cy + faceR * 0.54f, labelPaint)

        // Small digital window (odometer style) for exact speed.
        val winW = size * 0.28f
        val winH = size * 0.11f
        val winTop = cy + faceR * 0.18f
        windowPaint.color = Color.rgb(168, 176, 150)
        c.drawRoundRect(cx - winW / 2, winTop, cx + winW / 2, winTop + winH, size * 0.01f, size * 0.01f, windowPaint)
        windowBorder.color = Color.rgb(90, 96, 90)
        windowBorder.strokeWidth = size * 0.006f
        c.drawRoundRect(cx - winW / 2, winTop, cx + winW / 2, winTop + winH, size * 0.01f, size * 0.01f, windowBorder)
        digitalPaint.color = Color.rgb(28, 32, 24)
        digitalPaint.textSize = size * 0.072f
        c.drawText(speedKmh.roundToInt().toString().padStart(3, ' '), cx, winTop + winH * 0.72f, digitalPaint)

        if (subText.isNotEmpty()) {
            subPaint.color = amber
            subPaint.textSize = size * 0.042f
            c.drawText(subText, cx, cy + faceR * 0.78f, subPaint)
        }

        // Needle.
        val angle = Math.toRadians((START + SWEEP * (speedKmh / maxScale).coerceIn(0.0, 1.0)).toDouble())
        drawNeedle(c, cx, cy, arcR, angle, size)

        // Center hub.
        hubPaint.shader = RadialGradient(
            cx - size * 0.01f, cy - size * 0.01f, size * 0.07f,
            Color.rgb(210, 214, 216), Color.rgb(70, 76, 80), Shader.TileMode.CLAMP
        )
        c.drawCircle(cx, cy, size * 0.055f, hubPaint)
        hubRing.color = Color.rgb(45, 48, 50)
        hubRing.strokeWidth = size * 0.008f
        c.drawCircle(cx, cy, size * 0.055f, hubRing)
        hubPaint.shader = null
        hubPaint.color = Color.rgb(150, 154, 156)
        c.drawCircle(cx, cy, size * 0.018f, hubPaint)
    }

    private fun drawTicksAndNumbers(c: Canvas, cx: Float, cy: Float, r: Float, size: Float) {
        val majorEvery = when {
            maxScale <= 120 -> 10
            maxScale <= 180 -> 20
            else -> 20
        }
        val minorEvery = majorEvery / 2
        for (v in 0..maxScale step 2) {
            val isMajor = v % majorEvery == 0
            val isMid = !isMajor && v % minorEvery == 0
            val angle = Math.toRadians((START + SWEEP * v / maxScale.toFloat()).toDouble())
            val outer = r * 0.98f
            val inner = when {
                isMajor -> r * 0.78f
                isMid -> r * 0.86f
                else -> r * 0.91f
            }
            tickPaint.color = when {
                isMajor -> cream
                isMid -> creamDim
                else -> Color.rgb(140, 134, 120)
            }
            tickPaint.strokeWidth = when {
                isMajor -> size * 0.012f
                isMid -> size * 0.007f
                else -> size * 0.004f
            }
            c.drawLine(
                (cx + inner * cos(angle)).toFloat(), (cy + inner * sin(angle)).toFloat(),
                (cx + outer * cos(angle)).toFloat(), (cy + outer * sin(angle)).toFloat(),
                tickPaint
            )

            if (isMajor) {
                numberPaint.color = cream
                numberPaint.textSize = size * 0.082f
                val nr = r * 0.62f
                val x = (cx + nr * cos(angle)).toFloat()
                val y = (cy + nr * sin(angle)).toFloat() - (numberPaint.descent() + numberPaint.ascent()) / 2
                c.drawText(v.toString(), x, y, numberPaint)
            }
        }
    }

    private fun drawTarget(c: Canvas, cx: Float, cy: Float, r: Float, target: Int, size: Float) {
        val angle = Math.toRadians((START + SWEEP * target / maxScale.toFloat()).toDouble())
        val tipR = r * 1.0f
        val baseR = r * 1.12f
        val half = size * 0.022f
        val tx = cos(angle).toFloat()
        val ty = sin(angle).toFloat()
        val px = -ty
        val py = tx
        markerPath.reset()
        markerPath.moveTo(cx + tipR * tx, cy + tipR * ty)
        markerPath.lineTo(cx + baseR * tx + half * px, cy + baseR * ty + half * py)
        markerPath.lineTo(cx + baseR * tx - half * px, cy + baseR * ty - half * py)
        markerPath.close()
        targetPaint.color = needleRed
        c.drawPath(markerPath, targetPaint)

        // Thin red arc highlight up to target.
        targetPaint.style = Paint.Style.STROKE
        targetPaint.strokeWidth = size * 0.008f
        targetPaint.strokeCap = Paint.Cap.ROUND
        targetPaint.color = Color.argb(90, 227, 52, 34)
        c.drawArc(arc, START, SWEEP * target / maxScale.toFloat(), false, targetPaint)
        targetPaint.style = Paint.Style.FILL
    }

    private fun drawNeedle(c: Canvas, cx: Float, cy: Float, r: Float, angle: Double, size: Float) {
        val tipR = r * 0.92f
        val tailR = r * 0.18f
        val halfW = size * 0.018f
        val tailW = size * 0.028f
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

        tailPath.reset()
        tailPath.moveTo(cx - tailR * nx, cy - tailR * ny)
        tailPath.lineTo(cx + tailW * px, cy + tailW * py)
        tailPath.lineTo(cx - tailW * px, cy - tailW * py)
        tailPath.close()
        needleTailPaint.color = Color.rgb(120, 30, 24)
        c.drawPath(tailPath, needleTailPaint)
    }

    private companion object {
        const val START = 135f
        const val SWEEP = 270f
    }
}
