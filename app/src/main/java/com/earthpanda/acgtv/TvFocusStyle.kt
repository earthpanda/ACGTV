package com.earthpanda.acgtv

import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.view.View

internal fun View.disableDefaultFocusHighlight() {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) defaultFocusHighlightEnabled = false
}

internal object TvFocusStyle {
    fun textColor(focused: Boolean, selected: Boolean) = when {
        focused -> Color.WHITE
        selected -> 0xFFC5DFFF.toInt()
        else -> 0xFF9DA3AD.toInt()
    }

    fun background(pt: (Number) -> Int, focused: Boolean, selected: Boolean = false,
                   normalColor: Int = Color.TRANSPARENT) = GradientDrawable().apply {
        cornerRadius = pt(10).toFloat()
        setColor(when {
            focused -> 0xFF343D4A.toInt()
            selected -> 0xFF283B50.toInt()
            else -> normalColor
        })
        if (focused) setStroke(pt(3).coerceAtLeast(1), Color.WHITE)
    }

    fun ring(pt: (Number) -> Int) = GradientDrawable().apply {
        setColor(Color.TRANSPARENT)
        cornerRadius = pt(10).toFloat()
        setStroke(pt(3).coerceAtLeast(1), Color.WHITE)
    }
}
