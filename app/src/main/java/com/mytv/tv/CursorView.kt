package com.mytv.tv

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.os.SystemClock
import android.view.KeyEvent
import android.view.View
import kotlin.math.min

/**
 * On-screen mouse pointer driven by the remote's D-pad. Holding a direction accelerates the
 * pointer; pushing against a screen edge scrolls the page; OK clicks.
 */
@SuppressLint("ViewConstructor")
class CursorView(context: Context, private val host: Host) : View(context) {

    interface Host {
        fun cursorClick(x: Float, y: Float)
        fun cursorHover(x: Float, y: Float)
        fun cursorScroll(x: Float, y: Float, dx: Float, dy: Float)
    }

    private val density = resources.displayMetrics.density
    private var cx = -1f
    private var cy = -1f
    private var up = false
    private var down = false
    private var left = false
    private var right = false
    private var looping = false
    private var holdStart = 0L
    private var lastScroll = 0L
    private var pressed = false
    private var videoMode = false
    private var shown = true
    private var lastActivity = 0L

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; style = Paint.Style.FILL }
    private val pressedFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF4FC3F7.toInt(); style = Paint.Style.FILL }
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.BLACK
        style = Paint.Style.STROKE
        strokeWidth = 1.5f * density
        strokeJoin = Paint.Join.ROUND
    }
    private val arrow = Path().apply {
        val s = density * 1.5f
        moveTo(0f, 0f)
        lineTo(0f, 17f * s)
        lineTo(4.5f * s, 13f * s)
        lineTo(7.5f * s, 20f * s)
        lineTo(10f * s, 19f * s)
        lineTo(7f * s, 12.5f * s)
        lineTo(13f * s, 12.5f * s)
        close()
    }

    init {
        isClickable = false
        isFocusable = false
    }

    /** True when the pointer is visible and D-pad keys move it. */
    fun isActive() = shown

    fun setVideoMode(on: Boolean) {
        if (videoMode == on) return
        videoMode = on
        shown = !on
        invalidate()
    }

    fun wake() {
        shown = true
        touch()
        invalidate()
    }

    private fun touch() {
        lastActivity = SystemClock.uptimeMillis()
        if (videoMode) {
            removeCallbacks(autoHide)
            postDelayed(autoHide, HIDE_DELAY_MS)
        }
    }

    private val autoHide = Runnable {
        if (videoMode && SystemClock.uptimeMillis() - lastActivity >= HIDE_DELAY_MS - 50) {
            shown = false
            invalidate()
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        if (cx < 0) {
            cx = w / 2f
            cy = h / 2f
        } else {
            cx = cx.coerceIn(0f, (w - 1).toFloat())
            cy = cy.coerceIn(0f, (h - 1).toFloat())
        }
    }

    fun onKey(e: KeyEvent): Boolean {
        val isDown = e.action == KeyEvent.ACTION_DOWN
        when (e.keyCode) {
            KeyEvent.KEYCODE_DPAD_UP -> up = isDown
            KeyEvent.KEYCODE_DPAD_DOWN -> down = isDown
            KeyEvent.KEYCODE_DPAD_LEFT -> left = isDown
            KeyEvent.KEYCODE_DPAD_RIGHT -> right = isDown
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER,
            KeyEvent.KEYCODE_BUTTON_A -> {
                if (isDown) {
                    if (e.repeatCount == 0) {
                        pressed = true
                        invalidate()
                    }
                } else if (pressed) {
                    pressed = false
                    invalidate()
                    host.cursorClick(cx, cy)
                }
                if (!shown) wake() else touch()
                return true
            }
            else -> return false
        }
        if (!shown) {
            wake()
            return true
        }
        touch()
        if (isDown && !looping) {
            looping = true
            holdStart = SystemClock.uptimeMillis()
            postOnAnimation(mover)
        }
        return true
    }

    private val mover = object : Runnable {
        override fun run() {
            val hx = (if (right) 1 else 0) - (if (left) 1 else 0)
            val hy = (if (down) 1 else 0) - (if (up) 1 else 0)
            if (hx == 0 && hy == 0) {
                looping = false
                return
            }
            val t = (SystemClock.uptimeMillis() - holdStart) / 1000f
            val base = 5f * density
            val max = 22f * density
            val speed = base + (max - base) * min(1f, t / 0.9f)
            val nx = cx + hx * speed
            val ny = cy + hy * speed
            val edgeX = when {
                nx < 0f -> -1
                nx > width - 1f -> 1
                else -> 0
            }
            val edgeY = when {
                ny < 0f -> -1
                ny > height - 1f -> 1
                else -> 0
            }
            cx = nx.coerceIn(0f, width - 1f)
            cy = ny.coerceIn(0f, height - 1f)
            val now = SystemClock.uptimeMillis()
            if ((edgeX != 0 || edgeY != 0) && now - lastScroll > 140) {
                lastScroll = now
                host.cursorScroll(cx, cy, edgeX * width * 0.22f, edgeY * height * 0.22f)
            }
            host.cursorHover(cx, cy)
            touch()
            invalidate()
            postOnAnimation(this)
        }
    }

    override fun onDraw(canvas: Canvas) {
        if (!shown || cx < 0) return
        canvas.save()
        canvas.translate(cx, cy)
        canvas.drawPath(arrow, if (pressed) pressedFill else fill)
        canvas.drawPath(arrow, stroke)
        canvas.restore()
    }

    companion object {
        private const val HIDE_DELAY_MS = 3500L
    }
}
