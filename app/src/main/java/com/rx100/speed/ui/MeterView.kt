package com.rx100.speed.ui

import android.content.Context
import android.util.AttributeSet
import android.widget.FrameLayout

enum class MeterMode { ANALOG, DIGITAL }

/** Hosts either the retro analog dial or the clean digital speed display. */
class MeterView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : FrameLayout(context, attrs) {

    private val analog = SpeedGaugeView(context)
    private val digital = DigitalSpeedView(context)

    private var speed = 0.0
    private var target: Int? = null
    private var max = 180
    private var caption = "KM/H"
    private var sub = ""
    private var mode = MeterMode.ANALOG

    init {
        addView(analog, LayoutParams(-1, -1))
        addView(digital, LayoutParams(-1, -1))
        applyMode()
    }

    fun setMode(mode: MeterMode) {
        if (this.mode == mode) return
        this.mode = mode
        applyMode()
    }

    fun setSpeed(
        kmh: Double,
        target: Int? = null,
        max: Int = 180,
        captionText: String = "KM/H",
        sub: String = ""
    ) {
        speed = kmh; this.target = target; this.max = max; caption = captionText; this.sub = sub
        analog.setSpeed(kmh, target, max, captionText, sub)
        digital.setSpeed(kmh, target, max, captionText, sub)
    }

    private fun applyMode() {
        analog.visibility = if (mode == MeterMode.ANALOG) VISIBLE else GONE
        digital.visibility = if (mode == MeterMode.DIGITAL) VISIBLE else GONE
    }
}
