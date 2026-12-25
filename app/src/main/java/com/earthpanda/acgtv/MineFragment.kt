package com.earthpanda.acgtv

import android.content.Intent
import android.os.Bundle
import android.os.Parcelable
import android.view.Gravity
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.fragment.app.Fragment
import androidx.leanback.widget.VerticalGridView
import androidx.leanback.widget.ViewHolderTask
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MineFragment : Fragment(), TvPage {
    private data class Entry(val comic: Comic? = null, val novel: NovelBook? = null)
    private enum class FocusArea { MEDIA, FILTER, CONTENT }
    private lateinit var ui: NovelUi
    private lateinit var navigation: GridNavigation
    private var novels = false
    private var favorites = false
    private var active = true
    private class ShelfPage(
        val root: FrameLayout, val grid: VerticalGridView, val novels: Boolean, val favorites: Boolean,
    ) {
        lateinit var posters: PosterGridAdapter<Entry>
        lateinit var empty: LinearLayout
        lateinit var discover: TextView
        lateinit var spinner: LoadingIndicator
        var entries = emptyList<Entry>()
        var selectedIndex = 0
        var preferredColumn = 0
        var ready = false
        var load: Job? = null
    }
    private var area: FrameLayout? = null
    private val pages = mutableMapOf<String, ShelfPage>()
    private val mediaViews = mutableMapOf<Boolean, FrameLayout>()
    private val page get() = pages[key]
    private val grid get() = page?.grid
    private val posters get() = page?.posters
    private val entries get() = page?.entries.orEmpty()
    private var selectedIndex: Int
        get() = page?.selectedIndex ?: 0
        set(value) { page?.selectedIndex = value }
    private var preferredColumn: Int
        get() = page?.preferredColumn ?: 0
        set(value) { page?.preferredColumn = value }
    private var heading: TextView? = null
    private val tabs = mutableListOf<Pair<RecyclerView, NovelTypeAdapter>>()
    private val positions = mutableMapOf<String, Pair<Parcelable?, Int>>()
    private var intended: Int? = null
    private var focusVersion = 0
    private var pendingFocus = false
    private var imagesPaused = false
    private var lastFocusArea = FocusArea.MEDIA
    private val key get() = "$novels:$favorites"
    private val covers = Runnable { loadCovers() }
    private val focusObserver = ViewTreeObserver.OnGlobalFocusChangeListener { _, focused ->
        if (active && focused != null) {
            fun belongsTo(root: View?): Boolean {
                var child: View? = focused
                while (child != null) {
                    if (child === root) return true
                    child = child.parent as? View
                }
                return false
            }
            when {
                belongsTo(tabs.firstOrNull()?.first) -> lastFocusArea = FocusArea.MEDIA
                belongsTo(tabs.lastOrNull()?.first) -> lastFocusArea = FocusArea.FILTER
                belongsTo(page?.root) -> lastFocusArea = FocusArea.CONTENT
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        novels = savedInstanceState?.getBoolean("novels") ?: false
        favorites = savedInstanceState?.getBoolean("favorites") ?: false
        lastFocusArea = FocusArea.entries.firstOrNull { it.name == savedInstanceState?.getString("shelfFocus") } ?: FocusArea.MEDIA
    }
    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean("novels", novels); outState.putBoolean("favorites", favorites)
        outState.putString("shelfFocus", lastFocusArea.name)
        super.onSaveInstanceState(outState)
    }
    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        ui = NovelUi(requireContext()); navigation = GridNavigation(resources.displayMetrics.xdpi / 72f)
        val root = LinearLayout(requireContext()).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(ui.background) }
        val header = LinearLayout(requireContext()).apply { orientation = LinearLayout.VERTICAL; setPadding(ui.pt(56), ui.pt(35), ui.pt(56), ui.pt(12)) }
        header.addView(ui.label("属于你的另一个世界", 14f, ui.muted))
        header.addView(ui.label("我的书架", 38f).apply { typeface = android.graphics.Typeface.DEFAULT_BOLD }, LinearLayout.LayoutParams(-1, ui.pt(72)))
        fun tabRow(items: List<NovelCategory>, initial: String, choose: (String) -> Unit): RecyclerView {
            val mediaRow = tabs.isEmpty()
            val list = RecyclerView(requireContext()).apply {
                layoutManager = TabLayoutManager(requireContext())
                itemAnimator = null; setHasFixedSize(true)
                setPadding(ui.pt(5), ui.pt(5), ui.pt(5), ui.pt(5))
                if (!mediaRow) background = ui.shape(0xFF1D222D.toInt(), 14)
            }
            val adapter = NovelTypeAdapter(ui, items, { item, _ ->
                if (item.id != (list.adapter as NovelTypeAdapter).selected) choose(item.id)
            }, { if (mediaRow) focusTab() else focusItems() }, ::sidebar,
                underlined = mediaRow, up = if (mediaRow) null else ({ focusMediaTab() }), allowLeftExit = mediaRow).apply { selected = initial }
            list.adapter = adapter; tabs.add(list to adapter)
            return list
        }
        val mediaTabs = tabRow(listOf(NovelCategory("comic", "漫画"), NovelCategory("novel", "小说")), if (novels) "novel" else "comic") { id -> select(id == "novel", favorites) }
        header.addView(mediaTabs, LinearLayout.LayoutParams(-1, ui.pt(68)).apply { bottomMargin = ui.pt(8) })
        header.addView(View(requireContext()).apply { setBackgroundColor(0xFF29303A.toInt()) }, LinearLayout.LayoutParams(-1, ui.pt(1).coerceAtLeast(1)))
        val filterRow = LinearLayout(requireContext()).apply { gravity = Gravity.CENTER_VERTICAL }
        heading = ui.label("最近读过的故事", 25f).also { filterRow.addView(it, LinearLayout.LayoutParams(0, -2, 1f)) }
        val filterTabs = tabRow(listOf(NovelCategory("history", "最近阅读"), NovelCategory("favorite", "我的收藏")), if (favorites) "favorite" else "history") { id -> select(novels, id == "favorite") }
        filterRow.addView(filterTabs, LinearLayout.LayoutParams(-2, ui.pt(61)))
        header.addView(filterRow, LinearLayout.LayoutParams(-1, ui.pt(76)).apply { topMargin = ui.pt(12) })
        root.addView(header)
        area = FrameLayout(requireContext()).also { root.addView(it, LinearLayout.LayoutParams(-1, 0, 1f)) }
        showPage()
        return root
    }
    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        view.viewTreeObserver.addOnGlobalFocusChangeListener(focusObserver)
    }
    private fun createPage(): ShelfPage {
        val media = mediaViews.getOrPut(novels) {
            FrameLayout(requireContext()).also { area!!.addView(it, FrameLayout.LayoutParams(-1, -1)) }
        }
        val root = FrameLayout(requireContext())
        val list = createCatalogGrid(requireContext(), ui::pt, navigation).apply { setPadding(ui.pt(60), 0, ui.pt(40), ui.pt(24)) }
        val shelf = ShelfPage(root, list, novels, favorites)
        positions[key]?.let { shelf.selectedIndex = it.second; shelf.preferredColumn = it.second % COMIC_COLUMNS }
        shelf.posters = PosterGridAdapter(ui::pt, { index, entry ->
            shelf.selectedIndex = index; savePosition()
            entry.novel?.let { startActivity(Intent(requireContext(), NovelDetailActivity::class.java).putNovel(it)) }
            entry.comic?.let { startActivity(it.detailIntent(requireContext())) }
        }, { index, key -> if (page === shelf) moveFrom(index, key) else true },
            { navigation.animateFocus }, { navigation.suppressFocusVisuals },
            { if (page === shelf) scheduleCovers() }, { shelf.selectedIndex = it })
        list.adapter = shelf.posters
        list.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrollStateChanged(recyclerView: RecyclerView, newState: Int) {
                if (page === shelf && newState == RecyclerView.SCROLL_STATE_IDLE) scheduleCovers()
                else list.removeCallbacks(covers)
            }
        })
        root.addView(list, FrameLayout.LayoutParams(-1, -1))
        val panel = LinearLayout(requireContext()).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; setPadding(ui.pt(56), 0, ui.pt(56), ui.pt(130)) }
        panel.addView(ImageView(requireContext()).apply { setImageResource(R.drawable.nav_bookmark); setColorFilter(ui.muted) }, LinearLayout.LayoutParams(ui.pt(42), ui.pt(42)).apply { bottomMargin = ui.pt(28) })
        panel.addView(ui.label(if (favorites) "给喜欢的故事留个位置" else "从一个好故事开始", 27f).apply { gravity = Gravity.CENTER; typeface = android.graphics.Typeface.DEFAULT_BOLD })
        panel.addView(ui.label(if (favorites) "在作品详情中加入收藏，就能在这里找到它。" else "读过的${if (novels) "小说" else "漫画"}会保存在这里，方便下次接着读。", 20f, ui.muted).apply { gravity = Gravity.CENTER }, LinearLayout.LayoutParams(-1, ui.pt(65)))
        shelf.discover = ui.button("去发现好故事", true) { (activity as? MainActivity)?.discover(shelf.novels) }.also {
            it.setOnKeyListener { _, key, event ->
                if (event.action != KeyEvent.ACTION_DOWN) false
                else when (key) {
                    KeyEvent.KEYCODE_DPAD_UP -> { focusTab(); true }
                    KeyEvent.KEYCODE_DPAD_LEFT -> { sidebar(); true }
                    else -> false
                }
            }
            panel.addView(it, LinearLayout.LayoutParams(-2, ui.pt(58)).apply { topMargin = ui.pt(14) })
        }
        shelf.empty = panel; root.addView(panel, FrameLayout.LayoutParams(-1, -1))
        shelf.spinner = LoadingIndicator(requireContext(), ui::pt).also { root.addView(it, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER)) }
        list.visibility = View.GONE; panel.visibility = View.GONE
        media.addView(root, FrameLayout.LayoutParams(-1, -1))
        if (BuildConfig.DEBUG) android.util.Log.d("ACGTVShelf", "create media=$novels favorite=$favorites view=${System.identityHashCode(list)}")
        return shelf
    }
    private fun showPage() {
        val shelf = pages.getOrPut(key) { createPage() }
        mediaViews.forEach { (media, view) -> view.visibility = if (media == novels) View.VISIBLE else View.GONE }
        pages.values.forEach { it.root.visibility = if (it === shelf) View.VISIBLE else View.GONE }
        heading?.text = if (favorites) "收藏的故事" else "最近读过的故事"
        if (BuildConfig.DEBUG) android.util.Log.d("ACGTVShelf", "show media=$novels favorite=$favorites ready=${shelf.ready} view=${System.identityHashCode(shelf.grid)}")
        scheduleCovers()
    }
    private fun savePosition() { grid?.let { positions[key] = it.layoutManager?.onSaveInstanceState() to selectedIndex } }
    private fun select(novel: Boolean, favorite: Boolean) {
        if (novel == novels && favorite == favorites) return
        savePosition(); leaveResults(); grid?.removeCallbacks(covers)
        novels = novel; favorites = favorite
        tabs.forEachIndexed { index, (list, adapter) ->
            adapter.selected = if (index == 0) { if (novels) "novel" else "comic" } else if (favorites) "favorite" else "history"
            adapter.refresh(list)
        }
        showPage()
        refresh()
    }
    private fun refresh() {
        val shelf = page ?: return
        if (shelf.load?.isActive == true) return
        val query = key
        val context = requireContext().applicationContext
        shelf.load = viewLifecycleOwner.lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                if (shelf.novels) NovelStore(context).let { if (shelf.favorites) it.favorites() else it.history() }.map { Entry(novel = it) }
                else ComicStore(context).let { if (shelf.favorites) it.favorites() else it.history() }.map { Entry(comic = it) }
            }
            if (shelf.ready && shelf.entries == result) {
                if (page === shelf) scheduleCovers()
                return@launch
            }
            val first = !shelf.ready
            val savedLayout = if (first) positions[query]?.first else shelf.grid.layoutManager?.onSaveInstanceState()
            val focused = shelf.grid.hasFocus()
            val selected = shelf.entries.getOrNull(shelf.selectedIndex)
            val retainedIndex = result.indexOfFirst { entry ->
                if (selected?.novel != null) entry.novel?.let { it.id == selected.novel.id && it.source == selected.novel.source } == true
                else selected?.comic != null && entry.comic?.let { it.id == selected.comic.id && it.source == selected.comic.source } == true
            }
            shelf.entries = result
            shelf.selectedIndex = (if (retainedIndex >= 0) retainedIndex else shelf.selectedIndex).coerceIn(0, result.lastIndex.coerceAtLeast(0))
            val focusRequest = focusVersion
            shelf.posters.submitItems(result.map { entry ->
                entry.novel?.let { PosterItem(entry, it.id, it.title, it.cover, it.author, it.source.name, it.source.bookUrl(it.id), true) }
                    ?: entry.comic!!.let { PosterItem(entry, it.id, it.title, it.cover, it.authors, it.source.name, if (it.source == Source.DOGE) "https://dogemanga.com/" else "") }
            }) {
                if (BuildConfig.DEBUG) android.util.Log.d("ACGTVShelf", "bind media=${shelf.novels} favorite=${shelf.favorites} count=${result.size} first=$first")
                shelf.ready = true
                savedLayout?.let { shelf.grid.layoutManager?.onRestoreInstanceState(it) }
                shelf.empty.visibility = if (result.isEmpty()) View.VISIBLE else View.GONE
                shelf.grid.visibility = if (result.isEmpty()) View.GONE else View.VISIBLE
                shelf.spinner.visibility = View.GONE
                if (page === shelf && active) {
                    if (pendingFocus || (focused && focusRequest == focusVersion)) { pendingFocus = false; focusItems() }
                    scheduleCovers()
                }
            }
        }
    }
    private fun moveFrom(index: Int, key: Int): Boolean {
        val current = intended ?: index
        when (key) {
            KeyEvent.KEYCODE_DPAD_LEFT -> if (current % COMIC_COLUMNS == 0) sidebar() else { preferredColumn = current % COMIC_COLUMNS - 1; moveTo(current - 1) }
            KeyEvent.KEYCODE_DPAD_RIGHT -> if (current % COMIC_COLUMNS < COMIC_COLUMNS - 1 && current < entries.lastIndex) { preferredColumn = current % COMIC_COLUMNS + 1; moveTo(current + 1) }
            KeyEvent.KEYCODE_DPAD_UP -> if (current < COMIC_COLUMNS) focusTab() else moveTo(((current / COMIC_COLUMNS - 1) * COMIC_COLUMNS + preferredColumn).coerceAtMost(entries.lastIndex))
            KeyEvent.KEYCODE_DPAD_DOWN -> if (current / COMIC_COLUMNS < entries.lastIndex / COMIC_COLUMNS) moveTo(((current / COMIC_COLUMNS + 1) * COMIC_COLUMNS + preferredColumn).coerceAtMost(entries.lastIndex))
            else -> return false
        }; return true
    }
    private fun leaveResults() {
        pendingFocus = false; focusVersion++; intended = null; navigation.clear(); grid?.stopScroll()
        grid?.let { posters?.clearFocusVisuals(it) }; scheduleCovers()
    }
    private fun sidebar() { leaveResults(); (activity as? MainActivity)?.focusSidebar() }
    private fun focusTab() {
        leaveResults()
        tabs.lastOrNull()?.let { (list, adapter) ->
            list.findViewHolderForAdapterPosition(adapter.items.indexOfFirst { it.id == adapter.selected })?.itemView?.requestFocus()
        }
    }
    private fun focusMediaTab() {
        leaveResults()
        tabs.firstOrNull()?.let { (list, adapter) ->
            list.findViewHolderForAdapterPosition(adapter.items.indexOfFirst { it.id == adapter.selected })?.itemView?.requestFocus()
        }
    }
    private fun moveTo(index: Int, smooth: Boolean = true) {
        val list = grid ?: return; val request = ++focusVersion; intended = index
        navigation.suppressFocusVisuals = true; posters?.clearFocusVisuals(list)
        val task = object : ViewHolderTask {
            override fun run(holder: RecyclerView.ViewHolder) {
                if (request != focusVersion || !active) return
                posters?.focusCard(list, index); selectedIndex = index
                navigation.suppressFocusVisuals = navigation.isHeld
                if (!navigation.isHeld) { intended = null; posters?.setFocusedVisual(list, true, false) }
                scheduleCovers()
            }
        }
        if (smooth) list.setSelectedPositionSmooth(index / COMIC_COLUMNS, task) else list.setSelectedPosition(index / COMIC_COLUMNS, task)
    }
    private fun scheduleCovers() { grid?.let { it.removeCallbacks(covers); if (active) it.postDelayed(covers, 70L) } }
    private fun loadCovers() {
        val list = grid ?: return
        if (!active || !isResumed || navigation.isHeld || list.scrollState != RecyclerView.SCROLL_STATE_IDLE) return
        if (imagesPaused) { Glide.with(this).resumeRequests(); imagesPaused = false }
        for (i in 0 until list.childCount) {
            val child = list.getChildAt(i)
            if (child.bottom > 0 && child.top < list.height && (list.getChildViewHolder(child) as? PosterGridAdapter<*>.Holder)?.loadPendingCover() == true) {
                list.postOnAnimation(covers); return
            }
        }
    }
    override fun focusContent() {
        when (lastFocusArea) {
            FocusArea.MEDIA -> focusMediaTab()
            FocusArea.FILTER -> focusTab()
            FocusArea.CONTENT -> focusItems()
        }
    }
    private fun focusItems() {
        lastFocusArea = FocusArea.CONTENT
        if (page?.ready != true) { pendingFocus = true; refresh(); return }
        if (entries.isEmpty()) page?.discover?.requestFocus() else moveTo(selectedIndex.coerceIn(entries.indices), false)
    }
    override fun handleKeyEvent(event: KeyEvent): Boolean {
        if (grid?.hasFocus() == true && navigation.isReversing(event)) {
            focusVersion++; grid?.stopScroll(); intended = null
            posters?.focusedIndex(grid!!)?.let { selectedIndex = it; preferredColumn = it % COMIC_COLUMNS }
        }
        if (grid?.hasFocus() == true || event.action == KeyEvent.ACTION_UP) navigation.onKey(event)
        if (navigation.isHeld) {
            navigation.suppressFocusVisuals = true; grid?.let { posters?.clearFocusVisuals(it) }
            if (!imagesPaused) { Glide.with(this).pauseRequests(); imagesPaused = true }
        } else if (event.action == KeyEvent.ACTION_UP) { intended?.let { moveTo(it, false) }; scheduleCovers() }
        return false
    }
    override fun setPageActive(active: Boolean) {
        this.active = active
        if (active && view != null) refresh() else if (!active) { savePosition(); leaveResults(); grid?.removeCallbacks(covers) }
    }
    override fun onResume() { super.onResume(); if (active) refresh() }
    override fun onPause() { savePosition(); leaveResults(); grid?.removeCallbacks(covers); super.onPause() }
    override fun handleBack() = false
    override fun onDestroyView() {
        view?.viewTreeObserver?.removeOnGlobalFocusChangeListener(focusObserver)
        savePosition()
        pages.values.forEach { it.load?.cancel(); it.grid.removeCallbacks(covers); it.grid.adapter = null }
        if (imagesPaused) { Glide.with(this).resumeRequests(); imagesPaused = false }
        pages.clear(); mediaViews.clear(); area = null; heading = null; tabs.clear()
        super.onDestroyView()
    }
}
