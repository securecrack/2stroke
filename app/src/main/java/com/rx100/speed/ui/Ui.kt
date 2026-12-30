package com.rx100.speed.ui

import android.content.Context
import android.graphics.Color
import android.graphics.PorterDuff
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

/** Outdoor-readable palette with an optional night theme. */
object Palette {
    var bg = Color.rgb(243, 247, 250)
    var surface = Color.WHITE
    var surfaceAlt = Color.rgb(234, 241, 246)
    var ink = Color.rgb(16, 36, 46)
    var muted = Color.rgb(87, 110, 123)
    var line = Color.rgb(218, 229, 236)

    var orange = Color.rgb(232, 89, 12)
    var orangeDark = Color.rgb(194, 74, 8)
    var orangeSoft = Color.rgb(255, 239, 227)

    var blue = Color.rgb(11, 104, 148)
    var blueSoft = Color.rgb(225, 242, 250)

    var green = Color.rgb(12, 112, 70)
    var greenSoft = Color.rgb(225, 245, 235)

    var red = Color.rgb(196, 38, 31)
    var redSoft = Color.rgb(252, 233, 231)

    var heroStart = Color.rgb(217, 83, 10)
    var heroEnd = Color.rgb(155, 52, 5)

    fun applyNight(night: Boolean) {
        if (night) {
            bg = Color.rgb(14, 23, 32)
            surface = Color.rgb(22, 35, 47)
            surfaceAlt = Color.rgb(30, 47, 62)
            ink = Color.rgb(242, 247, 250)
            muted = Color.rgb(157, 177, 190)
            line = Color.rgb(38, 58, 73)
            orange = Color.rgb(255, 138, 61)
            orangeDark = Color.rgb(255, 176, 122)
            orangeSoft = Color.rgb(58, 38, 24)
            blue = Color.rgb(102, 200, 245)
            blueSoft = Color.rgb(22, 49, 66)
            green = Color.rgb(91, 214, 154)
            greenSoft = Color.rgb(21, 55, 40)
            red = Color.rgb(255, 123, 114)
            redSoft = Color.rgb(62, 31, 29)
            heroStart = Color.rgb(194, 74, 8)
            heroEnd = Color.rgb(122, 43, 4)
        } else {
            bg = Color.rgb(243, 247, 250)
            surface = Color.WHITE
            surfaceAlt = Color.rgb(234, 241, 246)
            ink = Color.rgb(16, 36, 46)
            muted = Color.rgb(87, 110, 123)
            line = Color.rgb(218, 229, 236)
            orange = Color.rgb(232, 89, 12)
            orangeDark = Color.rgb(194, 74, 8)
            orangeSoft = Color.rgb(255, 239, 227)
            blue = Color.rgb(11, 104, 148)
            blueSoft = Color.rgb(225, 242, 250)
            green = Color.rgb(12, 112, 70)
            greenSoft = Color.rgb(225, 245, 235)
            red = Color.rgb(196, 38, 31)
            redSoft = Color.rgb(252, 233, 231)
            heroStart = Color.rgb(217, 83, 10)
            heroEnd = Color.rgb(155, 52, 5)
        }
    }
}

object Fmt {
    private val date = DateTimeFormatter.ofPattern("EEE, d MMM yyyy")
    private val time = DateTimeFormatter.ofPattern("h:mm a")
    private val dateTime = DateTimeFormatter.ofPattern("d MMM yyyy, h:mm:ss a")

    private fun zoned(ms: Long) = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault())

    fun date(d: LocalDate): String = d.format(date)
    fun time(ms: Long): String = zoned(ms).format(time)
    fun dateTime(ms: Long): String = zoned(ms).format(dateTime)
    fun km(metres: Double, digits: Int = 2): String = String.format(Locale.US, "%,.${digits}f", metres / 1000)
    fun kmh(metresPerSecond: Double): String = String.format(Locale.US, "%.1f", metresPerSecond * 3.6)

    fun duration(ms: Long): String {
        val s = ms / 1000
        return String.format(Locale.US, "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60)
    }

    fun shortDuration(ms: Long): String {
        val s = ms / 1000
        return String.format(Locale.US, "%d:%02d", s / 60, s % 60)
    }
}

/** Small helpers for building the screens in code with a consistent visual language. */
class Ui(val context: Context) {
    private val selectedState = java.util.WeakHashMap<TextView, Boolean>()

    fun dp(v: Int) = (v * context.resources.displayMetrics.density).roundToInt()

    fun label(
        value: String,
        size: Float = 15f,
        color: Int = Palette.ink,
        bold: Boolean = true,
        gravity: Int = Gravity.CENTER
    ) = TextView(context).apply {
        text = value
        textSize = size
        setTextColor(color)
        this.gravity = gravity
        typeface = Typeface.create("sans-serif", if (bold) Typeface.BOLD else Typeface.NORMAL)
        setPadding(dp(2), dp(3), dp(2), dp(3))
    }

    fun title(value: String, subtitle: String = "") = column().apply {
        addView(label(value, 22f, Palette.ink, gravity = Gravity.START))
        if (subtitle.isNotEmpty()) {
            addView(label(subtitle, 12f, Palette.muted, bold = false, gravity = Gravity.START))
        }
    }

    fun section(value: String) = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(2), dp(16), dp(2), dp(6))
        addView(View(context).apply {
            setBackgroundColor(Palette.orange)
            layoutParams = LinearLayout.LayoutParams(dp(4), dp(16))
        })
        addView(label(value, 12f, Palette.muted, gravity = Gravity.START).apply {
            setPadding(dp(8), 0, 0, 0)
            letterSpacing = 0.11f
        })
    }

    fun box(
        color: Int,
        radius: Int = 16,
        strokeColor: Int = Color.TRANSPARENT,
        strokePx: Int = 1
    ) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radius).toFloat()
        if (strokeColor != Color.TRANSPARENT) setStroke(dp(strokePx), strokeColor)
    }

    fun icon(res: Int, size: Int = 22, color: Int = Palette.ink) = ImageView(context).apply {
        setImageResource(res)
        setColorFilter(color, PorterDuff.Mode.SRC_IN)
        scaleType = ImageView.ScaleType.FIT_CENTER
        layoutParams = LinearLayout.LayoutParams(dp(size), dp(size))
    }

    fun button(
        value: String,
        background: Int = Palette.surface,
        textColor: Int = Palette.ink,
        size: Float = 15f,
        iconRes: Int? = null,
        action: () -> Unit
    ) = label(value, size, textColor).apply {
        this.background = box(background, 14, if (background == Palette.surface) Palette.line else Color.TRANSPARENT)
        minHeight = dp(52)
        elevation = 0f
        isClickable = true
        isFocusable = true
        if (iconRes != null) {
            compoundDrawablePadding = dp(8)
            setCompoundDrawablesWithIntrinsicBounds(iconRes, 0, 0, 0)
            compoundDrawables[0]?.setColorFilter(textColor, PorterDuff.Mode.SRC_IN)
        }
        setOnClickListener { action() }
    }

    /** A compact pill-shaped choice. */
    fun chip(value: String, selected: Boolean = false, iconRes: Int? = null, action: () -> Unit) =
        label(value, 13f, Palette.ink).apply {
            minHeight = dp(42)
            elevation = 0f
            isClickable = true
            isFocusable = true
            if (iconRes != null) {
                compoundDrawablePadding = dp(6)
                setCompoundDrawablesWithIntrinsicBounds(iconRes, 0, 0, 0)
            }
            setOnClickListener { action() }
            select(this, selected)
        }

    /** Recolours a chip or button made by [chip] / [button]. */
    fun select(view: TextView, selected: Boolean, iconRes: Int? = null) {
        if (selectedState[view] == selected) return
        selectedState[view] = selected
        view.background = box(
            if (selected) Palette.orange else Palette.surface,
            21,
            if (selected) Color.TRANSPARENT else Palette.line
        )
        val fg = if (selected) Color.WHITE else Palette.ink
        view.setTextColor(fg)
        view.compoundDrawables[0]?.setColorFilter(fg, PorterDuff.Mode.SRC_IN)
    }

    fun pill(value: String, bgColor: Int, foreground: Int) =
        label(value, 12f, foreground).apply {
            background = box(bgColor, 20)
            setPadding(dp(12), dp(6), dp(12), dp(6))
        }

    fun column() = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }

    fun row(vararg views: View) = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        views.forEach {
            addView(it, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                setMargins(dp(4), dp(4), dp(4), dp(4))
            })
        }
    }

    fun rowFixed(vararg views: View, height: Int) = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        views.forEach {
            addView(it, LinearLayout.LayoutParams(0, height, 1f).apply {
                setMargins(dp(4), dp(4), dp(4), dp(4))
            })
        }
    }

    fun card(color: Int = Palette.surface, radius: Int = 18, border: Boolean = true) = column().apply {
        background = box(color, radius, if (border) Palette.line else Color.TRANSPARENT)
        setPadding(dp(14), dp(12), dp(14), dp(12))
        elevation = 0f
    }

    /** A statistic tile; update it through [value]. */
    inner class Tile(val title: String, initial: String = "—", color: Int = Palette.surfaceAlt) {
        val value = label(initial, 22f, Palette.ink).apply {
            maxLines = 1
            setAutoSizeTextTypeUniformWithConfiguration(12, 24, 1, android.util.TypedValue.COMPLEX_UNIT_SP)
        }
        val view = column().apply {
            gravity = Gravity.CENTER
            background = box(color, 14)
            setPadding(dp(6), dp(10), dp(6), dp(10))
            addView(value, LinearLayout.LayoutParams(-1, dp(34)))
            addView(label(title, 10f, Palette.muted).apply {
                letterSpacing = 0.08f
                setPadding(dp(2), 0, dp(2), 0)
            })
        }
    }

    /** A full-width child with an optional gap above it. */
    fun add(parent: LinearLayout, child: View, top: Int = 0, height: Int = ViewGroup.LayoutParams.WRAP_CONTENT) {
        parent.addView(child, LinearLayout.LayoutParams(-1, height).apply { topMargin = dp(top) })
    }

    fun scroll(content: LinearLayout) = ScrollView(context).apply {
        isFillViewport = true
        setBackgroundColor(Palette.bg)
        content.setPadding(dp(14), dp(10), dp(14), dp(24))
        content.clipToPadding = false
        addView(content)
    }
}
