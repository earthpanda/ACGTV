package com.earthpanda.acgtv

import android.content.Intent
import android.os.Bundle
import android.os.Parcelable
import android.view.Gravity
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.fragment.app.Fragment
import androidx.leanback.widget.VerticalGridView
import androidx.leanback.widget.ViewHolderTask
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MineFragment : Fragment(), TvPage {
    private data class Entry(val comic: Comic? = null, val novel: NovelBook? = null)
    private lateinit var ui: NovelUi
    private lateinit var navigation: GridNavigation
    private var novels = false
    private var favorites = false
    private var active = true
    private var grid: VerticalGridView? = null
    private var posters: PosterGridAdapter<Entry>? = null
    private var empty: LinearLayout? = null
    private var emptyTitle: TextView? = null
    private var emptyHint: TextView? = null
    private var discover: TextView? = null
    private var heading: TextView? = null
    private var spinner: LoadingIndicator? = null
    private val tabs = mutableListOf<Pair<RecyclerView, NovelTypeAdapter>>()
    private val positions = mutableMapOf<String, Pair<Parcelable?, Int>>()
    private var selectedIndex = 0
    private var preferredColumn = 0
    private var intended: Int? = null
    private var entries = emptyList<Entry>()
    private var load: Job? = null
    private var version = 0
    private var focusVersion = 0
    private var pendingFocus = false
    private var imagesPaused = false
    private val key get() = "$novels:$favorites"
    private val covers = Runnable { loadCovers() }
    private var loader: DeferredTabLoader<String>? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        novels = savedInstanceState?.getBoolean("novels") ?: false
        favorites = savedInstanceState?.getBoolean("favorites") ?: false
    }
    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean("novels", novels); outState.putBoolean("favorites", favorites)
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
                layoutManager = LinearLayoutManager(requireContext(), RecyclerView.HORIZONTAL, false)
                itemAnimator = null; setHasFixedSize(true)
                setPadding(ui.pt(5), ui.pt(5), ui.pt(20), ui.pt(5))
                if (!mediaRow) background = ui.shape(0xFF1D222D.toInt(), 14)
            }
            val adapter = NovelTypeAdapter(ui, items, { item, immediate ->
                if (item.id != (list.adapter as NovelTypeAdapter).selected) choose(item.id)
                if (immediate) loader?.flush()
            }, { if (mediaRow) focusTab() else focusContent() }, ::sidebar,
                underlined = mediaRow, up = if (mediaRow) null else ({ focusMediaTab() })).apply { selected = initial }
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
        val area = FrameLayout(requireContext()); root.addView(area, LinearLayout.LayoutParams(-1, 0, 1f))
        val list = createCatalogGrid(requireContext(), ui::pt, navigation).apply { setPadding(ui.pt(60), 0, ui.pt(40), ui.pt(24)) }
        grid = list
        val adapter = PosterGridAdapter<Entry>(ui::pt, { index, entry ->
            selectedIndex = index; savePosition()
            entry.novel?.let { startActivity(Intent(requireContext(), NovelDetailActivity::class.java).putNovel(it)) }
            entry.comic?.let { startActivity(it.detailIntent(requireContext())) }
        }, ::moveFrom, { navigation.animateFocus }, { navigation.suppressFocusVisuals }, ::scheduleCovers, { selectedIndex = it })
        posters = adapter; list.adapter = adapter
        list.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrollStateChanged(recyclerView: RecyclerView, newState: Int) {
                if (newState == RecyclerView.SCROLL_STATE_IDLE) scheduleCovers()
                else list.removeCallbacks(covers)
            }
        })
        area.addView(list, FrameLayout.LayoutParams(-1, -1))
        val panel = LinearLayout(requireContext()).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; setPadding(ui.pt(56), 0, ui.pt(56), ui.pt(130)) }
        panel.addView(ImageView(requireContext()).apply { setImageResource(R.drawable.nav_bookmark); setColorFilter(ui.muted) }, LinearLayout.LayoutParams(ui.pt(42), ui.pt(42)).apply { bottomMargin = ui.pt(28) })
        emptyTitle = ui.label("", 27f).apply { gravity = Gravity.CENTER; typeface = android.graphics.Typeface.DEFAULT_BOLD }.also { panel.addView(it) }
        emptyHint = ui.label("", 20f, ui.muted).apply { gravity = Gravity.CENTER }.also { panel.addView(it, LinearLayout.LayoutParams(-1, ui.pt(65))) }
        discover = ui.button("去发现好故事", true) { (activity as? MainActivity)?.discover(novels) }.also {
            panel.addView(it, LinearLayout.LayoutParams(-2, ui.pt(58)).apply { topMargin = ui.pt(14) })
        }
        empty = panel; area.addView(panel, FrameLayout.LayoutParams(-1, -1))
        spinner = LoadingIndicator(requireContext(), ui::pt).also { area.addView(it, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER)) }
        loader = DeferredTabLoader({ task, delay -> root.postDelayed(task, delay); Unit }, { root.removeCallbacks(it); Unit }, { refresh() })
        return root
    }
    private fun savePosition() { grid?.let { positions[key] = it.layoutManager?.onSaveInstanceState() to selectedIndex } }
    private fun select(novel: Boolean, favorite: Boolean) {
        savePosition(); novels = novel; favorites = favorite; pendingFocus = false; focusVersion++
        navigation.clear(); intended = null
        tabs.forEachIndexed { index, (list, adapter) ->
            adapter.selected = if (index == 0) { if (novels) "novel" else "comic" } else if (favorites) "favorite" else "history"
            adapter.refresh(list)
        }
        grid?.visibility = View.INVISIBLE; empty?.visibility = View.GONE; spinner?.visibility = View.VISIBLE
        loader?.select(key)
    }
    private fun refresh() {
        val query = key; val request = ++version; load?.cancel()
        val context = requireContext().applicationContext; val showNovels = novels; val showFavorites = favorites
        load = viewLifecycleOwner.lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                if (showNovels) NovelStore(context).let { if (showFavorites) it.favorites() else it.history() }.map { Entry(novel = it) }
                else ComicStore(context).let { if (showFavorites) it.favorites() else it.history() }.map { Entry(comic = it) }
            }
            if (request != version || query != key) return@launch
            entries = result; selectedIndex = (positions[query]?.second ?: 0).coerceIn(0, result.lastIndex.coerceAtLeast(0))
            preferredColumn = selectedIndex % COMIC_COLUMNS
            heading?.text = if (favorites) "收藏的故事" else "最近读过的故事"
            emptyTitle?.text = if (favorites) "给喜欢的故事留个位置" else "从一个好故事开始"
            emptyHint?.text = if (favorites) "在作品详情中加入收藏，就能在这里找到它。" else "读过的${if (novels) "小说" else "漫画"}会保存在这里，方便下次接着读。"
            empty?.visibility = if (result.isEmpty()) View.VISIBLE else View.GONE
            grid?.visibility = if (result.isEmpty()) View.GONE else View.VISIBLE
            spinner?.visibility = View.GONE
            posters?.submitItems(result.map { entry ->
                entry.novel?.let { PosterItem(entry, it.id, it.title, it.cover, it.author, it.source.name, it.source.bookUrl(it.id), true) }
                    ?: entry.comic!!.let { PosterItem(entry, it.id, it.title, it.cover, it.authors, it.source.name, if (it.source == Source.DOGE) "https://dogemanga.com/" else "") }
            }) {
                if (query != key || request != version) return@submitItems
                positions[query]?.first?.let { grid?.layoutManager?.onRestoreInstanceState(it) }
                if (pendingFocus) { pendingFocus = false; focusContent() }
                scheduleCovers()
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
        focusVersion++; intended = null; navigation.clear(); grid?.stopScroll()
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
        loader?.flush()
        if (load?.isActive == true) { pendingFocus = true; return }
        if (entries.isEmpty()) discover?.requestFocus() else moveTo(selectedIndex.coerceIn(entries.indices), false)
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
        if (active && view != null) refresh() else if (!active) { savePosition(); loader?.cancel(); navigation.clear(); intended = null; focusVersion++; grid?.removeCallbacks(covers); grid?.stopScroll() }
    }
    override fun onResume() { super.onResume(); if (active) refresh() }
    override fun onPause() { savePosition(); loader?.cancel(); focusVersion++; navigation.clear(); super.onPause() }
    override fun handleBack() = false
    override fun onDestroyView() {
        savePosition(); load?.cancel(); loader?.cancel(); loader = null; grid?.removeCallbacks(covers); grid?.adapter = null
        grid = null; posters = null; empty = null; emptyTitle = null; emptyHint = null; discover = null; heading = null; spinner = null; tabs.clear()
        super.onDestroyView()
    }
}
