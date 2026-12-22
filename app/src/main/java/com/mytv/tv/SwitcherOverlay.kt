package com.mytv.tv

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.roundToInt

/**
 * Full-screen app switcher, opened with the remote's Menu key, by holding Back, or with the
 * "☰ Apps" button. Moves with the D-pad like any TV menu; OK picks.
 */
@SuppressLint("ViewConstructor")
class SwitcherOverlay(context: Context, private val listener: Listener) : FrameLayout(context) {

    interface Listener {
        fun onPlatform(p: Platforms.Platform)
        fun onAction(action: Action)
    }

    enum class Action { HOME, RELOAD, WEBSITE, SHIELD, REMOTE, UPDATE, SETTINGS }

    private val density = resources.displayMetrics.density
    private fun dp(v: Int) = (v * density).roundToInt()

    private val panel = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(40), dp(28), dp(40), dp(24))
    }

    init {
        setBackgroundColor(0xEE050B12.toInt())
        visibility = View.GONE
        isClickable = true
        addView(panel, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
    }

    val isShowing get() = visibility == View.VISIBLE

    /** [newVersion]: a newer myTv is known to exist, so the update button leads the actions, in green. */
    fun show(platforms: List<Platforms.Platform>, currentId: String?, shieldLabel: String, remoteLabel: String?, newVersion: String?) {
        panel.removeAllViews()
        panel.addView(label("Switch to", 22f, Color.WHITE, bold = true), wrap().apply { bottomMargin = dp(12) })

        var focusTarget: View? = null
        val perRow = if (platforms.size <= 4) 4 else 6
        platforms.chunked(perRow).forEach { rowItems ->
            val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
            for (i in 0 until perRow) {
                val p = rowItems.getOrNull(i)
                val cell: View = if (p == null) View(context) else tile(p, p.id == currentId)
                row.addView(cell, LinearLayout.LayoutParams(0, dp(78), 1f).apply {
                    setMargins(dp(6), dp(6), dp(6), dp(6))
                })
                // Focus starts on the app being watched, else on the most used one.
                if (p != null && (focusTarget == null || p.id == currentId)) focusTarget = cell
            }
            panel.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }

        val actions = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_HORIZONTAL
        }
        if (newVersion != null) {
            actions.addView(action("⬆  Update to $newVersion", highlight = true) { listener.onAction(Action.UPDATE) })
        }
        actions.addView(action("⌂  Home") { listener.onAction(Action.HOME) })
        actions.addView(action("⟳  Reload") { listener.onAction(Action.RELOAD) })
        actions.addView(action("⌕  Website or search") { listener.onAction(Action.WEBSITE) })
        actions.addView(action(shieldLabel) { listener.onAction(Action.SHIELD) })
        if (remoteLabel != null) actions.addView(action(remoteLabel) { listener.onAction(Action.REMOTE) })
        if (newVersion == null) actions.addView(action("⬆  Check for updates") { listener.onAction(Action.UPDATE) })
        actions.addView(action("⚙  Settings") { listener.onAction(Action.SETTINGS) })
        // Scrolls sideways if the buttons don't fit (the D-pad focus scrolls it along).
        val actionScroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            isFillViewport = false
            addView(actions)
        }
        panel.addView(actionScroll, wrap().apply {
            topMargin = dp(18)
            gravity = Gravity.CENTER_HORIZONTAL
        })

        panel.addView(
            label("Back closes  ·  Menu ☰ or hold Back opens this anywhere  ·  hold OK: highlight ⇄ pointer", 14f, 0xFF8AA3B8.toInt(), bold = false),
            wrap().apply {
                topMargin = dp(16)
                gravity = Gravity.CENTER_HORIZONTAL
            },
        )

        visibility = View.VISIBLE
        bringToFront()
        focusTarget?.requestFocus()
    }

    fun hide() {
        visibility = View.GONE
        panel.removeAllViews()
    }

    private fun wrap() = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)

    private fun label(text: String, size: Float, color: Int, bold: Boolean) = TextView(context).apply {
        this.text = text
        textSize = size
        setTextColor(color)
        if (bold) setTypeface(typeface, Typeface.BOLD)
    }

    private fun shape(fill: Int, strokeColor: Int, strokeDp: Int, radiusDp: Int) = GradientDrawable().apply {
        setColor(fill)
        cornerRadius = dp(radiusDp).toFloat()
        if (strokeDp > 0) setStroke(dp(strokeDp), strokeColor)
    }

    private fun focusable(v: TextView, normal: GradientDrawable, focused: GradientDrawable, onClick: () -> Unit) {
        v.background = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_focused), focused)
            addState(intArrayOf(android.R.attr.state_pressed), focused)
            addState(intArrayOf(), normal)
        }
        v.isFocusable = true
        v.isFocusableInTouchMode = false
        v.isClickable = true
        v.setOnClickListener { onClick() }
        v.setOnFocusChangeListener { view, has ->
            val s = if (has) 1.07f else 1f
            view.animate().scaleX(s).scaleY(s).setDuration(110).start()
        }
    }

    private fun tile(p: Platforms.Platform, current: Boolean) = TextView(context).apply {
        text = if (current) "${p.name}\n• now" else p.name
        textSize = 18f
        setTextColor(Color.WHITE)
        setTypeface(typeface, Typeface.BOLD)
        gravity = Gravity.CENTER
        setPadding(dp(6), dp(4), dp(6), dp(4))
        focusable(this, shape(p.color, 0x33FFFFFF, 1, 12), shape(p.color, Color.WHITE, 3, 12)) { listener.onPlatform(p) }
    }

    private fun action(text: String, highlight: Boolean = false, onClick: () -> Unit) = TextView(context).apply {
        this.text = text
        textSize = 16f
        setTextColor(Color.WHITE)
        gravity = Gravity.CENTER
        setPadding(dp(16), dp(10), dp(16), dp(10))
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            setMargins(dp(6), 0, dp(6), 0)
        }
        val fill = if (highlight) 0xFF1E7A3C.toInt() else 0xFF1C2B38.toInt()
        val focusFill = if (highlight) 0xFF2EA05A.toInt() else 0xFF2E7DAF.toInt()
        focusable(this, shape(fill, 0, 0, 22), shape(focusFill, Color.WHITE, 2, 22), onClick)
    }
}
