package com.earthpanda.acgtv

import android.content.res.Resources
import android.os.Bundle
import android.util.TypedValue
import android.view.KeyEvent
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import kotlin.math.roundToInt

interface TvPage {
    fun focusContent()
    fun setPageActive(active: Boolean) = Unit
    fun handleKeyEvent(event: KeyEvent): Boolean = false
    fun handleBack(): Boolean = false
}

open class TvActivity : FragmentActivity() {
    override fun getResources(): Resources = super.getResources().also {
        if (it.displayMetrics.widthPixels > 0) it.displayMetrics.xdpi = it.displayMetrics.widthPixels * 72f / 1920f
    }

    protected fun pt(value: Number): Int = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_PT, value.toFloat(), resources.displayMetrics
    ).roundToInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.getInsetsController(window, window.decorView).hide(WindowInsetsCompat.Type.systemBars())
    }
    override fun onStart() { super.onStart(); AppUpdater.onStart(this, lifecycleScope) }
    override fun onStop() { AppUpdater.onStop(this); super.onStop() }
    override fun onDestroy() { AppUpdater.onDestroy(this); super.onDestroy() }
}
