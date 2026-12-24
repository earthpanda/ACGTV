package com.earthpanda.acgtv

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.Drawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import com.bumptech.glide.Glide
import com.bumptech.glide.load.model.GlideUrl
import com.bumptech.glide.load.model.LazyHeaders
import com.bumptech.glide.load.resource.bitmap.CenterCrop
import com.bumptech.glide.load.resource.bitmap.RoundedCorners
import com.bumptech.glide.load.DataSource
import com.bumptech.glide.load.engine.GlideException
import com.bumptech.glide.request.RequestListener
import com.bumptech.glide.request.target.Target
import kotlin.math.roundToInt

internal class NovelUi(val context: Context) {
    fun pt(value: Number) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_PT, value.toFloat(), context.resources.displayMetrics).roundToInt()
    val background = 0xFF11141B.toInt()
    val text = 0xFFF3F2F6.toInt()
    val muted = 0xFF9198AA.toInt()
    fun shape(color: Int, radius: Int = 12, stroke: Int? = null) = GradientDrawable().apply {
        setColor(color); cornerRadius = pt(radius).toFloat(); if (stroke != null) setStroke(pt(2).coerceAtLeast(1), stroke)
    }
    fun label(value: String, size: Float = 20f, color: Int = text) = TextView(context).apply {
        text = value; setTextSize(TypedValue.COMPLEX_UNIT_PT, size); setTextColor(color)
        setSingleLine(); ellipsize = TextUtils.TruncateAt.END
        includeFontPadding = false; gravity = Gravity.CENTER_VERTICAL
    }
    fun button(value: String, primary: Boolean = false, subtle: Boolean = false, click: () -> Unit) = label(value).apply {
        gravity = Gravity.CENTER; setPadding(pt(23), pt(12), pt(23), pt(12)); isFocusable = true; isClickable = true
        disableDefaultFocusHighlight(); setSingleLine(); ellipsize = TextUtils.TruncateAt.END
        fun update() {
            background = shape(if (primary && (!subtle || hasFocus())) 0xFFC2D0FF.toInt() else if (primary) 0xFF485775.toInt() else if (isSelected) 0xFF34415C.toInt() else 0xFF202735.toInt(),
                10, Color.WHITE.takeIf { hasFocus() })
            setTextColor(if (primary && (!subtle || hasFocus())) 0xFF1D2948.toInt() else this@NovelUi.text)
        }
        setOnFocusChangeListener { _, _ -> update() }; setOnClickListener { click() }; update()
    }
}

internal class NovelCover(context: Context, private val ui: NovelUi, private val rotated: Boolean = false) : FrameLayout(context) {
    private val fallbackBackground = ui.shape(NovelCoverPalette.color(""))
    private val fallback = ui.label("", 28f, 0xFFE6E5E1.toInt()).apply {
        gravity = Gravity.CENTER_VERTICAL; setPadding(ui.pt(23), ui.pt(22), ui.pt(23), ui.pt(22)); typeface = Typeface.SERIF
        maxLines = 5
    }
    private val image = ImageView(context).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
    private var book: NovelBook? = null
    private var requested = false
    init { fallback.background = if (rotated) InsetDrawable(fallbackBackground, ui.pt(2).coerceAtLeast(1)) else fallbackBackground; addView(fallback, LayoutParams(-1, -1)); addView(image, LayoutParams(-1, -1)); outlineProvider = null }
    fun bind(value: NovelBook) {
        if (book == value) return
        clear(); book = value; fallback.text = value.title
        fallbackBackground.setColor(NovelCoverPalette.color(value.id))
    }
    fun load(width: Int, height: Int) {
        val value = book ?: return
        if (requested || value.cover.isBlank() || !isAttachedToWindow) return
        requested = true
        val url = GlideUrl(value.cover, LazyHeaders.Builder().addHeader("Referer", value.source.bookUrl(value.id)).build())
        val request = Glide.with(image).load(url).override(width.coerceAtLeast(1), height.coerceAtLeast(1))
        if (rotated) request.transform(CenterCrop(), RoundedCorners(ui.pt(12)), CoverEdgeInset(ui.pt(2).coerceAtLeast(1)))
        else request.transform(CenterCrop(), RoundedCorners(ui.pt(12)))
        request.dontAnimate().timeout(6000).listener(object : RequestListener<Drawable> {
            override fun onLoadFailed(e: GlideException?, model: Any?, target: Target<Drawable>, isFirstResource: Boolean) = false
            override fun onResourceReady(resource: Drawable, model: Any, target: Target<Drawable>?, dataSource: DataSource, isFirstResource: Boolean): Boolean {
                (resource as? BitmapDrawable)?.apply { setAntiAlias(true); isFilterBitmap = true }
                return false
            }
        }).into(image)
    }
    fun loadPending(width: Int, height: Int): Boolean {
        if (requested || book?.cover.isNullOrBlank() || visibility != View.VISIBLE) return false
        load(width, height); return requested
    }
    fun clear() { Glide.with(context.applicationContext).clear(image); image.setImageDrawable(null); requested = false }
    override fun onDetachedFromWindow() { clear(); super.onDetachedFromWindow() }
}
