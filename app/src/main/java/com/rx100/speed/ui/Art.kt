package com.rx100.speed.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.view.View

/** Original "RX 100" tank-badge logo with vintage speed stripes. */
class LogoView(context: Context) : View(context) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val s = minOf(width / 170f, height / 64f)
        canvas.save()
        canvas.scale(s, s)
        p.style = Paint.Style.FILL
        p.color = Palette.orange
        canvas.drawRoundRect(2f, 2f, 168f, 62f, 31f, 31f, p)
        p.style = Paint.Style.STROKE
        p.strokeWidth = 2f
        p.color = Color.WHITE
        canvas.drawRoundRect(6f, 6f, 164f, 58f, 26f, 26f, p)
        p.style = Paint.Style.FILL
        p.textAlign = Paint.Align.CENTER
        p.typeface = Typeface.create("serif", Typeface.BOLD_ITALIC)
        p.textSize = 32f
        canvas.drawText("RX 100", 85f, 41f, p)
        p.color = Palette.blueSoft
        canvas.drawRect(36f, 47f, 134f, 49.5f, p)
        canvas.drawRect(48f, 52f, 122f, 53.5f, p)
        canvas.restore()
    }
}

/** Original vector-style two-stroke street bike illustration, drawn at runtime. */
class TwoStrokeArtView(context: Context) : View(context) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val dark = Color.rgb(32, 54, 64)
    private val metal = Color.rgb(115, 139, 146)

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val s = minOf(width / 360f, height / 116f)
        canvas.save()
        canvas.translate((width - 360f * s) / 2f, (height - 116f * s) / 2f)
        canvas.scale(s, s)

        p.style = Paint.Style.FILL
        p.color = Palette.blueSoft
        canvas.drawRoundRect(2f, 5f, 358f, 111f, 20f, 20f, p)

        // Spoked wheels.
        for (x in floatArrayOf(96f, 282f)) {
            p.style = Paint.Style.STROKE
            p.color = dark
            p.strokeWidth = 5f
            canvas.drawCircle(x, 78f, 25f, p)
            p.color = metal
            p.strokeWidth = 1.2f
            canvas.drawCircle(x, 78f, 20f, p)
            for (i in 0 until 8) {
                val a = Math.PI * i / 8
                val dx = (20 * Math.cos(a)).toFloat()
                val dy = (20 * Math.sin(a)).toFloat()
                canvas.drawLine(x - dx, 78f - dy, x + dx, 78f + dy, p)
            }
        }

        p.style = Paint.Style.STROKE
        p.strokeCap = Paint.Cap.ROUND
        p.color = dark
        p.strokeWidth = 5f
        val frame = Path().apply {
            moveTo(96f, 78f); lineTo(146f, 42f); lineTo(232f, 40f); lineTo(282f, 78f)
            moveTo(146f, 42f); lineTo(178f, 78f); lineTo(232f, 40f)
            moveTo(96f, 78f); lineTo(178f, 78f)
            moveTo(232f, 40f); lineTo(228f, 24f); lineTo(246f, 19f)
        }
        canvas.drawPath(frame, p)

        p.style = Paint.Style.FILL
        p.color = Palette.orange
        val tank = Path().apply {
            moveTo(160f, 42f); quadTo(184f, 18f, 222f, 34f); lineTo(226f, 45f)
            quadTo(196f, 56f, 166f, 50f); close()
        }
        canvas.drawPath(tank, p)
        p.color = Color.WHITE
        canvas.drawRect(172f, 40f, 216f, 43f, p)
        p.color = dark
        canvas.drawRoundRect(108f, 36f, 164f, 46f, 5f, 5f, p)
        p.color = Palette.orange
        canvas.drawRoundRect(98f, 45f, 128f, 53f, 4f, 4f, p)
        canvas.drawCircle(246f, 37f, 9f, p)
        p.color = Color.WHITE
        canvas.drawCircle(248f, 37f, 5f, p)

        // Finned two-stroke cylinder and chrome expansion exhaust.
        p.color = metal
        canvas.drawRoundRect(170f, 66f, 198f, 86f, 6f, 6f, p)
        for (i in 0..3) canvas.drawRect(172f - i, 52f + i * 4f, 196f + i, 54.5f + i * 4f, p)
        p.style = Paint.Style.STROKE
        p.strokeWidth = 6f
        val pipe = Path().apply { moveTo(196f, 62f); quadTo(212f, 90f, 176f, 92f); lineTo(70f, 88f) }
        canvas.drawPath(pipe, p)

        // Two-stroke smoke.
        p.style = Paint.Style.FILL
        p.color = Color.argb(120, 115, 139, 146)
        canvas.drawCircle(56f, 86f, 7f, p)
        canvas.drawCircle(40f, 80f, 9f, p)
        canvas.drawCircle(22f, 71f, 11f, p)

        p.color = dark
        p.textSize = 11f
        p.textAlign = Paint.Align.LEFT
        p.typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
        canvas.drawText("2-STROKE SPIRIT", 262f, 22f, p)
        canvas.restore()
    }
}
