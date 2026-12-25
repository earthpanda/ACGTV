package com.earthpanda.acgtv

import android.text.TextUtils
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.ConcatAdapter
import androidx.recyclerview.widget.RecyclerView

internal class NovelCatalogAdapter(
    private val ui: NovelUi, private val open: (Int, NovelBook) -> Unit, focused: (Int) -> Unit,
    move: (Int, Int) -> Boolean, suppress: () -> Boolean, animate: () -> Boolean,
    private val schedule: () -> Unit, retry: () -> Unit,
    private val featureFocused: () -> Unit, private val featureMove: (Int) -> Boolean,
) {
    private var state = NovelCatalog(NovelQuery())
    val books get() = state.books
    val hasFeature get() = !state.query.shelf && books.isNotEmpty()
    val posters = PosterGridAdapter(ui::pt, open, move, animate, suppress, schedule, focused, { 1 })
    private val footer = CatalogFooterAdapter(ui::pt, retry)
    private class Header(val root: LinearLayout, val title: TextView, val info: TextView,
        val button: TextView, val covers: List<NovelCover>, val count: TextView) : RecyclerView.ViewHolder(root)
    private val header = object : RecyclerView.Adapter<Header>() {
        override fun getItemCount() = 1
        override fun getItemViewType(position: Int) = 2
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Header {
            val root = LinearLayout(ui.context).apply { orientation = LinearLayout.VERTICAL; layoutParams = RecyclerView.LayoutParams(-1, ui.pt(318)) }
            val hero = FrameLayout(ui.context).apply { background = ui.shape(0xFF232E40.toInt(), 20); clipChildren = false }
            val copy = LinearLayout(ui.context).apply { orientation = LinearLayout.VERTICAL; setPadding(ui.pt(36), ui.pt(25), ui.pt(350), ui.pt(20)) }
            copy.addView(ui.label("—  本期精选", 14f, 0xFFC2CCDF.toInt()))
            val title = ui.label("", 34f).apply { setSingleLine(); ellipsize = TextUtils.TruncateAt.END; marqueeRepeatLimit = -1; typeface = android.graphics.Typeface.DEFAULT_BOLD }
            copy.addView(title, LinearLayout.LayoutParams(-1, ui.pt(63)))
            val info = ui.label("", 17f, 0xFFABB8CE.toInt()).apply { setSingleLine(); ellipsize = TextUtils.TruncateAt.END }
            copy.addView(info, LinearLayout.LayoutParams(-1, ui.pt(30)))
            val button = ui.button("查看作品  ›", true, subtle = true) { books.firstOrNull()?.let { open(0, it) } }
            val buttonFocus = button.onFocusChangeListener
            button.setOnFocusChangeListener { view, focused ->
                buttonFocus?.onFocusChange(view, focused)
                title.ellipsize = if (focused) TextUtils.TruncateAt.MARQUEE else TextUtils.TruncateAt.END
                title.isSelected = focused
                if (focused) featureFocused()
            }
            button.setOnKeyListener { _, code, event -> event.action == KeyEvent.ACTION_DOWN && featureMove(code) }
            copy.addView(button, LinearLayout.LayoutParams(-2, ui.pt(49)).apply { topMargin = ui.pt(15) })
            hero.addView(copy, FrameLayout.LayoutParams(-1, -1))
            val covers = (0..2).map { index -> NovelCover(ui.context, ui, rotated = true).also { cover ->
                hero.addView(cover, FrameLayout.LayoutParams(ui.pt(120), ui.pt(180), Gravity.END or Gravity.TOP).apply {
                    rightMargin = ui.pt(30 + index * 75); topMargin = ui.pt(38 + if (index == 1) 0 else 15)
                })
                cover.rotation = (index - 1) * -8f
            } }
            root.addView(hero, LinearLayout.LayoutParams(-1, ui.pt(238)).apply { topMargin = ui.pt(10) })
            val count = ui.label("发现好故事", 25f).apply { setSingleLine(); ellipsize = TextUtils.TruncateAt.END; setPadding(0, ui.pt(14), 0, 0) }
            root.addView(count, LinearLayout.LayoutParams(-1, ui.pt(70)))
            return Header(root, title, info, button, covers, count)
        }
        override fun onBindViewHolder(holder: Header, position: Int) {
            val hideFeature = state.query.shelf || books.isEmpty()
            holder.root.layoutParams = RecyclerView.LayoutParams(-1, ui.pt(if (hideFeature) 80 else 318))
            holder.root.getChildAt(0).visibility = if (hideFeature) View.GONE else View.VISIBLE
            val book = books.firstOrNull(); holder.title.text = book?.title.orEmpty()
            holder.info.text = book?.let { listOf(it.author, it.tags.joinToString(" · ")).filter(String::isNotBlank).joinToString("  /  ") }.orEmpty()
            holder.button.visibility = if (book != null) View.VISIBLE else View.INVISIBLE
            holder.count.text = when {
                state.query.shelf && books.isEmpty() -> "书架还没有作品，可在详情页加入书架"
                state.query.keyword.isNotBlank() -> "搜索结果"
                else -> "发现好故事"
            }
            holder.covers.forEachIndexed { index, cover ->
                books.getOrNull(index)?.let { cover.visibility = View.VISIBLE; cover.bind(it) }
                    ?: run { cover.visibility = View.INVISIBLE; cover.clear() }
            }; schedule()
        }
        override fun onViewRecycled(holder: Header) { holder.covers.forEach { it.clear() }; super.onViewRecycled(holder) }
    }
    val recyclerAdapter = ConcatAdapter(ConcatAdapter.Config.Builder().setIsolateViewTypes(false).build(), header, posters, footer)
    fun submit(value: NovelCatalog, committed: () -> Unit) {
        val changed = state.books != value.books || state.query != value.query
        val headerChanged = state.query != value.query || state.books.take(3) != value.books.take(3)
        state = value
        if (headerChanged) header.notifyItemChanged(0)
        footer.submit(value.loading, value.error ?: "暂无相关作品".takeIf { value.ready && value.books.isEmpty() && !value.query.shelf })
        if (changed) posters.submitItems(value.books.map { PosterItem(it, it.id, it.title, it.cover, it.author, it.source.name, it.source.bookUrl(it.id), true) }, committed)
        else committed()
    }
    fun focus(list: RecyclerView, index: Int) = posters.focusCard(list, index)
    fun featureHasFocus(list: RecyclerView) = (list.findViewHolderForAdapterPosition(0) as? Header)?.button?.hasFocus() == true
    fun focusFeature(list: RecyclerView) = hasFeature && (list.findViewHolderForAdapterPosition(0) as? Header)?.button?.requestFocus() == true
    fun refreshFocus(list: RecyclerView?, suppressed: Boolean) {
        list ?: return
        if (suppressed) posters.clearFocusVisuals(list) else posters.setFocusedVisual(list, true, false)
    }
    fun loadOne(holder: RecyclerView.ViewHolder): Boolean = when (holder) {
        is Header -> holder.covers.any { it.loadPending(ui.pt(120), ui.pt(180)) }
        is PosterGridAdapter<*>.Holder -> holder.loadPendingCover()
        else -> false
    }
}
