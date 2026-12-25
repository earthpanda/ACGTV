package com.earthpanda.acgtv

import android.view.KeyEvent

internal object GridBoundaryPolicy {
    fun blocked(index: Int, count: Int, columns: Int, key: Int): Boolean {
        if (columns <= 0 || index !in 0 until count) return false
        return when (key) {
            KeyEvent.KEYCODE_DPAD_LEFT -> index % columns == 0
            KeyEvent.KEYCODE_DPAD_RIGHT -> index % columns == columns - 1 || index == count - 1
            KeyEvent.KEYCODE_DPAD_UP -> index < columns
            KeyEvent.KEYCODE_DPAD_DOWN -> index / columns == (count - 1) / columns
            else -> false
        }
    }
}
