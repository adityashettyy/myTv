package com.mytv.tv

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.view.View

/**
 * myTv's own time bar, drawn over any site's video while the remote controls it (◀/▶ move the
 * video, OK pauses). The same on every site, because the sites' own bars need a mouse.
 */
class VideoBar(context: Context) : View(context) {
    /** Where the video is, its length (≤ 0 = live or unknown) and whether it's paused. */
    var pos = 0.0
    var dur = 0.0
    var paused = false

    /** While ◀/▶ is held: where the video will jump to on release, and the step in use. */
    var target: Double? = null
    var step = 0

    private val dp = resources.displayMetrics.density
    private val shade = Paint()
    private val track = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(90, 255, 255, 255) }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val mark = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(64, 196, 255) }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 22 * dp
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    private val hint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 20 * dp
        typeface = Typeface.DEFAULT_BOLD
        textAlign = Paint.Align.CENTER
    }
    private val bubble = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(230, 10, 24, 36) }
    private val icon = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val hideNow = Runnable { visibility = GONE }

    init {
        visibility = GONE
    }

    /** Shows the bar for [ms], then it hides by itself. */
    fun show(ms: Long = 3500) {
        visibility = VISIBLE
        removeCallbacks(hideNow)
        postDelayed(hideNow, ms)
        invalidate()
    }

    fun hide() {
        removeCallbacks(hideNow)
        visibility = GONE
    }

    val showing get() = visibility == VISIBLE

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        shade.shader = LinearGradient(0f, h - 170 * dp, 0f, h.toFloat(), Color.TRANSPARENT, Color.argb(220, 0, 0, 0), Shader.TileMode.CLAMP)
    }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        c.drawRect(0f, h - 170 * dp, w, h, shade)
        val left = 110 * dp
        val right = w - 60 * dp
        val y = h - 52 * dp

        // Play / pause sign.
        val ix = 50 * dp
        val iy = y
        if (paused) {
            val p = Path().apply {
                moveTo(ix - 11 * dp, iy - 15 * dp); lineTo(ix + 15 * dp, iy); lineTo(ix - 11 * dp, iy + 15 * dp); close()
            }
            c.drawPath(p, icon)
        } else {
            c.drawRect(ix - 12 * dp, iy - 15 * dp, ix - 4 * dp, iy + 15 * dp, icon)
            c.drawRect(ix + 4 * dp, iy - 15 * dp, ix + 12 * dp, iy + 15 * dp, icon)
        }

        if (dur <= 0) {
            c.drawText("LIVE  " + clock(pos), left, y + 8 * dp, text)
            return
        }
        val barY = y - 18 * dp
        c.drawRoundRect(RectF(left, barY - 3 * dp, right, barY + 3 * dp), 3 * dp, 3 * dp, track)
        val px = left + (right - left) * (pos / dur).coerceIn(0.0, 1.0).toFloat()
        c.drawRoundRect(RectF(left, barY - 3 * dp, px, barY + 3 * dp), 3 * dp, 3 * dp, fill)
        c.drawCircle(px, barY, 8 * dp, fill)
        c.drawText(clock(pos), left, y + 20 * dp, text)
        val total = clock(dur)
        c.drawText(total, right - text.measureText(total), y + 20 * dp, text)

        val t = target ?: return
        val tx = left + (right - left) * (t / dur).coerceIn(0.0, 1.0).toFloat()
        c.drawCircle(tx, barY, 10 * dp, mark)
        val delta = t - pos
        val label = clock(t) + "   " + (if (delta >= 0) "+" else "−") + clock(Math.abs(delta)) +
            (if (step >= 30) "   ×" + step + "s" else "")
        val bw = hint.measureText(label) + 28 * dp
        val bx = tx.coerceIn(left + bw / 2, right - bw / 2)
        c.drawRoundRect(RectF(bx - bw / 2, barY - 62 * dp, bx + bw / 2, barY - 22 * dp), 10 * dp, 10 * dp, bubble)
        c.drawText(label, bx, barY - 35 * dp, hint)
    }

    companion object {
        fun clock(sec: Double): String {
            val s = Math.max(0.0, sec).toLong()
            val hh = s / 3600
            val mm = (s % 3600) / 60
            val ss = s % 60
            return if (hh > 0) String.format("%d:%02d:%02d", hh, mm, ss) else String.format("%d:%02d", mm, ss)
        }
    }
}
