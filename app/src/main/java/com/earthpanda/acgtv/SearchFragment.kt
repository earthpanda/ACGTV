package com.earthpanda.acgtv

import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.os.Parcelable
import android.text.InputType
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.doOnNextLayout
import androidx.fragment.app.Fragment
import androidx.leanback.widget.VerticalGridView
import androidx.leanback.widget.ViewHolderTask
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.ConcatAdapter
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide
import kotlinx.coroutines.launch

class SearchFragment : Fragment(), TvPage {
    private val model by lazy { ViewModelProvider(this)[SearchModel::class.java] }
    private lateinit var ui: NovelUi
    private lateinit var navigation: GridNavigation
    private var input: EditText? = null
    private var mediaList: RecyclerView? = null
    private var mediaAdapter: NovelTypeAdapter? = null
    private var sourceList: RecyclerView? = null
    private var sourceAdapter: NovelTypeAdapter? = null
    private var sourceFilters: View? = null
    private var grid: VerticalGridView? = null
    private var posters: PosterGridAdapter<SearchEntry>? = null
    private var footer: CatalogFooterAdapter? = null
    private var empty: LinearLayout? = null
    private var message: TextView? = null
    private var hint: TextView? = null
    private var retry: TextView? = null
    private var spinner: LoadingIndicator? = null
    private var shownKey = ""
    private var shownMedia: SearchMedia? = null
    private var entries = emptyList<SearchEntry>()
    private val positions = mutableMapOf<String, Pair<Parcelable?, Int>>()
    private var selectedIndex = 0
    private var preferredColumn = 0
    private var intended: Int? = null
    private var focusVersion = 0
    private var active = true
    private var imagesPaused = false
    private val pagination = PaginationTrigger()
    private var draft = ""
    private var pendingResultsKey: String? = null
    private val covers = Runnable { loadCovers() }
    private var mediaLoader: DeferredTabLoader<SearchMedia>? = null

    override fun onCreate(savedInstanceState: Bundle?) { super.onCreate(savedInstanceState); draft = savedInstanceState?.getString("draft").orEmpty() }
    override fun onSaveInstanceState(outState: Bundle) { outState.putString("draft", input?.text?.toString() ?: draft); super.onSaveInstanceState(outState) }
    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        ui = NovelUi(requireContext()); navigation = GridNavigation(resources.displayMetrics.xdpi / 72f)
        val root = LinearLayout(requireContext()).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(ui.background) }
        val header = LinearLayout(requireContext()).apply { orientation = LinearLayout.VERTICAL; setPadding(ui.pt(56), ui.pt(35), ui.pt(56), ui.pt(12)) }
        header.addView(ui.label("属于你的另一个世界", 14f, ui.muted))
        header.addView(ui.label("搜索", 38f).apply { typeface = Typeface.DEFAULT_BOLD }, LinearLayout.LayoutParams(-1, ui.pt(72)))
        val searchRow = LinearLayout(requireContext()).apply { gravity = Gravity.CENTER_VERTICAL }
        val edit = EditText(requireContext()).apply {
            setSingleLine(); inputType = InputType.TYPE_CLASS_TEXT; imeOptions = EditorInfo.IME_ACTION_SEARCH
            hint = "搜索漫画和轻小说"; setHintTextColor(ui.muted); setTextColor(ui.text)
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_PT, 22f); setPadding(ui.pt(23), 0, ui.pt(23), 0)
            disableDefaultFocusHighlight()
            fun style() { background = ui.shape(0xFF202735.toInt(), 12, android.graphics.Color.WHITE.takeIf { hasFocus() }) }
            setOnFocusChangeListener { _, focused -> style(); if (focused) setSelection(text.length) }; style(); setText(draft)
            setOnEditorActionListener { _, action, event ->
                if (action == EditorInfo.IME_ACTION_SEARCH || event?.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN) { submit(); true } else false
            }
            setOnKeyListener { _, key, event ->
                if (event.action != KeyEvent.ACTION_DOWN) false else when (key) {
                    KeyEvent.KEYCODE_DPAD_DOWN -> { focusMediaTab(); true }
                    KeyEvent.KEYCODE_DPAD_LEFT -> if (selectionStart == 0) { sidebar(); true } else false
                    else -> false
                }
            }
        }
        input = edit; searchRow.addView(edit, LinearLayout.LayoutParams(0, ui.pt(62), 1f))
        val submit = ui.button("搜索", primary = true, subtle = true) { submit() }.apply {
            setOnKeyListener { _, key, event -> if (event.action == KeyEvent.ACTION_DOWN && key == KeyEvent.KEYCODE_DPAD_DOWN) { focusMediaTab(); true } else false }
        }
        searchRow.addView(submit, LinearLayout.LayoutParams(ui.pt(130), ui.pt(62)).apply { marginStart = ui.pt(16) })
        header.addView(searchRow, LinearLayout.LayoutParams(-1, ui.pt(76)))
        val media = tabList()
        val mediaTabs = NovelTypeAdapter(ui, listOf(NovelCategory("COMIC", "漫画"), NovelCategory("NOVEL", "小说")), { item, immediate ->
            val selected = SearchMedia.valueOf(item.id)
            mediaAdapter?.let { if (it.selected != item.id) { it.selected = item.id; it.refresh(media); mediaLoader?.select(selected) } }
            if (immediate) mediaLoader?.flush()
        }, { mediaLoader?.flush(); if (model.state.value.hasSourceChoices) focusSourceTab() else focusResults() }, ::sidebar, underlined = true, up = { input?.requestFocus() }, allowLeftExit = true)
        mediaList = media; mediaAdapter = mediaTabs; media.adapter = mediaTabs
        header.addView(media, LinearLayout.LayoutParams(-1, ui.pt(68)).apply { topMargin = ui.pt(8); bottomMargin = ui.pt(8) })
        header.addView(View(requireContext()).apply { setBackgroundColor(0xFF29303A.toInt()) }, LinearLayout.LayoutParams(-1, ui.pt(1).coerceAtLeast(1)))
        val filters = LinearLayout(requireContext()).apply { gravity = Gravity.END or Gravity.CENTER_VERTICAL }
        sourceFilters = filters
        filters.addView(ui.label("搜索来源", 25f), LinearLayout.LayoutParams(0, -2, 1f))
        val sources = tabList().apply { background = ui.shape(0xFF1D222D.toInt(), 14) }
        sourceList = sources; filters.addView(sources, LinearLayout.LayoutParams(-2, ui.pt(61)))
        header.addView(filters, LinearLayout.LayoutParams(-1, ui.pt(76)).apply { topMargin = ui.pt(12) })
        root.addView(header)
        val area = FrameLayout(requireContext()); root.addView(area, LinearLayout.LayoutParams(-1, 0, 1f))
        val list = createCatalogGrid(requireContext(), ui::pt, navigation).apply { setPadding(ui.pt(60), 0, ui.pt(40), ui.pt(24)) }
        grid = list
        list.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> { pagination.touchStart(event.y); focusVersion++ }
                MotionEvent.ACTION_MOVE -> pagination.touchMove(event.y, model.state.value.result.loading)
                MotionEvent.ACTION_UP -> pagination.touchEnd()
                MotionEvent.ACTION_CANCEL -> pagination.cancel()
            }
            false
        }
        val adapter = PosterGridAdapter<SearchEntry>(ui::pt, { index, entry ->
            selectedIndex = index; savePosition()
            entry.comic?.let { startActivity(it.detailIntent(requireContext())) }
            entry.novel?.let { startActivity(Intent(requireContext(), NovelDetailActivity::class.java).putNovel(it)) }
        }, ::moveFrom, { navigation.animateFocus }, { navigation.suppressFocusVisuals }, ::scheduleCovers, { index ->
            selectedIndex = index; model.select(model.state.value.source)
            if (!navigation.isHeld) requestMore()
        })
        posters = adapter
        val tail = CatalogFooterAdapter(ui::pt) { model.more(true) }; footer = tail
        list.adapter = ConcatAdapter(ConcatAdapter.Config.Builder().setIsolateViewTypes(false).build(), adapter, tail)
        list.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                if (dy < 0) pagination.cancel() else if (dy > 0) requestMore()
            }
            override fun onScrollStateChanged(recyclerView: RecyclerView, newState: Int) {
                if (newState == RecyclerView.SCROLL_STATE_IDLE) { scheduleCovers(); requestMore() } else list.removeCallbacks(covers)
            }
        })
        area.addView(list, FrameLayout.LayoutParams(-1, -1))
        val panel = LinearLayout(requireContext()).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; setPadding(ui.pt(56), 0, ui.pt(56), ui.pt(110)) }
        message = ui.label("", 27f).apply { gravity = Gravity.CENTER; typeface = Typeface.DEFAULT_BOLD }.also { panel.addView(it, LinearLayout.LayoutParams(-1, ui.pt(52))) }
        hint = ui.label("", 20f, ui.muted).apply { gravity = Gravity.CENTER }.also { panel.addView(it, LinearLayout.LayoutParams(-1, ui.pt(52))) }
        retry = ui.button("重试") { model.more(true) }.also { panel.addView(it, LinearLayout.LayoutParams(-2, ui.pt(58)).apply { topMargin = ui.pt(18) }) }
        empty = panel; area.addView(panel, FrameLayout.LayoutParams(-1, -1))
        spinner = LoadingIndicator(requireContext(), ui::pt).also { area.addView(it, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER)) }
        mediaLoader = DeferredTabLoader({ task, delay -> root.postDelayed(task, delay); Unit }, { root.removeCallbacks(it); Unit }, { mediaType ->
            savePosition(); model.search(model.state.value.keyword, mediaType)
        })
        return root
    }
    private fun tabList() = RecyclerView(requireContext()).apply {
        layoutManager = TabLayoutManager(requireContext())
        itemAnimator = null; setHasFixedSize(true); setPadding(ui.pt(5), ui.pt(5), ui.pt(5), ui.pt(5))
    }
    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        viewLifecycleOwner.lifecycleScope.launch { viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) { model.state.collect { if (active) render(it) } } }
    }
    private fun submit() {
        val edit = input ?: return; draft = edit.text.toString()
        requireContext().getSystemService(Context.INPUT_METHOD_SERVICE).let { it as InputMethodManager }.hideSoftInputFromWindow(edit.windowToken, 0)
        mediaLoader?.cancel(); savePosition()
        model.search(draft, mediaAdapter?.selected?.let(SearchMedia::valueOf) ?: model.state.value.media)
        focusSourceTab()
    }
    private fun render(state: SearchState) {
        val list = grid ?: return
        val key = "${state.keyword}:${state.source}"
        val changed = key != shownKey
        if (changed) {
            pendingResultsKey = null
            pagination.cancel()
            savePosition(); shownKey = key; focusVersion++; navigation.clear(); intended = null
            selectedIndex = positions[key]?.second ?: 0; preferredColumn = selectedIndex % COMIC_COLUMNS
        }
        if (shownMedia != state.media) {
            shownMedia = state.media
            val sources = SearchSource.forMedia(state.media)
            sourceAdapter = NovelTypeAdapter(ui, sources.map { NovelCategory(it.name, it.label) }, { item, _ ->
                if (model.state.value.source.name != item.id) { savePosition(); model.select(SearchSource.valueOf(item.id)) }
            }, { focusResults() }, ::sidebar, up = ::focusMediaTab).also { sourceList?.adapter = it }
        }
        mediaAdapter?.let { it.selected = state.media.name; mediaList?.let(it::refresh) }
        sourceAdapter?.let { it.selected = state.source.name; sourceList?.let(it::refresh) }
        sourceList?.visibility = if (state.hasSourceChoices) View.VISIBLE else View.GONE
        sourceFilters?.visibility = if (state.hasSourceChoices) View.VISIBLE else View.GONE
        val result = state.result
        val hasItems = result.batch.items.isNotEmpty()
        val oldCount = entries.size
        val contentChanged = entries != result.batch.items
        entries = result.batch.items
        val scroll = if (!changed && entries.size > oldCount) list.layoutManager?.onSaveInstanceState() else null
        val version = focusVersion
        posters?.submitItems(entries.map { it.poster() }) {
            if (shownKey != key || grid !== list) return@submitItems
            if (changed) positions[key]?.first?.let { list.layoutManager?.onRestoreInstanceState(it) }
            else scroll?.let { list.layoutManager?.onRestoreInstanceState(it) }
            if ((changed || contentChanged) && list.hasFocus() && version == focusVersion && !navigation.isHeld && entries.isNotEmpty()) moveTo(selectedIndex.coerceIn(entries.indices), false)
            if (pendingResultsKey == key && active && isResumed && entries.isNotEmpty()) {
                pendingResultsKey = null; moveTo(selectedIndex.coerceIn(entries.indices), false)
            }
            scheduleCovers()
        }
        val error = result.error?.let { if (result.retrySeconds > 0) "$it（${result.retrySeconds} 秒后可重试）" else it }
        footer?.submit(result.loading && hasItems, error.takeIf { hasItems })
        list.visibility = if (hasItems) View.VISIBLE else View.GONE
        spinner?.visibility = if (result.loading && !hasItems) View.VISIBLE else View.GONE
        empty?.visibility = if (hasItems || result.loading) View.GONE else View.VISIBLE
        message?.text = when { state.keyword.isBlank() -> "从一个好故事开始"; result.error != null -> "这个来源暂时搜索失败"; else -> "没有找到相关作品" }
        hint?.text = when { state.keyword.isBlank() -> "输入书名，选择漫画或小说。"; result.error != null -> error; state.hasSourceChoices -> "试试其他关键词，或切换另一个来源。"; else -> "试试其他关键词。" }
        retry?.visibility = if (result.error != null) View.VISIBLE else View.GONE
        retry?.text = if (result.retrySeconds > 0) "${result.retrySeconds} 秒后可重试" else "重试"
        retry?.isEnabled = result.retrySeconds == 0L
        if (pendingResultsKey == key && !result.loading && entries.isEmpty()) {
            pendingResultsKey = null
            if (result.error != null) retry?.requestFocus()
        }
    }
    private fun savePosition() { if (shownKey.isNotEmpty()) grid?.let { positions[shownKey] = it.layoutManager?.onSaveInstanceState() to selectedIndex } }
    private fun leaveResults() {
        pendingResultsKey = null
        focusVersion++; intended = null; pagination.cancel(); navigation.clear(); grid?.stopScroll()
        grid?.let { posters?.clearFocusVisuals(it) }; scheduleCovers()
    }
    private fun sidebar() { leaveResults(); (activity as? MainActivity)?.focusSidebar() }
    private fun focusTab(list: RecyclerView?, adapter: NovelTypeAdapter?) {
        list ?: return; adapter ?: return
        leaveResults()
        val position = adapter.items.indexOfFirst { it.id == adapter.selected }
        val holder = list.findViewHolderForAdapterPosition(position)
        if (holder != null) holder.itemView.requestFocus()
        else {
            list.doOnNextLayout {
                if (active && list.adapter === adapter) list.findViewHolderForAdapterPosition(adapter.items.indexOfFirst { it.id == adapter.selected })?.itemView?.requestFocus()
            }
            list.scrollToPosition(position)
        }
    }
    private fun focusMediaTab() = focusTab(mediaList, mediaAdapter)
    private fun focusSourceTab() { if (model.state.value.hasSourceChoices) focusTab(sourceList, sourceAdapter) else focusMediaTab() }
    private fun focusResults() {
        if (entries.isNotEmpty()) { model.select(model.state.value.source); moveTo(selectedIndex.coerceIn(entries.indices), false) }
        else if (retry?.visibility == View.VISIBLE) retry?.requestFocus()
        else if (model.state.value.result.loading) pendingResultsKey = shownKey
    }
    private fun requestMore() {
        val list = grid ?: return
        val result = model.state.value.result
        if (!active || !isResumed || entries.isEmpty() || result.loading || result.error != null || !result.batch.hasMore || !pagination.pending) return
        val adapter = posters ?: return
        if (NovelPagingPolicy.nearEnd(entries.size, list.lastVisibleRow(adapter)) && pagination.consume()) model.more()
    }
    private fun moveFrom(index: Int, key: Int): Boolean {
        val current = intended ?: index
        when (key) {
            KeyEvent.KEYCODE_DPAD_LEFT -> if (current % COMIC_COLUMNS == 0) sidebar() else { preferredColumn = current % COMIC_COLUMNS - 1; moveTo(current - 1) }
            KeyEvent.KEYCODE_DPAD_RIGHT -> if (current % COMIC_COLUMNS < COMIC_COLUMNS - 1 && current < entries.lastIndex) { preferredColumn = current % COMIC_COLUMNS + 1; moveTo(current + 1) }
            KeyEvent.KEYCODE_DPAD_UP -> if (current < COMIC_COLUMNS) focusSourceTab() else moveTo(((current / COMIC_COLUMNS - 1) * COMIC_COLUMNS + preferredColumn).coerceAtMost(entries.lastIndex))
            KeyEvent.KEYCODE_DPAD_DOWN -> if (current / COMIC_COLUMNS < entries.lastIndex / COMIC_COLUMNS) moveTo(((current / COMIC_COLUMNS + 1) * COMIC_COLUMNS + preferredColumn).coerceAtMost(entries.lastIndex))
            else -> return false
        }; return true
    }
    private fun moveTo(index: Int, smooth: Boolean = true) {
        val list = grid ?: return; val version = ++focusVersion; intended = index
        navigation.suppressFocusVisuals = true; posters?.clearFocusVisuals(list)
        val task = object : ViewHolderTask {
            override fun run(holder: RecyclerView.ViewHolder) {
                if (version != focusVersion || !active) return
                posters?.focusCard(list, index); selectedIndex = index
                navigation.suppressFocusVisuals = navigation.isHeld
                if (!navigation.isHeld) { intended = null; posters?.setFocusedVisual(list, true, false) }
                scheduleCovers()
            }
        }
        if (smooth) list.setSelectedPositionSmooth(index / COMIC_COLUMNS, task) else list.setSelectedPosition(index / COMIC_COLUMNS, task)
    }
    private fun scheduleCovers() { grid?.let { it.removeCallbacks(covers); if (active) it.postDelayed(covers, 70) } }
    private fun loadCovers() {
        val list = grid ?: return
        if (!active || !isResumed || navigation.isHeld || list.scrollState != RecyclerView.SCROLL_STATE_IDLE) return
        if (imagesPaused) { Glide.with(this).resumeRequests(); imagesPaused = false }
        for (i in 0 until list.childCount) {
            val child = list.getChildAt(i)
            if (child.bottom > 0 && child.top < list.height && (list.getChildViewHolder(child) as? PosterGridAdapter<*>.Holder)?.loadPendingCover() == true) { list.postOnAnimation(covers); return }
        }
    }
    override fun focusContent() { input?.requestFocus() }
    override fun handleKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN) pendingResultsKey = null
        if (event.action == KeyEvent.ACTION_DOWN && grid?.hasFocus() == true) {
            if (navigation.isReversing(event)) {
                focusVersion++
                grid?.stopScroll(); intended = null
                posters?.focusedIndex(grid!!)?.let { selectedIndex = it; preferredColumn = it % COMIC_COLUMNS }
            }
            when (event.keyCode) {
                KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_RIGHT -> { pagination.forward(model.state.value.result.loading); requestMore() }
                KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_LEFT -> pagination.cancel()
            }
        }
        if (grid?.hasFocus() == true || event.action == KeyEvent.ACTION_UP) navigation.onKey(event)
        if (navigation.isHeld) { navigation.suppressFocusVisuals = true; grid?.let { posters?.clearFocusVisuals(it) }; if (!imagesPaused) { Glide.with(this).pauseRequests(); imagesPaused = true } }
        else if (event.action == KeyEvent.ACTION_UP) { intended?.let { moveTo(it, false) }; scheduleCovers(); requestMore() }
        if (grid?.hasFocus() != true && !navigation.isHeld) navigation.suppressFocusVisuals = false
        return false
    }
    override fun setPageActive(active: Boolean) {
        this.active = active
        if (active && view != null) render(model.state.value)
        else if (!active) { pendingResultsKey = null; pagination.cancel(); savePosition(); mediaLoader?.cancel(); navigation.clear(); intended = null; focusVersion++; grid?.removeCallbacks(covers); grid?.stopScroll() }
    }
    override fun onResume() { super.onResume(); if (active) { render(model.state.value); scheduleCovers() } }
    override fun onPause() { pendingResultsKey = null; pagination.cancel(); savePosition(); mediaLoader?.cancel(); focusVersion++; navigation.clear(); super.onPause() }
    override fun handleBack() = false
    override fun onDestroyView() {
        draft = input?.text?.toString() ?: draft; savePosition(); mediaLoader?.cancel(); mediaLoader = null; grid?.removeCallbacks(covers)
        grid?.let { posters?.releaseCovers(it); it.adapter = null }
        grid = null; posters = null; input = null; mediaList = null; sourceList = null; mediaAdapter = null; sourceAdapter = null
        empty = null; message = null; hint = null; retry = null; spinner = null; footer = null; sourceFilters = null; shownMedia = null; shownKey = ""; entries = emptyList()
        super.onDestroyView()
    }
}
