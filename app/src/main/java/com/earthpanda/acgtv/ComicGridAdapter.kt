package com.earthpanda.acgtv

import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.os.SystemClock
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.recyclerview.widget.AsyncListDiffer
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.RecyclerView
import androidx.recyclerview.widget.ConcatAdapter
import com.bumptech.glide.Glide
import com.bumptech.glide.load.DataSource
import com.bumptech.glide.load.engine.GlideException
import com.bumptech.glide.load.model.GlideUrl
import com.bumptech.glide.load.model.LazyHeaders
import com.bumptech.glide.load.resource.bitmap.CenterCrop
import com.bumptech.glide.load.resource.bitmap.RoundedCorners
import com.bumptech.glide.request.RequestListener
import com.bumptech.glide.request.target.Target

internal const val COMIC_COLUMNS = 5
private const val CARD_WIDTH = 280
private const val POSTER_HEIGHT = 420
private const val CARD_HEIGHT = 456
private const val ROW_TOP_INSET = 24
private const val CARD_GAP = 24

internal class ComicGridAdapter(
    private val pt: (Number) -> Int,
    private val onClick: (Int, Comic) -> Unit,
    private val onBoundary: (Int, Int) -> Boolean,
    private val animateFocus: () -> Boolean,
    private val suppressFocus: () -> Boolean,
    private val scheduleCovers: () -> Unit,
    private val onFocused: (Int) -> Unit,
) : RecyclerView.Adapter<ComicGridAdapter.Holder>() {
    private data class Row(val index: Int, val comics: List<Comic>)
    private val differ = AsyncListDiffer(this, object : DiffUtil.ItemCallback<Row>() {
        override fun areItemsTheSame(old: Row, new: Row) = old.index == new.index
        override fun areContentsTheSame(old: Row, new: Row) = old == new
    })
    private var latest = emptyList<Comic>()
    private val preparedCards = ArrayDeque<Card>()
    private val focusInterpolator = PathInterpolator(0.3f, 0.35f, 0.15f, 0.89f)
    private val titleTypeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)

    fun submitList(comics: List<Comic>, onCommitted: () -> Unit) {
        latest = comics
        val rows = comics.chunked(COMIC_COLUMNS).mapIndexed { index, items -> Row(index, items) }
        if (differ.currentList == rows) onCommitted() else differ.submitList(rows, onCommitted)
    }

    inner class Card(val root: ConstraintLayout, private val poster: FrameLayout,
                     private val cover: ImageView, private val title: TextView) {
        private var item: Comic? = null
        private var coverPending = false
        private var coverBoundAt = 0L
        private var showingFocus = false
        private val focusRing = TvFocusStyle.ring(pt)

        fun bind(comic: Comic?) {
            root.visibility = if (comic == null) View.INVISIBLE else View.VISIBLE
            if (item == comic) return
            Glide.with(cover).clear(cover)
            item = comic
            coverPending = comic != null
            coverBoundAt = SystemClock.elapsedRealtime()
            if (comic != null && !TextUtils.equals(title.text, comic.title)) title.text = comic.title
            root.contentDescription = comic?.let { listOf(it.title, it.authors).filter(String::isNotBlank).joinToString("，") }
        }

        fun loadPendingCover(): Boolean {
            val comic = item ?: return false
            if (!coverPending) return false
            coverPending = false
            val address = comic.cover.takeUnless { it.isBlank() || it == "null" } ?: return true
            val url = if (comic.source == Source.DOGE) GlideUrl(address, LazyHeaders.Builder().addHeader("Referer", "https://dogemanga.com/").build()) else GlideUrl(address)
            val started = SystemClock.elapsedRealtime()
            val queueMs = started - coverBoundAt
            if (BuildConfig.DEBUG) Log.d("ACGTVPerf", "cover_start source=${comic.source} paused=${Glide.with(cover).isPaused} queue_ms=$queueMs")
            Glide.with(cover).load(url).override(pt(CARD_WIDTH), pt(POSTER_HEIGHT))
                .transform(CenterCrop(), RoundedCorners(pt(12))).dontAnimate().listener(object : RequestListener<Drawable> {
                    override fun onLoadFailed(e: GlideException?, model: Any?, target: Target<Drawable>, isFirstResource: Boolean): Boolean {
                        if (BuildConfig.DEBUG) Log.d("ACGTVPerf", "cover failed queue_ms=$queueMs load_ms=${SystemClock.elapsedRealtime() - started}")
                        return false
                    }
                    override fun onResourceReady(resource: Drawable, model: Any, target: Target<Drawable>?, dataSource: DataSource, isFirstResource: Boolean): Boolean {
                        if (BuildConfig.DEBUG) Log.d("ACGTVPerf", "cover queue_ms=$queueMs load_ms=${SystemClock.elapsedRealtime() - started} source=$dataSource")
                        return false
                    }
                }).into(cover)
            return true
        }

        fun focus(focused: Boolean, animate: Boolean) {
            if (showingFocus != focused) {
                showingFocus = focused
                poster.foreground = if (focused) focusRing else null
                title.setTextColor(if (focused) Color.WHITE else 0xFFD1D3D9.toInt())
                title.isSelected = focused
            }
            val scale = if (focused) 1.05f else 1f
            poster.animate().cancel()
            if (animate) poster.animate().scaleX(scale).scaleY(scale).setInterpolator(focusInterpolator).setDuration(170).start()
            else { poster.scaleX = scale; poster.scaleY = scale }
            if (focused) scheduleCovers()
        }

        fun recycle() {
            Glide.with(cover).clear(cover)
            item = null; coverPending = false
            focus(false, false)
        }
    }

    inner class Holder(row: ConstraintLayout, val cards: List<Card>) : RecyclerView.ViewHolder(row) {
        fun loadPendingCover(): Boolean {
            val focused = cards.firstOrNull { it.root.hasFocus() }
            if (focused?.loadPendingCover() == true) return true
            return cards.any { it !== focused && it.loadPendingCover() }
        }
    }

    private fun makeCard(parent: ViewGroup): Card {
        val context = parent.context
        val root = ConstraintLayout(context).apply {
            isFocusable = true; isFocusableInTouchMode = false; isClickable = true
            defaultFocusHighlightEnabled = false; clipChildren = false; clipToPadding = false
        }
        val poster = FrameLayout(context).apply {
            id = View.generateViewId()
            outlineProvider = null
            background = GradientDrawable().apply { setColor(0xFF252933.toInt()); cornerRadius = pt(12).toFloat() }
            addOnLayoutChangeListener { view, left, top, right, bottom, _, _, _, _ ->
                view.pivotX = (right - left) / 2f; view.pivotY = (bottom - top).toFloat()
            }
        }
        val cover = ImageView(context).apply { scaleType = ImageView.ScaleType.CENTER_CROP; importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }
        poster.addView(cover, FrameLayout.LayoutParams(-1, -1))
        root.addView(poster, ConstraintLayout.LayoutParams(-1, pt(POSTER_HEIGHT)).apply { topToTop = ConstraintLayout.LayoutParams.PARENT_ID })
        val title = TextView(context).apply {
            setSingleLine(true); ellipsize = TextUtils.TruncateAt.MARQUEE; marqueeRepeatLimit = -1
            setFadingEdgeLength(0)
            isHorizontalFadingEdgeEnabled = false
            typeface = titleTypeface; setTextColor(0xFFD1D3D9.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PT, 20f); gravity = Gravity.CENTER_VERTICAL
        }
        root.addView(title, ConstraintLayout.LayoutParams(-1, pt(28)).apply { topToBottom = poster.id; topMargin = pt(5) })
        return Card(root, poster, cover, title).also { card ->
            root.setOnFocusChangeListener { _, focused -> if (!suppressFocus()) card.focus(focused, animateFocus()) }
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val row = ConstraintLayout(parent.context).apply {
            layoutParams = RecyclerView.LayoutParams(-1, pt(ROW_TOP_INSET + CARD_HEIGHT))
            clipChildren = false; clipToPadding = false
            descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
        }
        val cards = (0 until COMIC_COLUMNS).map { column ->
            val card = if (preparedCards.isEmpty()) makeCard(parent) else preparedCards.removeFirst()
            row.addView(card.root, ConstraintLayout.LayoutParams(pt(CARD_WIDTH), pt(CARD_HEIGHT)).apply {
                startToStart = ConstraintLayout.LayoutParams.PARENT_ID; topToTop = ConstraintLayout.LayoutParams.PARENT_ID
                marginStart = pt(column * (CARD_WIDTH + CARD_GAP)); topMargin = pt(ROW_TOP_INSET)
            })
            card
        }
        val holder = Holder(row, cards)
        cards.forEachIndexed { column, card ->
            val focusListener = card.root.onFocusChangeListener
            card.root.setOnFocusChangeListener { view, focused ->
                focusListener?.onFocusChange(view, focused)
                if (focused) current(holder, column)?.let { onFocused(it.first) }
            }
            card.root.setOnClickListener { current(holder, column)?.let { (index, comic) -> onClick(index, comic) } }
            card.root.setOnKeyListener { _, code, event ->
                if (event.action != KeyEvent.ACTION_DOWN) false
                else current(holder, column)?.let { (index, _) -> onBoundary(index, code) } ?: false
            }
        }
        return holder
    }

    private fun current(holder: Holder, column: Int): Pair<Int, Comic>? {
        val row = holder.bindingAdapterPosition
        if (row == RecyclerView.NO_POSITION) return null
        val index = row * COMIC_COLUMNS + column
        val shown = differ.currentList.getOrNull(row)?.comics?.getOrNull(column) ?: return null
        val current = latest.getOrNull(index) ?: return null
        return (index to current).takeIf { shown.source == current.source && shown.id == current.id }
    }

    fun focusCard(list: RecyclerView, index: Int): Boolean {
        val holder = list.findViewHolderForAdapterPosition(index / COMIC_COLUMNS) as? Holder ?: return false
        return holder.cards.getOrNull(index % COMIC_COLUMNS)?.root?.requestFocus() == true
    }

    fun focusedIndex(list: RecyclerView): Int? {
        val focused = list.findFocus() ?: return null
        val holder = list.findContainingViewHolder(focused) as? Holder ?: return null
        val column = holder.cards.indexOfFirst { it.root.hasFocus() }
        if (column < 0) return null
        return current(holder, column)?.first
    }

    fun setFocusedVisual(list: RecyclerView, focused: Boolean, animate: Boolean) {
        val view = list.findFocus() ?: return
        val holder = list.findContainingViewHolder(view) as? Holder ?: return
        holder.cards.firstOrNull { it.root.hasFocus() }?.focus(focused, animate)
    }

    fun clearFocusVisuals(list: RecyclerView) {
        for (index in 0 until list.childCount) {
            (list.getChildViewHolder(list.getChildAt(index)) as? Holder)?.cards?.forEach { it.focus(false, false) }
        }
    }

    fun restoreFocusedColumn(list: RecyclerView, column: Int?): Boolean {
        val view = list.findFocus() ?: return false
        val holder = list.findContainingViewHolder(view) as? Holder ?: return false
        val target = if (column == null) holder.cards.firstOrNull { it.root.hasFocus() }
            else holder.cards.getOrNull(column)?.takeIf { it.root.visibility == View.VISIBLE }
                ?: holder.cards.lastOrNull { it.root.visibility == View.VISIBLE }
        return target != null && (target.root.hasFocus() || target.root.requestFocus())
    }

    fun prewarmStep(list: RecyclerView) {
        if (list.adapter !== this && (list.adapter as? ConcatAdapter)?.adapters?.contains(this) != true) return
        preparedCards.addLast(makeCard(list))
        if (preparedCards.size == COMIC_COLUMNS) list.recycledViewPool.putRecycledView(createViewHolder(list, 0))
    }

    override fun getItemCount() = differ.currentList.size
    override fun onBindViewHolder(holder: Holder, position: Int) {
        val items = differ.currentList[position].comics
        holder.cards.forEachIndexed { index, card -> card.bind(items.getOrNull(index)) }
        scheduleCovers()
    }
    override fun onViewRecycled(holder: Holder) { holder.cards.forEach { it.recycle() }; super.onViewRecycled(holder) }
    override fun onFailedToRecycleView(holder: Holder): Boolean { holder.cards.forEach { it.focus(false, false) }; return !holder.itemView.hasTransientState() }
    fun releaseCovers(list: RecyclerView) {
        for (index in 0 until list.childCount) {
            (list.getChildViewHolder(list.getChildAt(index)) as? Holder)?.cards?.forEach { it.recycle() }
        }
    }
    override fun onDetachedFromRecyclerView(recyclerView: RecyclerView) { preparedCards.clear(); super.onDetachedFromRecyclerView(recyclerView) }
}
