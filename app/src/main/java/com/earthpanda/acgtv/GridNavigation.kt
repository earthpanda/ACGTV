package com.earthpanda.acgtv

import android.os.SystemClock
import android.view.KeyEvent
import android.view.animation.DecelerateInterpolator
import android.view.animation.Interpolator
import android.view.animation.PathInterpolator
import androidx.leanback.widget.BaseGridView
import kotlin.math.abs
import kotlin.math.max

internal class GridNavigation(private val pixelsPerPoint: Float) : BaseGridView.SmoothScrollByBehavior {
    private enum class Mode { SINGLE, RAPID, HELD }
    private val single = PathInterpolator(0.3f, 0.35f, 0.15f, 0.89f)
    private val rapid = DecelerateInterpolator(1.5f)
    private val held = PathInterpolator(0f, 0.3f, 0.2f, 0.95f)
    private var mode = Mode.SINGLE
    private var lastKey = KeyEvent.KEYCODE_UNKNOWN
    private var lastDown = 0L
    private var heldKey = KeyEvent.KEYCODE_UNKNOWN
    var suppressFocusVisuals = false
    var startColumn: Int? = null
    var restoreVersion = 0
    val isHeld get() = heldKey != KeyEvent.KEYCODE_UNKNOWN
    val isRecent get() = SystemClock.uptimeMillis() - lastDown < 300L
    val animateFocus get() = mode == Mode.SINGLE

    fun isReversing(event: KeyEvent): Boolean = event.action == KeyEvent.ACTION_DOWN && when (lastKey) {
        KeyEvent.KEYCODE_DPAD_UP -> event.keyCode == KeyEvent.KEYCODE_DPAD_DOWN
        KeyEvent.KEYCODE_DPAD_DOWN -> event.keyCode == KeyEvent.KEYCODE_DPAD_UP
        KeyEvent.KEYCODE_DPAD_LEFT -> event.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT
        KeyEvent.KEYCODE_DPAD_RIGHT -> event.keyCode == KeyEvent.KEYCODE_DPAD_LEFT
        else -> false
    }

    fun onKey(event: KeyEvent) {
        if (event.keyCode !in listOf(KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT)) return
        if (event.action == KeyEvent.ACTION_DOWN) {
            val now = SystemClock.uptimeMillis()
            if (event.repeatCount > 0) heldKey = event.keyCode
            val horizontal = event.keyCode == KeyEvent.KEYCODE_DPAD_LEFT || event.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT
            val lastHorizontal = lastKey == KeyEvent.KEYCODE_DPAD_LEFT || lastKey == KeyEvent.KEYCODE_DPAD_RIGHT
            mode = when {
                event.repeatCount > 0 -> Mode.HELD
                lastKey != KeyEvent.KEYCODE_UNKNOWN && horizontal == lastHorizontal && now - lastDown < 400L -> Mode.RAPID
                else -> Mode.SINGLE
            }
            lastKey = event.keyCode
            lastDown = now
        } else if (event.action == KeyEvent.ACTION_UP && event.keyCode == heldKey) {
            heldKey = KeyEvent.KEYCODE_UNKNOWN
        }
    }

    fun clear() { heldKey = KeyEvent.KEYCODE_UNKNOWN; lastKey = KeyEvent.KEYCODE_UNKNOWN; startColumn = null; suppressFocusVisuals = false; restoreVersion++ }

    override fun configSmoothScrollByInterpolator(dx: Int, dy: Int): Interpolator = when (mode) {
        Mode.SINGLE -> single
        Mode.RAPID -> rapid
        Mode.HELD -> held
    }

    override fun configSmoothScrollByDuration(dx: Int, dy: Int): Int {
        val distance = max(abs(dx), abs(dy)) / pixelsPerPoint.coerceAtLeast(0.1f)
        return when (mode) {
            Mode.SINGLE -> (110 + distance * 0.55f).toInt().coerceIn(160, 300)
            Mode.RAPID -> (90 + distance * 0.40f).toInt().coerceIn(130, 230)
            Mode.HELD -> (70 + distance * 0.30f).toInt().coerceIn(100, 180)
        }
    }
}
