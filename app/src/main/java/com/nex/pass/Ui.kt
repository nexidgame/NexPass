package com.nex.pass

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.View

fun Context.dp(v: Int): Int = (v * resources.displayMetrics.density + 0.5f).toInt()

fun roundRect(color: Int, radiusPx: Float, stroke: Int = 0, strokeW: Int = 0): GradientDrawable {
    val g = GradientDrawable()
    g.shape = GradientDrawable.RECTANGLE
    g.cornerRadius = radiusPx
    g.setColor(color)
    if (strokeW > 0) g.setStroke(strokeW, stroke)
    return g
}

fun oval(color: Int): GradientDrawable {
    val g = GradientDrawable()
    g.shape = GradientDrawable.OVAL
    g.setColor(color)
    return g
}

fun ripple(rippleColor: Int, content: android.graphics.drawable.Drawable): RippleDrawable =
    RippleDrawable(ColorStateList.valueOf(rippleColor), content, null)

/** Palet biru modern (tegas, tidak pucat) untuk mode terang & gelap. */
class Pal(val dark: Boolean) {
    private fun c(s: String) = Color.parseColor(s)
    val bg = c(if (dark) "#0A1228" else "#F2F5FF")
    val card = c(if (dark) "#131E3D" else "#FFFFFF")
    val field = c(if (dark) "#1B2A52" else "#EAF0FF")
    val line = c(if (dark) "#27386A" else "#D5E0FF")
    val text = c(if (dark) "#EAF0FF" else "#0D1B3E")
    val sub = c(if (dark) "#9FB0D8" else "#5B6B96")
    val primary = c(if (dark) "#3B7BFF" else "#1F5BFF")
    val primaryDeep = c(if (dark) "#1B3FA8" else "#1239B8")
    val headerA = c(if (dark) "#1F4BC9" else "#2F6BFF")
    val headerB = c(if (dark) "#10286F" else "#1239B8")
    val onPrimary = Color.WHITE
    val danger = c("#E5484D")
    val ripple = c(if (dark) "#33FFFFFF" else "#221F5BFF")
    val chip = c(if (dark) "#1B2A52" else "#E3EBFF")
    val gold = c("#FFC531")
}

class StrengthBar(ctx: Context) : View(ctx) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    var bits = 0.0
    var trackColor = Color.GRAY

    fun set(b: Double) {
        bits = b
        invalidate()
    }

    override fun onDraw(c: Canvas) {
        val r = height / 2f
        p.color = trackColor
        c.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), r, r, p)
        if (bits <= 0) return
        val w = maxOf(height.toFloat(), width * minOf(1.0, bits / 100.0).toFloat())
        p.color = Strength.color(bits)
        c.drawRoundRect(0f, 0f, w, height.toFloat(), r, r, p)
    }
}
