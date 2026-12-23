package com.earthpanda.acgtv

import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide
import com.bumptech.glide.load.model.GlideUrl
import com.bumptech.glide.load.model.LazyHeaders

internal class ComicGridAdapter(
    private val pt: (Number) -> Int,
    private val onClick: (Int, Comic) -> Unit,
    private val onBoundary: (Int, Int) -> Boolean,
    private val scheduleCovers: () -> Unit,
) : ListAdapter<Comic, ComicGridAdapter.Holder>(DIFF) {

    inner class Holder(
        val root: FrameLayout,
        private val poster: FrameLayout,
        private val cover: ImageView,
        private val title: TextView,
    ) : RecyclerView.ViewHolder(root) {
        private var item: Comic? = null
        private var coverPending = false

        fun bind(comic: Comic) {
            if (item == comic) return
            Glide.with(cover).clear(cover)
            item = comic
            coverPending = true
            if (!TextUtils.equals(title.text, comic.title)) title.text = comic.title
            root.contentDescription = listOf(comic.title, comic.authors).filter { it.isNotBlank() }.joinToString("，")
            scheduleCovers()
        }

        fun loadPendingCover(): Boolean {
            val comic = item ?: return false
            if (!coverPending) return false
            coverPending = false
            val address = comic.cover.takeUnless { it.isBlank() || it == "null" } ?: return true
            val request = if (comic.source == Source.DOGE) {
                GlideUrl(address, LazyHeaders.Builder().addHeader("Referer", "https://dogemanga.com/").build())
            } else GlideUrl(address)
            Glide.with(cover).load(request).centerCrop().override(pt(232), pt(348)).into(cover)
            return true
        }

        fun focus(focused: Boolean, animate: Boolean = true) {
            poster.foreground = if (focused) GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                setColor(Color.TRANSPARENT)
                cornerRadius = pt(12).toFloat()
                setStroke(pt(3), Color.WHITE)
            } else null
            title.setTextColor(if (focused) Color.WHITE else 0xFFD1D3D9.toInt())
            title.ellipsize = if (focused) TextUtils.TruncateAt.MARQUEE else TextUtils.TruncateAt.END
            title.isSelected = focused
            poster.animate().cancel()
            val scale = if (focused) 1.05f else 1f
            poster.pivotX = poster.width / 2f
            poster.pivotY = poster.height.toFloat()
            if (animate) poster.animate().scaleX(scale).scaleY(scale).setDuration(170).start()
            else { poster.scaleX = scale; poster.scaleY = scale }
            if (focused) scheduleCovers()
        }

        fun recycle() {
            Glide.with(cover).clear(cover)
            item = null
            coverPending = false
            focus(false, animate = false)
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val context = parent.context
        val root = FrameLayout(context).apply {
            layoutParams = RecyclerView.LayoutParams(pt(232), pt(382))
            isFocusable = true
            isFocusableInTouchMode = false
            isClickable = true
            defaultFocusHighlightEnabled = false
            clipChildren = false
            clipToPadding = false
        }
        val poster = FrameLayout(context).apply {
            background = GradientDrawable().apply { setColor(0xFF252933.toInt()); cornerRadius = pt(12).toFloat() }
            clipToOutline = true
        }
        val cover = ImageView(context).apply { scaleType = ImageView.ScaleType.CENTER_CROP; importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }
        poster.addView(cover, FrameLayout.LayoutParams(-1, -1))
        root.addView(poster, FrameLayout.LayoutParams(-1, pt(348)))
        val title = TextView(context).apply {
            setSingleLine(true)
            ellipsize = TextUtils.TruncateAt.END
            marqueeRepeatLimit = -1
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(0xFFD1D3D9.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PT, 20f)
            gravity = Gravity.CENTER_VERTICAL
        }
        root.addView(title, FrameLayout.LayoutParams(-1, pt(28)).apply { topMargin = pt(353) })
        val holder = Holder(root, poster, cover, title)
        root.setOnFocusChangeListener { _, focused -> holder.focus(focused) }
        root.setOnClickListener {
            val position = holder.bindingAdapterPosition
            if (position != RecyclerView.NO_POSITION) onClick(position, getItem(position))
        }
        root.setOnKeyListener { _, keyCode, event ->
            if (event.action != KeyEvent.ACTION_DOWN) false
            else holder.bindingAdapterPosition.takeIf { it != RecyclerView.NO_POSITION }?.let { onBoundary(it, keyCode) } ?: false
        }
        return holder
    }

    override fun onBindViewHolder(holder: Holder, position: Int) { holder.bind(getItem(position)) }
    override fun onViewRecycled(holder: Holder) { holder.recycle(); super.onViewRecycled(holder) }
    override fun onFailedToRecycleView(holder: Holder): Boolean { holder.focus(false, animate = false); return !holder.root.hasTransientState() }

    companion object {
        private val DIFF = object : DiffUtil.ItemCallback<Comic>() {
            override fun areItemsTheSame(oldItem: Comic, newItem: Comic) = oldItem.source == newItem.source && oldItem.id == newItem.id
            override fun areContentsTheSame(oldItem: Comic, newItem: Comic) = oldItem == newItem
        }
    }
}
