package com.earthpanda.acgtv

import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.os.Parcelable
import android.text.TextUtils
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.fragment.app.Fragment
import androidx.leanback.widget.VerticalGridView
import androidx.leanback.widget.ViewHolderTask
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.RecyclerView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.core.view.doOnPreDraw
import com.bumptech.glide.Glide
import kotlinx.coroutines.launch

open class NovelsFragment : Fragment(), TvPage {
    protected open val novelSource = NovelSource.LINOVEL
    private val model by lazy { ViewModelProvider(this)[NovelLibraryModel::class.java] }
    private lateinit var ui: NovelUi
    private lateinit var navigation: GridNavigation
    private var grid: VerticalGridView? = null
    private var adapter: NovelCatalogAdapter? = null
    private var loader: DeferredTabLoader<NovelQuery>? = null
    private var active = true
    private var desired = NovelQuery()
    private var displayed: NovelQuery? = null
    private val positions = mutableMapOf<NovelQuery, Pair<Parcelable?, Int>>()
    private val contentFocusQueries = mutableSetOf<NovelQuery>()
    private val featureFocusQueries = mutableSetOf<NovelQuery>()
    private val pagination = PaginationTrigger()
    private var forwardNavigation = false
    private var types: RecyclerView? = null
    private var typeAdapter: NovelTypeAdapter? = null
    private var typeLayout: Parcelable? = null
    private var warmed = 0
    private var measuredBooks = -1
    private var imagesPaused = false
    protected open val shelfRoot = false
    private val prewarm = object : Runnable {
        override fun run() {
            val list = grid ?: return
            if (!active || !isResumed || navigation.isHeld || list.scrollState != RecyclerView.SCROLL_STATE_IDLE || warmed >= COMIC_COLUMNS * 2) return
            adapter?.posters?.prewarmStep(list); warmed++; list.postOnAnimation(this)
        }
    }
    private var title: TextView? = null
    private var focusVersion = 0
    private var focusedIndex = 0
    private var intendedIndex: Int? = null
    private var preferredColumn = 0
    private var pendingFocus = false
    private var pendingFeatureFocus = false
    private var restoredQuery: NovelQuery? = null
    private var options: LinearLayout? = null
    private val covers = Runnable { loadCoverStep() }
    private val more = object : Runnable {
        override fun run() {
            val list = grid ?: return
            if (!active || !isResumed) return
            if (list.isComputingLayout) { list.postOnAnimation(this); return }
            val value = model.state.value
            if (!value.ready || value.loading || value.error != null || value.next == null || !pagination.pending) return
            val posters = adapter?.posters ?: return
            if (!NovelPagingPolicy.nearEnd(value.books.size, list.lastVisibleRow(posters))) return
            if (!pagination.consume()) return
            model.more()
        }
    }
    private fun scheduleMore() { grid?.let { it.removeCallbacks(more); if (active) it.postOnAnimation(more) } }
    private val focusObserver = ViewTreeObserver.OnGlobalFocusChangeListener { _, _ ->
        if (active && isResumed && grid?.hasFocus() != true) { releaseNavigation(); scheduleCovers() }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        desired = NovelQuery(novelSource,
            false, savedInstanceState?.getString("keyword").orEmpty(), shelf = shelfRoot,
            category = savedInstanceState?.getString("category") ?: novelSource.categories.first().id)
        if (savedInstanceState?.getBoolean("contentFocused") == true) contentFocusQueries.add(desired)
        if (savedInstanceState?.getBoolean("featureFocused") == true) featureFocusQueries.add(desired)
    }
    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("novel-source", desired.source.name); outState.putBoolean("recent", desired.recent)
        outState.putString("keyword", desired.keyword); super.onSaveInstanceState(outState)
        outState.putString("category", desired.category)
        outState.putBoolean("contentFocused", desired in contentFocusQueries)
        outState.putBoolean("featureFocused", desired in featureFocusQueries)
    }
    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        val viewStarted = android.os.SystemClock.elapsedRealtime()
        warmed = 0
        measuredBooks = -1
        ui = NovelUi(requireContext()); navigation = GridNavigation(resources.displayMetrics.xdpi / 72f)
        val root = LinearLayout(requireContext()).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(ui.background) }
        val header = LinearLayout(requireContext()).apply { orientation = LinearLayout.VERTICAL; setPadding(ui.pt(56), ui.pt(35), ui.pt(56), ui.pt(12)) }
        val heading = LinearLayout(requireContext()).apply { gravity = Gravity.CENTER_VERTICAL }
        val copy = LinearLayout(requireContext()).apply { orientation = LinearLayout.VERTICAL }
        copy.addView(ui.label("属于你的另一个世界", 14f, ui.muted))
        title = ui.label("轻小说", 38f).apply { setPadding(0, ui.pt(7), 0, ui.pt(8)); typeface = android.graphics.Typeface.DEFAULT_BOLD }
        copy.addView(title)
        heading.addView(copy, LinearLayout.LayoutParams(0, -2, 1f))
        header.addView(heading)
        val options = LinearLayout(requireContext()).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        this.options = options
        val categoryList = RecyclerView(requireContext()).apply {
            layoutManager = TabLayoutManager(requireContext()).apply { initialPrefetchItemCount = 4 }
            setHasFixedSize(true); itemAnimator = null; clipToPadding = false; clipChildren = false
            setPadding(ui.pt(5), ui.pt(5), ui.pt(5), ui.pt(5))
            background = ui.shape(0xFF1D222D.toInt(), 14)
        }
        typeAdapter = NovelTypeAdapter(ui, novelSource.categories, { category, immediate -> select(desired.copy(category = category.id, keyword = ""), immediate) }, ::focusContent, {
            releaseNavigation(); focusVersion++; pendingFocus = false; pendingFeatureFocus = false
            (activity as? MainActivity)?.focusSidebar()
        }, allowLeftExit = true)
        categoryList.adapter = typeAdapter
        types = categoryList
        typeLayout?.let { categoryList.layoutManager?.onRestoreInstanceState(it) }
        val categoryArea = FrameLayout(requireContext())
        categoryArea.addView(categoryList, FrameLayout.LayoutParams(-2, ui.pt(61), Gravity.START))
        options.addView(categoryArea, LinearLayout.LayoutParams(0, ui.pt(61), 1f))
        options.setPadding(0, ui.pt(5), 0, ui.pt(4))
        options.addView(ui.label("简体 · 原创轻小说", 16f, ui.muted), LinearLayout.LayoutParams(-2, -2).apply { marginStart = ui.pt(28) })
        header.addView(options); root.addView(header)
        val list = createCatalogGrid(requireContext(), ui::pt, navigation).apply {
            setPadding(ui.pt(60), 0, ui.pt(40), 0)
        }
        grid = list
        list.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> { pagination.touchStart(event.y); focusVersion++ }
                MotionEvent.ACTION_MOVE -> pagination.touchMove(event.y, model.state.value.loading)
                MotionEvent.ACTION_UP -> pagination.touchEnd()
                MotionEvent.ACTION_CANCEL -> pagination.cancel()
            }
            false
        }
        adapter = NovelCatalogAdapter(ui, { index, book ->
            focusedIndex = index; savePosition()
            startActivity(Intent(requireContext(), NovelDetailActivity::class.java).putNovel(book))
        }, { index ->
            focusedIndex = index
            displayed?.let { contentFocusQueries.add(it); featureFocusQueries.remove(it); positions[it] = list.layoutManager?.onSaveInstanceState() to index }
            if (forwardNavigation && index >= (adapter?.books?.size ?: 0) - 12) scheduleMore()
        }, ::moveFrom, { navigation.suppressFocusVisuals }, { navigation.animateFocus }, ::scheduleCovers, { model.retry() }, {
            displayed?.let { contentFocusQueries.add(it); featureFocusQueries.add(it) }
        }, ::moveFromFeature)
        list.adapter = adapter?.recyclerAdapter
        list.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrollStateChanged(recyclerView: RecyclerView, newState: Int) { if (newState == RecyclerView.SCROLL_STATE_IDLE) { scheduleCovers(); list.post(prewarm) } }
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                if (dy < 0) { pagination.cancel(); list.removeCallbacks(more) }
                else if (dy > 0 && active) scheduleMore()
            }
        })
        list.addItemDecoration(object : RecyclerView.ItemDecoration() {
            override fun getItemOffsets(outRect: android.graphics.Rect, view: View, parent: RecyclerView, state: RecyclerView.State) {
                val holder = parent.getChildViewHolder(view)
                outRect.set(0, 0, 0, if (holder.bindingAdapter === adapter?.posters && holder.bindingAdapterPosition == (adapter?.posters?.itemCount ?: 0) - 1) ui.pt(24) else 0)
            }
        })
        root.addView(list, LinearLayout.LayoutParams(-1, 0, 1f))
        if (BuildConfig.DEBUG) android.util.Log.w("ACGTVNovel", "library_view source=$novelSource create_ms=${android.os.SystemClock.elapsedRealtime()-viewStarted}")
        return root
    }
    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        view.viewTreeObserver.addOnGlobalFocusChangeListener(focusObserver)
        loader = DeferredTabLoader({ task, delay -> view.postDelayed(task, delay); Unit }, { view.removeCallbacks(it); Unit }, ::show)
        show(desired)
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) { model.state.collect { if (active && it.query == desired) render(it) } }
        }
    }
    private fun select(query: NovelQuery, immediate: Boolean = false) {
        if (desired == query && displayed == query && loader?.isPending != true) return
        savePosition(); desired = query; focusVersion++; pendingFocus = false; pendingFeatureFocus = false; releaseNavigation()
        updateTabs(); loader?.select(query); if (immediate) loader?.flush()
    }
    private fun show(query: NovelQuery) { desired = query; if (query.shelf) viewLifecycleOwner.lifecycleScope.launch { model.shelf(query, NovelStore(requireContext()).favorites()) } else model.select(query); if (active) render(model.state.value); updateTabs() }
    private fun render(value: NovelCatalog) {
        val list = grid ?: return
        val changed = displayed != value.query
        val previousBooks = adapter?.books.orEmpty()
        val featureHadFocus = !changed && adapter?.featureHasFocus(list) == true
        val focusKey = if (!changed && list.hasFocus() && !featureHadFocus) previousBooks.getOrNull(focusedIndex)?.key else null
        val navigationVersion = focusVersion
        if (changed) { displayed = value.query; restoredQuery = null; focusedIndex = positions[value.query]?.second ?: 0; preferredColumn = focusedIndex % COMIC_COLUMNS; pagination.cancel() }
        title?.text = if (value.query.shelf) "我的书架" else if (value.query.keyword.isBlank()) novelSource.label else "搜索 · ${value.query.keyword}"
        options?.visibility = if (value.query.shelf) View.GONE else View.VISIBLE
        val submitted = android.os.SystemClock.elapsedRealtime()
        val measure = BuildConfig.DEBUG && value.books.isNotEmpty() && (changed || measuredBooks != value.books.size)
        adapter?.submit(value) {
            if (displayed != value.query || grid !== list) return@submit
            if (restoredQuery != value.query && value.books.isNotEmpty()) { positions[value.query]?.first?.let { list.layoutManager?.onRestoreInstanceState(it) }; restoredQuery = value.query }
            if (pendingFocus && value.books.isNotEmpty()) {
                val feature = pendingFeatureFocus; pendingFocus = false; pendingFeatureFocus = false
                if (!feature || !focusFeature()) moveTo(focusedIndex.coerceIn(value.books.indices), false)
            }
            if (featureHadFocus && navigationVersion == focusVersion && active && isResumed && adapter?.featureHasFocus(list) != true) focusFeature()
            if (focusKey != null && navigationVersion == focusVersion && active && isResumed && !navigation.isHeld) {
                val refreshedIndex = value.books.indexOfFirst { it.key == focusKey }
                if (refreshedIndex >= 0 && adapter?.posters?.focusedIndex(list) != refreshedIndex) {
                    preferredColumn = refreshedIndex % COMIC_COLUMNS; moveTo(refreshedIndex, false)
                }
            }
            scheduleCovers()
            if (value.ready && !value.loading && value.error == null) scheduleMore()
            if (measure) {
                measuredBooks = value.books.size
                val committed = android.os.SystemClock.elapsedRealtime()
                list.doOnPreDraw {
                    android.util.Log.w("ACGTVNovel", "catalog_draw source=${value.query.source} category=${value.query.category} books=${value.books.size} commit_ms=${committed-submitted} frame_ms=${android.os.SystemClock.elapsedRealtime()-submitted} attached_rows=${list.childCount}")
                }
            }
        }
    }
    private fun updateTabs() {
        typeAdapter?.selected = desired.category
        types?.let { typeAdapter?.refresh(it) }
    }
    private fun focusSelectedType(preservePending: Boolean = false) {
        val list = types ?: return
        if (!preservePending) { pendingFocus = false; pendingFeatureFocus = false }
        val version = ++focusVersion
        releaseNavigation(); grid?.stopScroll(); list.stopScroll()
        val index = novelSource.categories.indexOfFirst { it.id == desired.category }.coerceAtLeast(0)
        list.scrollToPosition(index)
        list.post { if (version == focusVersion && active && isResumed) list.findViewHolderForAdapterPosition(index)?.itemView?.requestFocus() }
    }
    private fun moveFromFeature(key: Int): Boolean = when (key) {
        KeyEvent.KEYCODE_DPAD_UP -> { focusSelectedType(); true }
        KeyEvent.KEYCODE_DPAD_DOWN -> {
            adapter?.books?.takeIf { it.isNotEmpty() }?.let { moveTo(preferredColumn.coerceAtMost(it.lastIndex), false) }; true
        }
        KeyEvent.KEYCODE_DPAD_LEFT -> {
            focusVersion++; pendingFocus = false; pendingFeatureFocus = false; releaseNavigation(); grid?.stopScroll()
            (activity as? MainActivity)?.focusSidebar(); true
        }
        KeyEvent.KEYCODE_DPAD_RIGHT -> { focusVersion++; releaseNavigation(); grid?.stopScroll(); true }
        else -> false
    }
    private fun focusFeature(): Boolean {
        val list = grid ?: return false
        if (adapter?.hasFeature != true) return false
        val version = ++focusVersion
        releaseNavigation(); pagination.cancel(); list.stopScroll()
        fun position(remaining: Int) {
            if (version != focusVersion || !active || !isResumed) return
            if (list.isComputingLayout || list.isLayoutRequested || list.hasPendingAdapterUpdates()) {
                if (remaining > 0) list.postOnAnimation { position(remaining - 1) }
                return
            }
            list.setSelectedPosition(0, object : ViewHolderTask {
                override fun run(holder: RecyclerView.ViewHolder) { if (version == focusVersion && active) adapter?.focusFeature(list) }
            })
        }
        position(12)
        return true
    }
    private fun savePosition() { displayed?.let { query -> grid?.let { list -> positions[query] = list.layoutManager?.onSaveInstanceState() to focusedIndex } } }
    private fun moveFrom(index: Int, key: Int): Boolean {
        val count = adapter?.books?.size ?: return false
        if (count == 0) return false
        val current = intendedIndex ?: index
        when (key) {
            KeyEvent.KEYCODE_DPAD_LEFT -> {
                if (current % COMIC_COLUMNS == 0) { (activity as? MainActivity)?.focusSidebar(); return true }
                preferredColumn = current % COMIC_COLUMNS - 1; moveTo(current - 1)
            }
            KeyEvent.KEYCODE_DPAD_RIGHT -> { if (current % COMIC_COLUMNS < COMIC_COLUMNS - 1 && current + 1 < count) { preferredColumn = current % COMIC_COLUMNS + 1; moveTo(current + 1) } }
            KeyEvent.KEYCODE_DPAD_UP -> {
                if (current / COMIC_COLUMNS == 0) { preferredColumn = current % COMIC_COLUMNS; if (!focusFeature()) focusSelectedType(); return true }
                moveTo(((current / COMIC_COLUMNS - 1) * COMIC_COLUMNS + preferredColumn).coerceAtMost(count - 1))
            }
            KeyEvent.KEYCODE_DPAD_DOWN -> {
                if (current / COMIC_COLUMNS < (count - 1) / COMIC_COLUMNS) moveTo(((current / COMIC_COLUMNS + 1) * COMIC_COLUMNS + preferredColumn).coerceAtMost(count - 1))
                else { scheduleMore(); return true }
            }
            else -> return false
        }; return true
    }
    private fun moveTo(index: Int, smooth: Boolean = true) {
        val list = grid ?: return; val value = index.coerceIn(0, (adapter?.books?.lastIndex ?: 0).coerceAtLeast(0))
        intendedIndex = value; navigation.suppressFocusVisuals = true; adapter?.refreshFocus(list, navigation.suppressFocusVisuals)
        val version = ++focusVersion
        val task = object : ViewHolderTask {
            override fun run(holder: RecyclerView.ViewHolder) {
                if (version != focusVersion || !active) return
                adapter?.focus(list, value); focusedIndex = value
                navigation.suppressFocusVisuals = navigation.isHeld
                adapter?.refreshFocus(list, navigation.suppressFocusVisuals)
                if (!navigation.isHeld) intendedIndex = null
                scheduleCovers()
            }
        }
        if (smooth) list.setSelectedPositionSmooth(value / COMIC_COLUMNS + 1, task) else list.setSelectedPosition(value / COMIC_COLUMNS + 1, task)
    }
    private fun releaseNavigation() {
        navigation.clear(); intendedIndex = null; adapter?.refreshFocus(grid, navigation.suppressFocusVisuals); scheduleCovers()
    }
    override fun handleKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN) {
            pendingFocus = false; pendingFeatureFocus = false
            if (grid?.hasFocus() != true) focusVersion++
            forwardNavigation = event.keyCode == KeyEvent.KEYCODE_DPAD_DOWN || event.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT
            if (grid?.hasFocus() == true) {
                if (event.keyCode == KeyEvent.KEYCODE_DPAD_UP && intendedIndex != null && adapter?.featureHasFocus(grid!!) == true) {
                    focusFeature(); return true
                }
                if (navigation.isReversing(event)) {
                    focusVersion++
                    grid?.stopScroll(); intendedIndex = null
                    adapter?.posters?.focusedIndex(grid!!)?.let { focusedIndex = it; preferredColumn = it % COMIC_COLUMNS }
                }
                if (forwardNavigation) pagination.forward(model.state.value.loading)
                else if (event.keyCode == KeyEvent.KEYCODE_DPAD_UP || event.keyCode == KeyEvent.KEYCODE_DPAD_LEFT) {
                    pagination.cancel(); grid?.removeCallbacks(more)
                }
            }
        }
        val wasHeld = navigation.isHeld; if (grid?.hasFocus() == true || event.action == KeyEvent.ACTION_UP) navigation.onKey(event)
        if (navigation.isHeld) { navigation.suppressFocusVisuals = true; adapter?.refreshFocus(grid, navigation.suppressFocusVisuals); if (!imagesPaused) { Glide.with(this).pauseRequests(); imagesPaused = true } }
        if (event.action == KeyEvent.ACTION_UP && wasHeld && !navigation.isHeld) {
            intendedIndex?.let { moveTo(it, false) } ?: releaseNavigation(); scheduleCovers()
        }; return false
    }
    private fun scheduleCovers() { grid?.let { it.removeCallbacks(covers); if (active) it.postDelayed(covers, 70L) } }
    private fun loadCoverStep() {
        val list = grid ?: return
        if (imagesPaused && !navigation.isHeld && active && list.scrollState == RecyclerView.SCROLL_STATE_IDLE) { Glide.with(this).resumeRequests(); imagesPaused = false }
        if (!active || !isResumed || !list.isShown || navigation.isHeld || list.scrollState != RecyclerView.SCROLL_STATE_IDLE) return
        for (i in 0 until list.childCount) {
            val child = list.getChildAt(i); if (child.bottom < 0 || child.top > list.height + ui.pt(80)) continue
            if (adapter?.loadOne(list.getChildViewHolder(child)) == true) { list.postOnAnimation(covers); return }
        }
    }
    override fun focusContent() {
        val fromTypes = types?.hasFocus() == true
        loader?.flush()
        if (!fromTypes && desired !in contentFocusQueries) { pendingFocus = false; focusSelectedType(); return }
        val feature = fromTypes || desired in featureFocusQueries
        if (adapter?.books?.isNotEmpty() == true) { if (!feature || !focusFeature()) moveTo(focusedIndex, false) }
        else { pendingFocus = true; pendingFeatureFocus = feature; focusSelectedType(preservePending = true) }
    }
    override fun setPageActive(active: Boolean) {
        this.active = active
        if (!active) { pendingFocus = false; pendingFeatureFocus = false; pagination.cancel(); savePosition(); loader?.cancel(); focusVersion++; releaseNavigation(); grid?.removeCallbacks(more); grid?.removeCallbacks(covers); grid?.removeCallbacks(prewarm); grid?.stopScroll() }
        else if (view != null) { show(desired); scheduleCovers(); grid?.post(prewarm) }
    }
    override fun onResume() { super.onResume(); if (active) { show(desired); scheduleCovers(); grid?.post(prewarm) } }
    override fun onPause() { pendingFocus = false; pendingFeatureFocus = false; pagination.cancel(); savePosition(); loader?.cancel(); focusVersion++; releaseNavigation(); grid?.removeCallbacks(more); grid?.removeCallbacks(covers); grid?.removeCallbacks(prewarm); super.onPause() }
    override fun handleBack(): Boolean = if ((!shelfRoot && desired.shelf) || desired.keyword.isNotBlank()) { select(desired.copy(keyword = "", shelf = false), true); true } else false
    override fun onDestroyView() {
        savePosition(); view?.viewTreeObserver?.removeOnGlobalFocusChangeListener(focusObserver)
        loader?.cancel(); loader = null; grid?.removeCallbacks(more); grid?.removeCallbacks(covers); grid?.removeCallbacks(prewarm); typeLayout = types?.layoutManager?.onSaveInstanceState(); grid?.adapter = null
        grid = null; adapter = null; types = null; typeAdapter = null; title = null; options = null; displayed = null
        super.onDestroyView()
    }
}


class LinovelNovelsFragment : NovelsFragment()
class KanaNovelsFragment : NovelsFragment() { override val novelSource = NovelSource.KANA }
