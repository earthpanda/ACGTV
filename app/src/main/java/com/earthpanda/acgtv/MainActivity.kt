package com.earthpanda.acgtv

import android.content.res.Resources
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.SystemClock
import android.text.InputType
import android.text.TextUtils
import android.util.TypedValue
import android.util.Log
import android.view.Gravity
import android.view.GestureDetector
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.viewModels
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.doOnPreDraw
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.leanback.widget.VerticalGridView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide
import com.bumptech.glide.load.model.GlideUrl
import com.bumptech.glide.load.model.LazyHeaders
import com.bumptech.glide.request.target.Target
import kotlinx.coroutines.launch
import kotlin.math.roundToInt
import java.io.File

open class MainActivity : ComponentActivity() {
    private val detailHost get() = this is ComicDetailActivity
    private val model: MainViewModel by viewModels {
        object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T = MainViewModel(!detailHost) as T
        }
    }
    private lateinit var root: ConstraintLayout
    private lateinit var sidebar: LinearLayout
    private lateinit var sidebarDivider: View
    private lateinit var pane: FrameLayout
    private val menu = mutableMapOf<MainSection, LinearLayout>()
    private var layoutKey: String? = null
    private var grid: VerticalGridView? = null
    private var chapterGrid: VerticalGridView? = null
    private var adapter: ComicGridAdapter? = null
    private var chapterAdapter: ChapterAdapter? = null
    private var coverRunner: Runnable? = null
    private var prewarmRunner: Runnable? = null
    private var chapterPrewarmRunner: Runnable? = null
    private var prefetchRunner: Runnable? = null
    private var nextAutoLoadMs = 0L
    private lateinit var navigation: GridNavigation
    private var glidePausedForNavigation = false
    private var lastItems: List<Comic>? = null
    private var catalogPosition = 0
    private var chapterPosition = 0
    private var restoreCatalogFocus = false
    private var activeQueryId = -1L
    private var hotTab: TextView? = null
    private var recentTab: TextView? = null
    private val sourceTabs = mutableMapOf<Source, LinearLayout>()
    private var listHeading: TextView? = null
    private var searchInput: EditText? = null
    private var searchHint: TextView? = null
    private var pageStatus: TextView? = null
    private var pageLoading: LoadingIndicator? = null
    private var pageRetry: TextView? = null
    private var overlay: LinearLayout? = null
    private var overlayText: TextView? = null
    private var overlayLoading: LoadingIndicator? = null
    private var overlayRetry: TextView? = null
    private var readerGrid: VerticalGridView? = null
    private var readerUpdateRunner: Runnable? = null
    private var readerUpdatePending = false
    private var readerHeading: TextView? = null
    private var readerModeButton: TextView? = null
    private var readerMode = ReaderMode.SCROLL
    private var readerPageIndex = 0
    private var readerRestorePending = false
    private var focusVersion = 0
    private var detailStartedAt = 0L
    private val readerPreloads = mutableMapOf<Int, Target<File>>()
    private var chapterHoldColumn: Int? = null
    private var chapterRestorePending = false
    private var chapterRestoreVersion = 0
    private var chapterFocusSuppressed = false

    override fun getResources(): Resources = super.getResources().also {
        if (it.displayMetrics.widthPixels > 0) it.displayMetrics.xdpi = it.displayMetrics.widthPixels * 72f / 1920f
    }
    private fun pt(value: Number): Int = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_PT, value.toFloat(), resources.displayMetrics).roundToInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        readerMode = runCatching { ReaderMode.valueOf(getSharedPreferences("reader", MODE_PRIVATE).getString("mode", "SCROLL") ?: "SCROLL") }.getOrDefault(ReaderMode.SCROLL)
        WindowCompat.getInsetsController(window, window.decorView).hide(WindowInsetsCompat.Type.systemBars())
        navigation = GridNavigation(resources.displayMetrics.xdpi / 72f)
        buildShell()
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                val before = model.state.value.screen
                if (before is Screen.Detail) restoreCatalogFocus = true
                if (!model.back()) finish()
            }
        })
        if (detailHost && model.state.value.screen == null) {
            val source = runCatching { Source.valueOf(intent.getStringExtra("source").orEmpty()) }.getOrNull()
            val id = intent.getStringExtra("id").orEmpty()
            val title = intent.getStringExtra("title").orEmpty()
            if (source !in listOf(Source.DOGE, Source.KUAIKAN) || id.isBlank() || title.isBlank()) { finish(); return }
            detailStartedAt = SystemClock.elapsedRealtime()
            model.open(Comic(id, title, intent.getStringExtra("cover").orEmpty(), intent.getStringExtra("authors").orEmpty(), source!!))
        }
        lifecycleScope.launch { repeatOnLifecycle(Lifecycle.State.STARTED) { model.state.collect(::render) } }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN) focusVersion++
        val activeGrid = grid
        if (activeGrid?.hasFocus() == true) {
            val currentAdapter = adapter
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                if (navigation.suppressFocusVisuals) {
                    navigation.suppressFocusVisuals = false
                    currentAdapter?.setFocusedVisual(activeGrid, true, false)
                }
                navigation.restoreVersion++
                navigation.startColumn = if (event.keyCode == KeyEvent.KEYCODE_DPAD_UP || event.keyCode == KeyEvent.KEYCODE_DPAD_DOWN)
                    currentAdapter?.focusedIndex(activeGrid)?.rem(COMIC_COLUMNS) else null
            }
            navigation.onKey(event)
            if (navigation.isHeld && !navigation.suppressFocusVisuals) {
                currentAdapter?.setFocusedVisual(activeGrid, false, false)
                navigation.suppressFocusVisuals = true
                navigation.restoreVersion++
            }
            if (navigation.isHeld && !glidePausedForNavigation) {
                val manager = Glide.with(this)
                if (!manager.isPaused) { manager.pauseRequests(); glidePausedForNavigation = true }
            }
            if (event.action == KeyEvent.ACTION_UP) { scheduleFocusRestore(); resumeImagesWhenIdle(); scheduleCovers() }
        }
        val activeChapters = chapterGrid
        if (activeChapters?.hasFocus() == true) {
            val direction = event.keyCode == KeyEvent.KEYCODE_DPAD_UP || event.keyCode == KeyEvent.KEYCODE_DPAD_DOWN ||
                event.keyCode == KeyEvent.KEYCODE_DPAD_LEFT || event.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT
            if (direction && event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                if (chapterFocusSuppressed) {
                    chapterAdapter?.restoreColumn(activeChapters, chapterHoldColumn)
                    chapterFocusSuppressed = false
                    chapterAdapter?.setFocusedVisual(activeChapters, true)
                }
                chapterRestoreVersion++
                chapterRestorePending = false
                chapterHoldColumn = if (event.keyCode == KeyEvent.KEYCODE_DPAD_UP || event.keyCode == KeyEvent.KEYCODE_DPAD_DOWN)
                    chapterAdapter?.focusedColumn(activeChapters) else null
            }
            navigation.onKey(event)
            if (direction && event.action == KeyEvent.ACTION_DOWN && event.repeatCount > 0 && !chapterFocusSuppressed) {
                chapterFocusSuppressed = true
                chapterRestorePending = true
                chapterRestoreVersion++
                chapterAdapter?.setFocusedVisual(activeChapters, false)
                chapterPrewarmRunner?.let(activeChapters::removeCallbacks)
                if (BuildConfig.DEBUG) Log.d("ACGTVPerf", "chapter_hold start_column=$chapterHoldColumn")
            }
            if (direction && event.action == KeyEvent.ACTION_UP) restoreChapterColumn()
        }
        if (event.action == KeyEvent.ACTION_DOWN && model.state.value.screen is Screen.Reader) {
            if (event.keyCode == KeyEvent.KEYCODE_MENU && event.repeatCount == 0) {
                switchReaderMode()
                return true
            }
            if (event.keyCode == KeyEvent.KEYCODE_DPAD_CENTER || event.keyCode == KeyEvent.KEYCODE_ENTER) {
                val list = readerGrid
                if (list != null && (list.adapter as? ReaderImageAdapter)?.retryVisible(list) == true) return true
            }
            val direction = when (event.keyCode) {
                KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_UP -> -1
                KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_DOWN -> 1
                else -> 0
            }
            if (direction != 0) {
                if (readerMode == ReaderMode.PAGE && (event.keyCode == KeyEvent.KEYCODE_DPAD_LEFT || event.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT)) {
                    changeReaderPage(direction)
                    return true
                }
                readerGrid?.let {
                    val oneScreen = event.keyCode == KeyEvent.KEYCODE_DPAD_LEFT || event.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT
                    val distance = if (oneScreen) it.height.takeIf { height -> height > 0 } ?: pt(800)
                        else if (event.repeatCount > 0) pt(420) else pt(650)
                    if (event.repeatCount > 0) it.scrollBy(0, direction * distance)
                    else it.smoothScrollBy(0, direction * distance, null, 220)
                }
                return true
            }
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onStop() {
        releaseNavigation()
        super.onStop()
    }

    private fun buildShell() {
        root = ConstraintLayout(this).apply { setBackgroundColor(0xFF08090C.toInt()) }
        sidebar = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFF181A1F.toInt())
            setPadding(pt(18), pt(36), pt(18), pt(24))
        }
        sidebar.addView(label("ACGTV", 30f, Color.WHITE).apply { typeface = Typeface.DEFAULT_BOLD; gravity = Gravity.CENTER_VERTICAL }, LinearLayout.LayoutParams(-1, pt(72)))
        val icons = mapOf(
            MainSection.SEARCH to android.R.drawable.ic_menu_search,
            MainSection.COMICS to android.R.drawable.ic_menu_gallery,
            MainSection.NOVELS to android.R.drawable.ic_menu_agenda,
            MainSection.MINE to android.R.drawable.ic_menu_myplaces,
            MainSection.SETTINGS to android.R.drawable.ic_menu_manage,
        )
        for (section in MainSection.entries) {
            if (section == MainSection.COMICS) {
                for (source in listOf(Source.KUAIKAN, Source.DOGE)) {
                    val sourceRow = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                        setPadding(pt(16), 0, pt(10), 0)
                        isFocusable = true; isFocusableInTouchMode = false; isClickable = true
                        defaultFocusHighlightEnabled = false
                        contentDescription = source.label
                    }
                    sourceRow.addView(ImageView(this).apply {
                        setImageResource(android.R.drawable.ic_menu_gallery)
                        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                    }, LinearLayout.LayoutParams(pt(28), pt(28)))
                    sourceRow.addView(label(source.label, 22f, 0xFFABB1BB.toInt()),
                        LinearLayout.LayoutParams(-1, -1).apply { marginStart = pt(17) })
                    sourceRow.setOnFocusChangeListener { _, _ -> updateMenu(model.state.value.section) }
                    sourceRow.setOnClickListener { catalogPosition = 0; model.openSource(source) }
                    sourceRow.setOnKeyListener { _, code, event ->
                        if (event.action == KeyEvent.ACTION_DOWN && code == KeyEvent.KEYCODE_DPAD_RIGHT) { focusContent(); true } else false
                    }
                    sidebar.addView(sourceRow, LinearLayout.LayoutParams(-1, pt(58)).apply { bottomMargin = pt(10) })
                    sourceTabs[source] = sourceRow
                }
                continue
            }
            if (section == MainSection.MINE) sidebar.addView(View(this), LinearLayout.LayoutParams(1, 0, 1f))
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                setPadding(pt(16), 0, pt(10), 0)
                isFocusable = true; isFocusableInTouchMode = false; isClickable = true
                defaultFocusHighlightEnabled = false
            }
            val icon = ImageView(this).apply {
                setImageResource(icons.getValue(section)); setColorFilter(0xFF9AA0AA.toInt())
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            row.addView(icon, LinearLayout.LayoutParams(pt(28), pt(28)))
            row.addView(label(section.label, 22f, 0xFFABB1BB.toInt()), LinearLayout.LayoutParams(-1, -1).apply { marginStart = pt(17) })
            row.contentDescription = section.label
            row.setOnFocusChangeListener { _, _ -> updateMenu(model.state.value.section) }
            row.setOnClickListener { model.selectSection(section) }
            row.setOnKeyListener { _, keyCode, event ->
                if (event.action == KeyEvent.ACTION_DOWN && keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
                    focusContent(); true
                } else false
            }
            sidebar.addView(row, LinearLayout.LayoutParams(-1, pt(58)).apply { bottomMargin = pt(10) })
            menu[section] = row
        }
        pane = FrameLayout(this).apply { setBackgroundColor(0xFF08090C.toInt()); clipChildren = false; clipToPadding = false }
        sidebar.id = View.generateViewId()
        root.addView(sidebar, ConstraintLayout.LayoutParams(pt(250), 0).apply {
            startToStart = ConstraintLayout.LayoutParams.PARENT_ID; topToTop = ConstraintLayout.LayoutParams.PARENT_ID; bottomToBottom = ConstraintLayout.LayoutParams.PARENT_ID
        })
        sidebarDivider = View(this).apply { setBackgroundColor(0xFF30343B.toInt()) }
        sidebarDivider.id = View.generateViewId()
        root.addView(sidebarDivider, ConstraintLayout.LayoutParams(pt(1).coerceAtLeast(1), 0).apply {
            startToEnd = sidebar.id; topToTop = ConstraintLayout.LayoutParams.PARENT_ID; bottomToBottom = ConstraintLayout.LayoutParams.PARENT_ID
        })
        root.addView(pane, ConstraintLayout.LayoutParams(0, 0).apply {
            startToEnd = sidebarDivider.id; endToEnd = ConstraintLayout.LayoutParams.PARENT_ID
            topToTop = ConstraintLayout.LayoutParams.PARENT_ID; bottomToBottom = ConstraintLayout.LayoutParams.PARENT_ID
        })
        setContentView(root)
        sourceTabs[model.selectedSource]?.requestFocus()
    }

    private fun updateMenu(selected: MainSection) {
        for ((section, row) in menu) {
            val focused = row.hasFocus()
            val chosen = section == selected
            row.background = when { focused -> rounded(Color.WHITE, 10f); chosen -> rounded(0xFF283B50.toInt(), 10f); else -> null }
            val color = when { focused -> 0xFF111214.toInt(); chosen -> 0xFFC5DFFF.toInt(); else -> 0xFF9DA3AD.toInt() }
            (row.getChildAt(0) as ImageView).setColorFilter(color)
            (row.getChildAt(1) as TextView).setTextColor(color)
        }
        updateSourceTabs()
    }

    private fun focusContent() {
        when (model.state.value.screen) {
            is Screen.Catalog -> if (model.state.value.section == MainSection.SEARCH) searchInput?.requestFocus() else selectedTab()?.requestFocus()
            Screen.SearchStart -> searchInput?.requestFocus()
            is Screen.Detail -> restoreChapterFocus()
            else -> pane.focusSearch(View.FOCUS_RIGHT)?.requestFocus()
        }
    }

    private fun selectedTab(): TextView? {
        val catalog = model.state.value.screen as? Screen.Catalog
        return if (catalog?.recent == true) recentTab else hotTab
    }

    private fun render(state: UiState) {
        updateMenu(state.section)
        val screen = state.screen
        sidebar.visibility = if (detailHost || screen is Screen.Reader) View.GONE else View.VISIBLE
        sidebarDivider.visibility = sidebar.visibility
        val key = when (screen) {
            is Screen.Catalog -> if (screen.keyword == null) "catalog" else "search"
            Screen.SearchStart -> "search"
            is Screen.Placeholder -> "placeholder:${screen.section}"
            is Screen.Detail -> "detail:${screen.detail.comic.source}:${screen.detail.comic.id}:${screen.ready}"
            is Screen.Reader -> "reader:${screen.chapter.id}:${screen.ready}"
            null -> "empty"
        }
        if (key != layoutKey) {
            clearContent()
            layoutKey = key
            when (screen) {
                is Screen.Catalog -> if (screen.keyword == null) buildCatalog() else buildSearch(screen.keyword)
                Screen.SearchStart -> buildSearch(null)
                is Screen.Placeholder -> buildPlaceholder(screen.section)
                is Screen.Detail -> buildDetail(screen.detail, screen.ready)
                is Screen.Reader -> buildReader(screen)
                null -> Unit
            }
            if (screen is Screen.Detail && detailStartedAt > 0L) {
                val started = detailStartedAt
                val stage = if (screen.ready) "chapters_ready" else "detail_shell"
                pane.doOnPreDraw {
                    if (BuildConfig.DEBUG && detailStartedAt == started) Log.d("ACGTVPerf", "$stage click_to_predraw_ms=${SystemClock.elapsedRealtime() - started}")
                }
            }
        }
        when (screen) {
            is Screen.Catalog -> updateCatalog(screen)
            Screen.SearchStart -> {
                grid?.visibility = View.GONE
                listHeading?.text = ""
                searchHint?.visibility = View.VISIBLE
            }
            is Screen.Reader -> updateReader(screen)
            else -> Unit
        }
        updateOverlay(state)
    }

    private fun clearContent() {
        releaseNavigation()
        readerGrid?.let { list ->
            readerUpdateRunner?.let(list::removeCallbacks)
            readerPreloads.values.forEach { Glide.with(list).clear(it) }
            list.adapter = null
        }
        readerPreloads.clear()
        grid?.let { old -> coverRunner?.let(old::removeCallbacks); prewarmRunner?.let(old::removeCallbacks); prefetchRunner?.let(old::removeCallbacks); old.adapter = null }
        chapterGrid?.let { old -> chapterPrewarmRunner?.let(old::removeCallbacks); old.adapter = null }
        pane.removeAllViews()
        grid = null; chapterGrid = null; adapter = null; chapterAdapter = null; coverRunner = null; prewarmRunner = null; chapterPrewarmRunner = null; prefetchRunner = null; lastItems = null; activeQueryId = -1
        hotTab = null; recentTab = null; listHeading = null; searchInput = null; searchHint = null
        pageStatus = null; pageLoading = null; pageRetry = null; overlay = null; overlayText = null; overlayLoading = null; overlayRetry = null
        readerGrid = null; readerUpdateRunner = null; readerUpdatePending = false; readerHeading = null; readerModeButton = null; readerRestorePending = false
        pane.isFocusableInTouchMode = false; pane.isFocusable = false
    }

    private fun contentColumn(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(pt(48), pt(38), pt(32), pt(24))
        clipChildren = true; clipToPadding = false
        pane.addView(this, FrameLayout.LayoutParams(-1, -1))
    }

    private fun buildCatalog() {
        val column = contentColumn()
        column.addView(label("漫画", 38f, Color.WHITE).apply { typeface = Typeface.DEFAULT_BOLD }, LinearLayout.LayoutParams(-1, pt(62)))
        val tabs = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        hotTab = tab("热门") { catalogPosition = 0; model.loadCatalog(false) }
        recentTab = tab("最近更新") { catalogPosition = 0; model.loadCatalog(true) }
        tabs.addView(hotTab)
        tabs.addView(recentTab)
        column.addView(tabs, LinearLayout.LayoutParams(-1, pt(70)))
        addCatalogGrid(column)
        addOverlay()
    }

    private fun buildSearch(keyword: String?) {
        val column = contentColumn()
        column.addView(label("搜索", 38f, Color.WHITE).apply { typeface = Typeface.DEFAULT_BOLD }, LinearLayout.LayoutParams(-1, pt(62)))
        val row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        val input = EditText(this).apply {
            setSingleLine(true); inputType = InputType.TYPE_CLASS_TEXT; imeOptions = EditorInfo.IME_ACTION_SEARCH
            hint = "搜索漫画和轻小说"; setHintTextColor(0xFF858B96.toInt()); setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_PT, 22f); setPadding(pt(20), 0, pt(20), 0)
            background = rounded(0xFF22242A.toInt(), 10f)
            if (keyword != null) setText(keyword)
            setOnEditorActionListener { _, action, event ->
                if (action == EditorInfo.IME_ACTION_SEARCH || (event?.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN)) {
                    submitSearch(this); true
                } else false
            }
        }
        searchInput = input
        row.addView(input, LinearLayout.LayoutParams(pt(760), pt(58)))
        row.addView(button("搜索") { submitSearch(input) }, LinearLayout.LayoutParams(pt(130), pt(58)).apply { marginStart = pt(16) })
        column.addView(row, LinearLayout.LayoutParams(-1, pt(76)))
        listHeading = label("", 24f, Color.WHITE)
        column.addView(listHeading, LinearLayout.LayoutParams(-1, pt(48)))
        searchHint = label("当前来源：${model.selectedSource.label}；轻小说尚未接入", 22f, 0xFF9DA4AE.toInt())
        column.addView(searchHint, LinearLayout.LayoutParams(-1, pt(50)))
        addCatalogGrid(column)
        addOverlay()
    }

    private fun submitSearch(input: EditText) {
        val keyword = input.text.toString().trim()
        if (keyword.isEmpty()) return
        getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(input.windowToken, 0)
        input.clearFocus()
        catalogPosition = 0
        model.search(keyword)
    }

    private fun tab(text: String, action: () -> Unit): TextView = label(text, 22f, 0xFFADB2BB.toInt()).apply {
        gravity = Gravity.CENTER; isFocusable = true; isFocusableInTouchMode = false; isClickable = true
        defaultFocusHighlightEnabled = false
        setPadding(pt(20), 0, pt(20), 0)
        layoutParams = LinearLayout.LayoutParams(-2, pt(50)).apply { marginEnd = pt(14) }
        setOnClickListener { action() }
        setOnFocusChangeListener { _, _ -> updateTabs((model.state.value.screen as? Screen.Catalog)?.recent == true) }
        setOnKeyListener { _, keyCode, event ->
            if (event.action == KeyEvent.ACTION_DOWN && keyCode == KeyEvent.KEYCODE_DPAD_LEFT && this === hotTab) {
                sourceTabs[model.selectedSource]?.requestFocus(); true
            } else false
        }
    }

    private fun updateTabs(recent: Boolean) {
        recentTab?.text = if (model.selectedSource == Source.KUAIKAN) "最近上架" else "最近更新"
        for ((view, selected) in listOf(hotTab to !recent, recentTab to recent)) {
            view ?: continue
            view.setTextColor(if (selected || view.hasFocus()) Color.WHITE else 0xFF9CA3AE.toInt())
            view.background = if (view.hasFocus()) rounded(0xFF34373D.toInt(), 8f) else if (selected) rounded(0xFF25282D.toInt(), 8f) else null
        }
        updateSourceTabs()
    }

    private fun updateSourceTabs() {
        for ((source, row) in sourceTabs) {
            val selected = source == model.selectedSource && model.state.value.section == MainSection.COMICS
            val focused = row.hasFocus()
            val color = when { focused -> 0xFF111214.toInt(); selected -> 0xFFC5DFFF.toInt(); else -> 0xFF9DA3AD.toInt() }
            row.background = when { focused -> rounded(Color.WHITE, 10f); selected -> rounded(0xFF283B50.toInt(), 10f); else -> null }
            (row.getChildAt(0) as ImageView).setColorFilter(color)
            (row.getChildAt(1) as TextView).setTextColor(color)
        }
    }

    private fun addCatalogGrid(column: LinearLayout) {
        val list = VerticalGridView(this).apply {
            setNumColumns(1)
            setFocusScrollStrategy(VerticalGridView.FOCUS_SCROLL_ALIGNED)
            setWindowAlignment(VerticalGridView.WINDOW_ALIGN_BOTH_EDGE)
            setWindowAlignmentOffsetPercent(50f); setItemAlignmentOffsetPercent(50f)
            setSmoothScrollByBehavior(navigation); setSmoothScrollMaxPendingMoves(3)
            setExtraLayoutSpace(pt(220))
            clipToPadding = false; clipChildren = false
            setPadding(pt(12), 0, pt(8), pt(12))
            setHasFixedSize(true); setItemViewCacheSize(2)
            recycledViewPool.setMaxRecycledViews(0, 4)
            itemAnimator = null
            descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
        }
        grid = list
        val comicAdapter = ComicGridAdapter(::pt, { position, comic ->
            catalogPosition = position
            if (!ContentBlocklist.blocks(comic.title)) startActivity(Intent(this, ComicDetailActivity::class.java).apply {
                putExtra("source", comic.source.name); putExtra("id", comic.id); putExtra("title", comic.title)
                putExtra("cover", comic.cover); putExtra("authors", comic.authors)
            })
        }, { position, keyCode ->
            when {
                keyCode == KeyEvent.KEYCODE_DPAD_LEFT && position % COMIC_COLUMNS == 0 -> {
                    if (model.state.value.section == MainSection.COMICS) sourceTabs[model.selectedSource]?.requestFocus()
                    else menu[model.state.value.section]?.requestFocus()
                    true
                }
                keyCode == KeyEvent.KEYCODE_DPAD_UP && position < COMIC_COLUMNS -> {
                    if (model.state.value.section == MainSection.SEARCH) searchInput?.requestFocus() else selectedTab()?.requestFocus()
                    true
                }
                else -> false
            }
        }, { navigation.animateFocus }, { navigation.suppressFocusVisuals }, ::scheduleCovers)
        adapter = comicAdapter
        list.adapter = comicAdapter
        coverRunner = object : Runnable {
            override fun run() {
                if (grid !== list || !list.isAttachedToWindow || !list.isShown || navigation.isHeld || list.scrollState != RecyclerView.SCROLL_STATE_IDLE) return
                if (list.isComputingLayout) { list.postOnAnimation(this); return }
                val focused = list.findFocus()?.let(list::findContainingViewHolder) as? ComicGridAdapter.Holder
                if (focused?.loadPendingCover() == true) { list.postOnAnimation(this); return }
                if (navigation.isRecent) { list.postDelayed(this, 100L); return }
                for (i in 0 until list.childCount) {
                    val child = list.getChildAt(i)
                    if (child.bottom < 0 || child.top > list.height + pt(180)) continue
                    if ((list.getChildViewHolder(child) as? ComicGridAdapter.Holder)?.loadPendingCover() == true) {
                        list.postOnAnimation(this); return
                    }
                }
            }
        }
        prewarmRunner = object : Runnable {
            override fun run() {
                if (grid !== list || !list.isAttachedToWindow || !list.isShown || navigation.isHeld) return
                if (list.scrollState != RecyclerView.SCROLL_STATE_IDLE || list.isComputingLayout || navigation.isRecent) {
                    list.postDelayed(this, 150L); return
                }
                if (list.recycledViewPool.getRecycledViewCount(0) < 3) {
                    comicAdapter.prewarmStep(list)
                    list.postDelayed(this, 75L)
                }
            }
        }
        prefetchRunner = Runnable {
            if (grid === list && list.isAttachedToWindow && list.isShown) requestMoreNearEnd(list, comicAdapter)
        }
        list.addOnChildAttachStateChangeListener(object : RecyclerView.OnChildAttachStateChangeListener {
            override fun onChildViewAttachedToWindow(view: View) { scheduleCovers(); schedulePrewarm() }
            override fun onChildViewDetachedFromWindow(view: View) = Unit
        })
        list.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrollStateChanged(recyclerView: RecyclerView, newState: Int) {
                if (newState == RecyclerView.SCROLL_STATE_IDLE) {
                    scheduleFocusRestore(); resumeImagesWhenIdle(); scheduleCovers(); schedulePrewarm()
                } else {
                    coverRunner?.let(recyclerView::removeCallbacks); prewarmRunner?.let(recyclerView::removeCallbacks)
                }
            }
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                if (dy >= 0) requestMoreNearEnd(list, comicAdapter)
            }
        })
        column.addView(list, LinearLayout.LayoutParams(-1, 0, 1f))
        val foot = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        pageStatus = label("", 17f, 0xFF9BA2AD.toInt())
        pageLoading = LoadingIndicator(this, ::pt, compact = true)
        pageRetry = button("重试加载更多") { model.loadMore(retry = true) }.apply { visibility = View.GONE }
        foot.addView(pageLoading, LinearLayout.LayoutParams(pt(32), pt(32)))
        foot.addView(pageStatus, LinearLayout.LayoutParams(-2, pt(38)))
        foot.addView(pageRetry, LinearLayout.LayoutParams(-2, pt(38)).apply { marginStart = pt(16) })
        column.addView(foot, LinearLayout.LayoutParams(-1, pt(38)))
    }

    private fun scheduleCovers() {
        val list = grid ?: return
        val runner = coverRunner ?: return
        list.removeCallbacks(runner)
        list.postOnAnimation(runner)
    }

    private fun schedulePrewarm() {
        val list = grid ?: return
        val runner = prewarmRunner ?: return
        list.removeCallbacks(runner)
        list.postDelayed(runner, 150L)
    }

    private fun requestMoreNearEnd(list: VerticalGridView, comicAdapter: ComicGridAdapter) {
        val current = model.state.value.screen as? Screen.Catalog ?: return
        if (!current.ready || current.next == null || current.loadingMore || current.moreError != null || current.comics.isEmpty()) return
        val lastRow = (0 until list.childCount).maxOfOrNull { list.getChildAdapterPosition(list.getChildAt(it)) } ?: return
        if (!PaginationPolicy.nearEnd(comicAdapter.itemCount, lastRow)) return
        val delay = nextAutoLoadMs - SystemClock.uptimeMillis()
        if (delay > 0) {
            prefetchRunner?.let { list.removeCallbacks(it); list.postDelayed(it, delay) }
            return
        }
        nextAutoLoadMs = SystemClock.uptimeMillis() + 1500L
        model.loadMore()
    }

    private fun resumeImagesWhenIdle() {
        val list = grid ?: return
        if (!navigation.isHeld && list.scrollState == RecyclerView.SCROLL_STATE_IDLE && glidePausedForNavigation) {
            Glide.with(this).resumeRequests(); glidePausedForNavigation = false
        }
    }

    private fun scheduleFocusRestore() {
        val list = grid ?: return
        val currentAdapter = adapter ?: return
        if (!navigation.suppressFocusVisuals || navigation.isHeld || list.scrollState != RecyclerView.SCROLL_STATE_IDLE) return
        val version = ++navigation.restoreVersion
        fun attempt(remaining: Int) {
            if (navigation.restoreVersion != version || navigation.isHeld || grid !== list || !list.hasFocus()) return
            if (list.scrollState != RecyclerView.SCROLL_STATE_IDLE || list.isComputingLayout || list.isLayoutRequested ||
                !currentAdapter.restoreFocusedColumn(list, navigation.startColumn)) {
                if (remaining > 0) list.postOnAnimationDelayed({ attempt(remaining - 1) }, 64L)
                return
            }
            list.postOnAnimation {
                if (navigation.restoreVersion == version && !navigation.isHeld && list.scrollState == RecyclerView.SCROLL_STATE_IDLE) {
                    navigation.suppressFocusVisuals = false; navigation.startColumn = null
                    currentAdapter.setFocusedVisual(list, true, true)
                }
            }
        }
        list.postOnAnimationDelayed({ attempt(5) }, 64L)
    }

    private fun releaseNavigation() {
        navigation.clear()
        chapterFocusSuppressed = false
        chapterGrid?.let { chapterAdapter?.setFocusedVisual(it, true) }
        chapterHoldColumn = null; chapterRestorePending = false; chapterRestoreVersion++
        if (glidePausedForNavigation) { Glide.with(this).resumeRequests(); glidePausedForNavigation = false }
    }

    private fun updateCatalog(screen: Screen.Catalog) {
        updateTabs(screen.recent)
        listHeading?.text = if (screen.keyword == null) screen.title else "漫画 · ${screen.keyword}"
        searchHint?.apply { text = "当前来源：${screen.source.label}；轻小说尚未接入"; visibility = if (screen.keyword != null) View.VISIBLE else View.GONE }
        grid?.visibility = View.VISIBLE
        pageLoading?.visibility = if (screen.loadingMore && screen.comics.isNotEmpty()) View.VISIBLE else View.GONE
        pageStatus?.text = screen.moreError.orEmpty()
        pageRetry?.visibility = if (screen.moreError != null) View.VISIBLE else View.GONE
        val list = grid ?: return
        val currentAdapter = adapter ?: return
        if (activeQueryId != screen.queryId) { activeQueryId = screen.queryId; lastItems = null; nextAutoLoadMs = 0L }
        if (lastItems !== screen.comics) {
            lastItems = screen.comics
            currentAdapter.submitList(screen.comics) {
                if (restoreCatalogFocus && (model.state.value.screen as? Screen.Catalog)?.queryId == screen.queryId && currentAdapter.itemCount > 0) {
                    val position = catalogPosition.coerceIn(0, screen.comics.lastIndex)
                    restoreCardFocus(list, currentAdapter, position, screen.queryId)
                    restoreCatalogFocus = false
                }
                scheduleCovers()
                schedulePrewarm()
                prefetchRunner?.let { list.removeCallbacks(it); list.postDelayed(it, 100L) }
            }
        }
    }

    private fun buildPlaceholder(section: MainSection) {
        val column = contentColumn()
        column.addView(label(section.label, 38f, Color.WHITE).apply { typeface = Typeface.DEFAULT_BOLD }, LinearLayout.LayoutParams(-1, pt(74)))
        val message = when (section) {
            MainSection.NOVELS -> "轻小说尚未接入"
            MainSection.MINE -> "阅读记录和收藏尚未接入"
            MainSection.SETTINGS -> "暂无可用设置"
            else -> "暂无内容"
        }
        column.addView(label(message, 23f, 0xFF9DA4AE.toInt()), LinearLayout.LayoutParams(-1, pt(80)))
    }

    private fun buildDetail(detail: ComicDetail, ready: Boolean) {
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(pt(72), pt(45), pt(60), pt(36))
            clipChildren = true; clipToPadding = false
        }
        pane.addView(layout, FrameLayout.LayoutParams(-1, -1))
        val artwork = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val cover = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = rounded(0xFF252933.toInt(), 12f); clipToOutline = true
        }
        val url = detail.comic.cover.takeIf { it.isNotBlank() }?.let {
            if (detail.comic.source == Source.DOGE) GlideUrl(it, LazyHeaders.Builder().addHeader("Referer", "https://dogemanga.com/").build()) else GlideUrl(it)
        }
        Glide.with(cover).load(url).centerCrop().override(pt(320), pt(450)).into(cover)
        artwork.addView(cover, LinearLayout.LayoutParams(pt(320), pt(450)))
        layout.addView(artwork, LinearLayout.LayoutParams(pt(320), -1))
        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(pt(50), 0, 0, 0); clipChildren = true }
        layout.addView(column, LinearLayout.LayoutParams(0, -1, 1f))
        column.addView(label(detail.comic.title, 42f, Color.WHITE).apply { typeface = Typeface.DEFAULT_BOLD }, LinearLayout.LayoutParams(-1, pt(65)))
        column.addView(label(if (ready) detail.comic.authors.ifBlank { "作者未知" } else "", 22f, 0xFFB0B5BE.toInt()), LinearLayout.LayoutParams(-1, pt(42)))
        column.addView(label(if (ready) "${detail.comic.source.label} · ${detail.chapters.size} 项章节" else detail.comic.source.label, 20f, 0xFF929AA8.toInt()), LinearLayout.LayoutParams(-1, pt(46)))
        column.addView(label("章节目录", 27f, Color.WHITE).apply { typeface = Typeface.DEFAULT_BOLD }, LinearLayout.LayoutParams(-1, pt(62)))
        val chapterArea = FrameLayout(this)
        column.addView(chapterArea, LinearLayout.LayoutParams(-1, 0, 1f))
        if (detail.chapters.isEmpty()) {
            if (ready) chapterArea.addView(label("暂无章节", 22f, 0xFF9DA4AE.toInt()), FrameLayout.LayoutParams(-1, pt(60)))
            addOverlay(chapterArea)
            return
        }
        val chapters = ChapterAdapter(detail.chapters) { position, chapter -> chapterPosition = position; model.read(chapter) }
        chapterAdapter = chapters
        val list = VerticalGridView(this).apply {
            setNumColumns(1); setFocusScrollStrategy(VerticalGridView.FOCUS_SCROLL_ALIGNED)
            setWindowAlignment(VerticalGridView.WINDOW_ALIGN_BOTH_EDGE)
            setWindowAlignmentOffsetPercent(50f); setItemAlignmentOffsetPercent(50f)
            setSmoothScrollByBehavior(navigation); setSmoothScrollMaxPendingMoves(3)
            setExtraLayoutSpace(pt(220))
            setHasFixedSize(true); setItemViewCacheSize(2); itemAnimator = null
            recycledViewPool.setMaxRecycledViews(0, 4)
            clipToPadding = false; clipChildren = false
            adapter = chapters
            addOnScrollListener(object : RecyclerView.OnScrollListener() {
                override fun onScrollStateChanged(recyclerView: RecyclerView, newState: Int) {
                    if (newState == RecyclerView.SCROLL_STATE_IDLE) { restoreChapterColumn(); scheduleChapterPrewarm() }
                    else chapterPrewarmRunner?.let(recyclerView::removeCallbacks)
                }
            })
        }
        chapterGrid = list
        chapterPrewarmRunner = object : Runnable {
            override fun run() {
                if (chapterGrid !== list || !list.isAttachedToWindow || !list.isShown || navigation.isHeld) return
                if (list.scrollState != RecyclerView.SCROLL_STATE_IDLE || list.isComputingLayout || navigation.isRecent) {
                    list.postDelayed(this, 150L); return
                }
                if (list.recycledViewPool.getRecycledViewCount(0) < 3) {
                    chapters.prewarmStep(list)
                    list.postDelayed(this, 75L)
                }
            }
        }
        chapterArea.addView(list, FrameLayout.LayoutParams(-1, -1))
        chapterPosition = chapterPosition.coerceIn(0, detail.chapters.lastIndex)
        restoreChapterFocus()
        scheduleChapterPrewarm()
        addOverlay(chapterArea)
    }

    private fun buildReader(screen: Screen.Reader) {
        val column = contentColumn()
        readerHeading = label("", 22f, Color.WHITE)
        column.addView(readerHeading, LinearLayout.LayoutParams(-1, pt(58)))
        val list = VerticalGridView(this).apply {
            setNumColumns(1); setFocusScrollStrategy(VerticalGridView.FOCUS_SCROLL_ITEM)
            setItemViewCacheSize(2); setExtraLayoutSpace(pt(450))
            recycledViewPool.setMaxRecycledViews(0, 4)
            itemAnimator = null; overScrollMode = View.OVER_SCROLL_NEVER
            isFocusable = true; isFocusableInTouchMode = true
            descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
            clipToPadding = false
        }
        readerGrid = list
        val gestures = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent): Boolean = true
            override fun onFling(e1: MotionEvent?, e2: MotionEvent, velocityX: Float, velocityY: Float): Boolean {
                val start = e1 ?: return false
                val dx = e2.x - start.x
                val dy = e2.y - start.y
                if (readerMode == ReaderMode.PAGE && kotlin.math.abs(dx) > pt(100) && kotlin.math.abs(dx) > kotlin.math.abs(dy) * 1.5f) {
                    changeReaderPage(if (dx < 0) 1 else -1)
                    return true
                }
                return false
            }
        })
        list.setOnTouchListener { _, event -> gestures.onTouchEvent(event); false }
        readerUpdateRunner = Runnable { readerUpdatePending = false; updateReaderPositionAndPreload() }
        list.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) = scheduleReaderUpdate()
            override fun onScrollStateChanged(recyclerView: RecyclerView, newState: Int) {
                if (newState == RecyclerView.SCROLL_STATE_IDLE) scheduleReaderUpdate()
            }
        })
        column.addView(list, LinearLayout.LayoutParams(-1, 0, 1f))
        if (screen.ready) {
            pane.doOnPreDraw {
                if (readerGrid === list && list.width > 0 && list.height > 0) {
                    list.post {
                        if (readerGrid === list && list.adapter == null) {
                            setReaderPages(screen, list, 0)
                            scheduleReaderUpdate()
                        }
                    }
                }
            }
        }
        list.requestFocus()
        scheduleReaderUpdate()
        readerModeButton = button(readerModeHint(), ::switchReaderMode).apply {
            background = null
            setPadding(pt(6), 0, pt(6), 0)
            setTextSize(TypedValue.COMPLEX_UNIT_PT, 18f)
            setSingleLine(false); maxLines = 3
            setTextColor(0xFFD6D8DF.toInt())
            setOnFocusChangeListener { _, focused -> setTextColor(if (focused) 0xFF75B8FF.toInt() else 0xFFD6D8DF.toInt()) }
        }
        pane.addView(readerModeButton, FrameLayout.LayoutParams(pt(240), pt(90), Gravity.BOTTOM or Gravity.END).apply {
            bottomMargin = pt(24); marginEnd = pt(32)
        })
        addOverlay()
    }

    private fun updateReader(screen: Screen.Reader) {
        readerHeading?.text = "${screen.detail.comic.title} · ${screen.chapter.title} · ${if (screen.pages.isEmpty()) 0 else 1}/${screen.pages.size}"
        scheduleReaderUpdate()
    }

    private fun setReaderPages(reader: Screen.Reader, list: VerticalGridView, position: Int) {
        if (reader.pages.isEmpty()) return
        readerPageIndex = position.coerceIn(reader.pages.indices)
        val pages = if (readerMode == ReaderMode.PAGE) listOf(reader.pages[readerPageIndex]) else reader.pages
        list.stopScroll()
        val newAdapter = ReaderImageAdapter(pages, ::pt, list.width, list.height)
        readerRestorePending = readerMode == ReaderMode.SCROLL && readerPageIndex > 0
        list.setFocusScrollStrategy(if (readerRestorePending) VerticalGridView.FOCUS_SCROLL_ALIGNED else VerticalGridView.FOCUS_SCROLL_ITEM)
        list.adapter = newAdapter
        if (readerRestorePending) {
            val target = readerPageIndex
            list.setSelectedPosition(target)
            list.doOnPreDraw {
                list.post {
                    if (readerGrid === list && list.adapter === newAdapter && readerMode == ReaderMode.SCROLL) {
                        list.setSelectedPosition(target)
                        list.doOnPreDraw {
                            if (readerGrid === list && list.adapter === newAdapter) {
                                if (BuildConfig.DEBUG) Log.d("ACGTVPerf", "reader_restore target=$target selected=${list.selectedPosition} visible=${list.findViewHolderForAdapterPosition(target) != null}")
                                list.setFocusScrollStrategy(VerticalGridView.FOCUS_SCROLL_ITEM)
                                list.findViewHolderForAdapterPosition(target)?.itemView?.top?.let { top ->
                                    if (top != 0) list.scrollBy(0, top)
                                }
                                readerRestorePending = false
                                scheduleReaderUpdate()
                            }
                        }
                        list.invalidate()
                    }
                }
            }
        }
        scheduleReaderUpdate()
    }

    private fun switchReaderMode() {
        val reader = model.state.value.screen as? Screen.Reader ?: return
        val list = readerGrid ?: return
        if (!reader.ready || reader.pages.isEmpty() || list.adapter == null) return
        val index = if (readerMode == ReaderMode.PAGE) readerPageIndex else {
            (0 until list.childCount).mapNotNull { i ->
                val child = list.getChildAt(i)
                val pos = list.getChildAdapterPosition(child)
                val visible = minOf(child.bottom, list.height) - maxOf(child.top, 0)
                if (pos in reader.pages.indices && visible > 0) pos to visible else null
            }.maxByOrNull { it.second }?.first ?: 0
        }
        if (BuildConfig.DEBUG) Log.d("ACGTVPerf", "reader_mode from=$readerMode index=$index")
        readerMode = readerMode.next()
        getSharedPreferences("reader", MODE_PRIVATE).edit().putString("mode", readerMode.name).apply()
        readerModeButton?.text = readerModeHint()
        readerPreloads.values.forEach { Glide.with(list).clear(it) }
        readerPreloads.clear()
        setReaderPages(reader, list, index)
    }

    private fun changeReaderPage(direction: Int) {
        val reader = model.state.value.screen as? Screen.Reader ?: return
        val list = readerGrid ?: return
        if (!reader.ready || readerMode != ReaderMode.PAGE) return
        val next = readerPageIndex + direction
        if (next !in reader.pages.indices) return
        setReaderPages(reader, list, next)
    }

    private fun readerModeHint() = if (readerMode == ReaderMode.PAGE)
        "翻页模式\n左右翻页 · 上下浏览\nMENU 切换" else "滚动模式\n上下浏览\nMENU 切换"

    private fun scheduleReaderUpdate() {
        val list = readerGrid ?: return
        val runner = readerUpdateRunner ?: return
        if (readerUpdatePending) return
        readerUpdatePending = true
        list.postDelayed(runner, 100L)
    }

    private fun updateReaderPositionAndPreload() {
        val list = readerGrid ?: return
        val reader = model.state.value.screen as? Screen.Reader ?: return
        if (readerRestorePending) return
        val visible = (0 until list.childCount).mapNotNull { i ->
            val child = list.getChildAt(i)
            val position = list.getChildAdapterPosition(child)
            position.takeIf { it >= 0 && child.bottom > 0 && child.top < list.height }
        }
        val localFirst = visible.minOrNull() ?: 0
        val localLast = visible.maxOrNull() ?: localFirst
        val first = if (readerMode == ReaderMode.PAGE) readerPageIndex else localFirst
        val last = if (readerMode == ReaderMode.PAGE) readerPageIndex else localLast
        if (readerMode == ReaderMode.SCROLL && visible.isNotEmpty() && first != list.selectedPosition && list.scrollState == RecyclerView.SCROLL_STATE_IDLE &&
            !list.isComputingLayout && !list.isLayoutRequested) {
            val anchor = list.findViewHolderForAdapterPosition(first)?.itemView
            if (anchor != null) {
                val oldTop = anchor.top
                list.setSelectedPosition(first)
                val newTop = list.findViewHolderForAdapterPosition(first)?.itemView?.top
                if (newTop != null && newTop != oldTop) list.scrollBy(0, newTop - oldTop)
            }
        }
        if (BuildConfig.DEBUG) {
            val firstView = list.findViewHolderForAdapterPosition(localFirst)?.itemView
            Log.d("ACGTVPerf", "reader_scroll first=$first top=${firstView?.top ?: 0} last=$last attached=${list.childCount} state=${list.scrollState}")
        }
        readerHeading?.text = "${reader.detail.comic.title} · ${reader.chapter.title} · ${if (reader.pages.isEmpty()) 0 else first + 1}/${reader.pages.size}"
        val candidates = if (readerMode == ReaderMode.PAGE) listOf(first - 1, last + 1, last + 2) else listOf(last + 1, last + 2)
        val upcoming = candidates.filter { it in reader.pages.indices && (readerMode == ReaderMode.PAGE || list.findViewHolderForAdapterPosition(it) == null) }
        val requests = Glide.with(list)
        readerPreloads.keys.toList().filterNot { it in upcoming }.forEach { key -> readerPreloads.remove(key)?.let(requests::clear) }
        for (index in upcoming) {
            if (index in readerPreloads) continue
            val page = reader.pages[index]
            val url = GlideUrl(page.url, LazyHeaders.Builder().addHeader("Referer", page.referer).build())
            readerPreloads[index] = requests.downloadOnly().load(url).preload()
        }
    }

    private fun addOverlay(container: FrameLayout = pane) {
        val layer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
            visibility = View.GONE
        }
        overlayText = label("", 25f, Color.WHITE).apply { gravity = Gravity.CENTER }
        overlayLoading = LoadingIndicator(this, ::pt)
        overlayRetry = button("重试") {
            val current = model.state.value.screen as? Screen.Catalog
            if (model.state.value.error == null && current?.comics?.isEmpty() == true && current.next != null) model.loadMore(retry = true)
            else model.retry()
        }.apply { visibility = View.GONE }
        layer.addView(overlayLoading, LinearLayout.LayoutParams(-2, -2))
        layer.addView(overlayText, LinearLayout.LayoutParams(-1, pt(64)))
        layer.addView(overlayRetry, LinearLayout.LayoutParams(pt(130), pt(56)).apply { topMargin = pt(14) })
        container.addView(layer, FrameLayout.LayoutParams(-1, -1).apply {
            if (container === pane) topMargin = pt(when { layoutKey == "search" -> 260; layoutKey == "catalog" -> 170; else -> 0 })
        })
        overlay = layer
    }

    private fun updateOverlay(state: UiState) {
        val layer = overlay ?: return
        val screen = state.screen
        val empty = screen is Screen.Catalog && screen.ready && screen.comics.isEmpty() && state.error == null
        val shown = state.loading || state.error != null || empty
        val loading = state.loading || (empty && screen.loadingMore)
        layer.visibility = if (shown) View.VISIBLE else View.GONE
        overlayLoading?.visibility = if (loading) View.VISIBLE else View.GONE
        overlayText?.visibility = if (loading) View.GONE else View.VISIBLE
        overlayText?.text = when { state.error != null -> "加载失败：${state.error}"; empty -> "暂无内容"; else -> "" }
        val canContinue = empty && screen.next != null && !screen.loadingMore
        overlayRetry?.text = if (canContinue) "继续加载" else "重试"
        overlayRetry?.visibility = if (state.error != null || canContinue) View.VISIBLE else View.GONE
        if (state.error != null && !overlayRetry!!.hasFocus()) overlayRetry?.requestFocus()
    }

    private fun label(value: String, size: Float, color: Int): TextView = TextView(this).apply {
        text = value; setTextColor(color); setTextSize(TypedValue.COMPLEX_UNIT_PT, size)
        setSingleLine(true); ellipsize = TextUtils.TruncateAt.END; gravity = Gravity.CENTER_VERTICAL
    }
    private fun button(value: String, click: () -> Unit): TextView = label(value, 20f, Color.WHITE).apply {
        val normal = rounded(0xFF2B2D33.toInt(), 8f)
        val focusedBackground = rounded(Color.WHITE, 8f)
        gravity = Gravity.CENTER; isFocusable = true; isFocusableInTouchMode = false; isClickable = true
        defaultFocusHighlightEnabled = false; background = normal
        setPadding(pt(16), 0, pt(16), 0)
        setOnFocusChangeListener { view, focused ->
            view.background = if (focused) focusedBackground else normal
            (view as TextView).setTextColor(if (focused) 0xFF101114.toInt() else Color.WHITE)
        }
        setOnClickListener { click() }
    }
    private fun rounded(color: Int, radius: Float) = GradientDrawable().apply { setColor(color); cornerRadius = pt(radius).toFloat() }

    private fun restoreCardFocus(list: VerticalGridView, currentAdapter: ComicGridAdapter, position: Int, queryId: Long) {
        val version = focusVersion
        list.scrollToPosition(position / COMIC_COLUMNS)
        fun attempt(remaining: Int) {
            if (focusVersion != version || grid !== list || (model.state.value.screen as? Screen.Catalog)?.queryId != queryId) return
            if (currentAdapter.focusCard(list, position)) return
            if (remaining > 0) list.postOnAnimationDelayed({ attempt(remaining - 1) }, 32L)
        }
        list.post { attempt(12) }
    }

    private fun restoreChapterFocus() {
        val list = chapterGrid ?: return
        val currentAdapter = chapterAdapter ?: return
        val version = focusVersion
        val position = chapterPosition
        list.scrollToPosition(position / COMIC_COLUMNS)
        fun attempt(remaining: Int) {
            if (focusVersion != version || chapterGrid !== list || model.state.value.screen !is Screen.Detail) return
            if (currentAdapter.focusChapter(list, position)) return
            if (remaining > 0) list.postOnAnimationDelayed({ attempt(remaining - 1) }, 32L)
        }
        list.post { attempt(12) }
    }

    private fun scheduleChapterPrewarm() {
        val list = chapterGrid ?: return
        val runner = chapterPrewarmRunner ?: return
        list.removeCallbacks(runner)
        list.postDelayed(runner, 150L)
    }

    private fun restoreChapterColumn() {
        val list = chapterGrid ?: return
        val currentAdapter = chapterAdapter ?: return
        if (!chapterRestorePending || navigation.isHeld || list.scrollState != RecyclerView.SCROLL_STATE_IDLE) return
        val version = ++chapterRestoreVersion
        fun attempt(remaining: Int) {
            if (chapterRestoreVersion != version || chapterGrid !== list || navigation.isHeld) return
            if (!list.hasFocus()) {
                chapterFocusSuppressed = false
                chapterRestorePending = false
                chapterHoldColumn = null
                return
            }
            if (list.scrollState != RecyclerView.SCROLL_STATE_IDLE || list.isComputingLayout || list.isLayoutRequested ||
                !currentAdapter.restoreColumn(list, chapterHoldColumn)) {
                if (remaining > 0) list.postOnAnimationDelayed({ attempt(remaining - 1) }, 64L)
                return
            }
            val row = currentAdapter.focusedRow(list)
            val column = currentAdapter.focusedColumn(list)
            list.postOnAnimation {
                if (chapterRestoreVersion != version || chapterGrid !== list || navigation.isHeld ||
                    list.scrollState != RecyclerView.SCROLL_STATE_IDLE) return@postOnAnimation
                if (row == null || row != currentAdapter.focusedRow(list) || column != currentAdapter.focusedColumn(list)) {
                    if (remaining > 0) list.postOnAnimationDelayed({ attempt(remaining - 1) }, 64L)
                    return@postOnAnimation
                }
                chapterFocusSuppressed = false
                currentAdapter.setFocusedVisual(list, true)
                if (BuildConfig.DEBUG) Log.d("ACGTVPerf", "chapter_hold restored_row=$row column=$column")
                chapterRestorePending = false
                chapterHoldColumn = null
                scheduleChapterPrewarm()
            }
        }
        list.postOnAnimationDelayed({ attempt(5) }, 64L)
    }

    private inner class ChapterAdapter(private val items: List<Chapter>, private val click: (Int, Chapter) -> Unit) : RecyclerView.Adapter<ChapterAdapter.Holder>() {
        private val preparedButtons = ArrayDeque<TextView>()
        inner class Holder(row: ConstraintLayout, val buttons: List<TextView>) : RecyclerView.ViewHolder(row)
        override fun getItemCount() = (items.size + COMIC_COLUMNS - 1) / COMIC_COLUMNS
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
            val row = ConstraintLayout(this@MainActivity).apply {
                layoutParams = RecyclerView.LayoutParams(-1, pt(84))
                clipChildren = false; clipToPadding = false
                descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
            }
            val buttons = (0 until COMIC_COLUMNS).map { column ->
                (if (preparedButtons.isEmpty()) button("", {}) else preparedButtons.removeFirst()).also { text ->
                    val originalFocusListener = text.onFocusChangeListener
                    var showingFocus = false
                    text.marqueeRepeatLimit = -1
                    text.onFocusChangeListener = View.OnFocusChangeListener { view, focused ->
                        val showFocus = focused && !chapterFocusSuppressed
                        if (showFocus == showingFocus) return@OnFocusChangeListener
                        showingFocus = showFocus
                        originalFocusListener?.onFocusChange(view, showFocus)
                        val ellipsize = if (showFocus) TextUtils.TruncateAt.MARQUEE else TextUtils.TruncateAt.END
                        if (text.ellipsize != ellipsize) text.ellipsize = ellipsize
                        if (text.isSelected != showFocus) text.isSelected = showFocus
                        if (BuildConfig.DEBUG && showFocus) Log.d("ACGTVPerf", "chapter_focus row=${chapterGrid?.getChildAdapterPosition(row)} column=$column")
                    }
                    row.addView(text, ConstraintLayout.LayoutParams(pt(260), pt(72)).apply {
                        startToStart = ConstraintLayout.LayoutParams.PARENT_ID; topToTop = ConstraintLayout.LayoutParams.PARENT_ID
                        marginStart = pt(column * 274 + 6); topMargin = pt(6)
                    })
                }
            }
            val holder = Holder(row, buttons)
            buttons.forEachIndexed { column, text -> text.setOnClickListener {
                val rowIndex = holder.bindingAdapterPosition
                val index = rowIndex * COMIC_COLUMNS + column
                if (rowIndex != RecyclerView.NO_POSITION && index in items.indices) click(index, items[index])
            } }
            return holder
        }
        override fun onBindViewHolder(holder: Holder, position: Int) {
            holder.buttons.forEachIndexed { column, text ->
                val chapter = items.getOrNull(position * COMIC_COLUMNS + column)
                text.visibility = if (chapter == null) View.INVISIBLE else View.VISIBLE
                if (chapter != null && !TextUtils.equals(text.text, chapter.title)) text.text = chapter.title
            }
        }
        fun focusChapter(list: RecyclerView, position: Int): Boolean =
            (list.findViewHolderForAdapterPosition(position / COMIC_COLUMNS) as? Holder)?.buttons?.getOrNull(position % COMIC_COLUMNS)?.requestFocus() == true
        fun focusedColumn(list: RecyclerView): Int? {
            val focused = list.findFocus() ?: return null
            val holder = list.findContainingViewHolder(focused) as? Holder ?: return null
            return holder.buttons.indexOfFirst { it.hasFocus() }.takeIf { it >= 0 }
        }
        fun focusedRow(list: RecyclerView): Int? {
            val focused = list.findFocus() ?: return null
            return list.findContainingViewHolder(focused)?.bindingAdapterPosition?.takeIf { it != RecyclerView.NO_POSITION }
        }
        fun setFocusedVisual(list: RecyclerView, focused: Boolean) {
            val view = list.findFocus() as? TextView ?: return
            if (list.findContainingViewHolder(view) !is Holder) return
            view.onFocusChangeListener?.onFocusChange(view, focused)
        }
        fun restoreColumn(list: RecyclerView, column: Int?): Boolean {
            val focused = list.findFocus() ?: return false
            val holder = list.findContainingViewHolder(focused) as? Holder ?: return false
            val target = column?.let(holder.buttons::getOrNull)?.takeIf { it.visibility == View.VISIBLE }
                ?: holder.buttons.lastOrNull { it.visibility == View.VISIBLE }
            if (target == null) return false
            if (!target.hasFocus()) target.requestFocus()
            return target.hasFocus()
        }
        fun prewarmStep(list: RecyclerView) {
            if (list.adapter !== this) return
            preparedButtons.addLast(button("", {}))
            if (preparedButtons.size == COMIC_COLUMNS) list.recycledViewPool.putRecycledView(createViewHolder(list, 0))
        }
        override fun onDetachedFromRecyclerView(recyclerView: RecyclerView) { preparedButtons.clear(); super.onDetachedFromRecyclerView(recyclerView) }
    }
}
