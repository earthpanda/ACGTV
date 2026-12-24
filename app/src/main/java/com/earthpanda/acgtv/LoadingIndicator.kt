package com.earthpanda.acgtv

import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.animation.LinearInterpolator
import android.widget.FrameLayout

internal class LoadingIndicator(
    context: Context,
    pt: (Number) -> Int,
    compact: Boolean = false,
) : FrameLayout(context) {
    private var ready = false
    private val ring = object : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(50, 131, 245)
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
        }
        private val bounds = RectF()

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val side = minOf(width, height).toFloat()
            paint.strokeWidth = side / 12f
            val inset = side / 12f
            bounds.set((width - side) / 2f + inset, (height - side) / 2f + inset,
                (width + side) / 2f - inset, (height + side) / 2f - inset)
            canvas.drawArc(bounds, 0f, 304f, false, paint)
        }
    }
    private val animation = ObjectAnimator.ofFloat(ring, View.ROTATION, 0f, 360f).apply {
        duration = 800L
        interpolator = LinearInterpolator()
        repeatCount = ValueAnimator.INFINITE
    }

    init {
        val inset = pt(if (compact) 4 else 24)
        val ringSize = pt(if (compact) 24 else 32)
        setPadding(inset, inset, inset, inset)
        background = GradientDrawable().apply {
            setColor(0xCC20232B.toInt())
            cornerRadius = pt(if (compact) 8 else 16).toFloat()
        }
        contentDescription = "加载中"
        ring.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        addView(ring, LayoutParams(ringSize, ringSize, Gravity.CENTER))
        visibility = View.GONE
        ready = true
    }

    private fun updateAnimation() {
        if (!ready) return
        if (isShown && windowVisibility == View.VISIBLE && isAttachedToWindow) {
            if (!animation.isStarted) animation.start()
        } else {
            animation.cancel()
            ring.rotation = 0f
        }
    }
    override fun onAttachedToWindow() { super.onAttachedToWindow(); updateAnimation() }
    override fun onVisibilityChanged(changedView: View, visibility: Int) { super.onVisibilityChanged(changedView, visibility); updateAnimation() }
    override fun onWindowVisibilityChanged(visibility: Int) { super.onWindowVisibilityChanged(visibility); updateAnimation() }

    override fun onDetachedFromWindow() {
        animation.cancel()
        ring.rotation = 0f
        super.onDetachedFromWindow()
    }
}
