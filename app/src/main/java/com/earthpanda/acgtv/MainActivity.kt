package com.earthpanda.acgtv

import android.content.res.Resources
import android.graphics.Color
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.InputType
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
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
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide
import com.bumptech.glide.load.DataSource
import com.bumptech.glide.load.engine.DiskCacheStrategy
import com.bumptech.glide.load.engine.GlideException
import com.bumptech.glide.load.model.GlideUrl
import com.bumptech.glide.load.model.LazyHeaders
import com.bumptech.glide.request.RequestListener
import com.bumptech.glide.request.target.Target
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

class MainActivity : ComponentActivity() {
    private val model: MainViewModel by viewModels()
    private lateinit var root: FrameLayout
    private lateinit var sidebar: LinearLayout
    private lateinit var sidebarDivider: View
    private lateinit var pane: FrameLayout
    private val menu = mutableMapOf<MainSection, LinearLayout>()
    private var layoutKey: String? = null
    private var grid: RecyclerView? = null
    private var chapterGrid: RecyclerView? = null
    private var adapter: ComicGridAdapter? = null
    private var coverRunner: Runnable? = null
    private var lastItems: List<Comic>? = null
    private var catalogPosition = 0
    private var chapterPosition = 0
    private var restoreCatalogFocus = false
    private var activeQueryId = -1L
    private var hotTab: TextView? = null
    private var recentTab: TextView? = null
    private var listHeading: TextView? = null
    private var searchInput: EditText? = null
    private var searchHint: TextView? = null
    private var pageStatus: TextView? = null
    private var pageRetry: TextView? = null
    private var overlay: LinearLayout? = null
    private var overlayText: TextView? = null
    private var overlayRetry: TextView? = null
    private var readerImage: ImageView? = null
    private var readerStatus: TextView? = null
    private var readerHeading: TextView? = null
    private var readerLastUrl: String? = null
    private var focusVersion = 0

    override fun getResources(): Resources = super.getResources().also {
        if (it.displayMetrics.widthPixels > 0) it.displayMetrics.xdpi = it.displayMetrics.widthPixels * 72f / 1920f
    }
    private fun pt(value: Number): Int = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_PT, value.toFloat(), resources.displayMetrics).roundToInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.getInsetsController(window, window.decorView).hide(WindowInsetsCompat.Type.systemBars())
        buildShell()
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                val before = model.state.value.screen
                if (before is Screen.Detail) restoreCatalogFocus = true
                if (!model.back()) finish()
            }
        })
        lifecycleScope.launch { repeatOnLifecycle(Lifecycle.State.STARTED) { model.state.collect(::render) } }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN) focusVersion++
        if (event.action == KeyEvent.ACTION_DOWN && model.state.value.screen is Screen.Reader) {
            when (event.keyCode) {
                KeyEvent.KEYCODE_DPAD_LEFT -> { model.page(-1); return true }
                KeyEvent.KEYCODE_DPAD_RIGHT -> { model.page(1); return true }
            }
        }
        return super.dispatchKeyEvent(event)
    }

    private fun buildShell() {
        root = FrameLayout(this).apply { setBackgroundColor(0xFF08090C.toInt()) }
        val shell = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; clipChildren = false; clipToPadding = false }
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
        shell.addView(sidebar, LinearLayout.LayoutParams(pt(250), -1))
        sidebarDivider = View(this).apply { setBackgroundColor(0xFF30343B.toInt()) }
        shell.addView(sidebarDivider, LinearLayout.LayoutParams(pt(1).coerceAtLeast(1), -1))
        shell.addView(pane, LinearLayout.LayoutParams(0, -1, 1f))
        root.addView(shell, FrameLayout.LayoutParams(-1, -1))
        setContentView(root)
        menu[MainSection.COMICS]?.requestFocus()
    }

    private fun updateMenu(selected: MainSection) {
        val focusedMenu = menu.values.any { it.hasFocus() }
        for ((section, row) in menu) {
            val active = row.hasFocus() || (section == selected && !focusedMenu)
            row.background = if (active) rounded(Color.WHITE, 10f) else null
            val color = if (active) 0xFF111214.toInt() else 0xFF9DA3AD.toInt()
            (row.getChildAt(0) as ImageView).setColorFilter(color)
            (row.getChildAt(1) as TextView).setTextColor(color)
        }
    }

    private fun focusContent() {
        when (model.state.value.screen) {
            is Screen.Catalog -> if (model.state.value.section == MainSection.SEARCH) searchInput?.requestFocus() else selectedTab()?.requestFocus()
            Screen.SearchStart -> searchInput?.requestFocus()
            is Screen.Detail -> chapterGrid?.let { restoreItemFocus(it, chapterPosition) { chapterGrid === it && model.state.value.screen is Screen.Detail } }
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
        sidebar.visibility = if (screen is Screen.Reader) View.GONE else View.VISIBLE
        sidebarDivider.visibility = sidebar.visibility
        val key = when (screen) {
            is Screen.Catalog -> if (screen.keyword == null) "catalog" else "search"
            Screen.SearchStart -> "search"
            is Screen.Placeholder -> "placeholder:${screen.section}"
            is Screen.Detail -> "detail:${screen.detail.comic.source}:${screen.detail.comic.id}"
            is Screen.Reader -> "reader:${screen.chapter.id}"
            null -> "empty"
        }
        if (key != layoutKey) {
            clearContent()
            layoutKey = key
            when (screen) {
                is Screen.Catalog -> if (screen.keyword == null) buildCatalog() else buildSearch(screen.keyword)
                Screen.SearchStart -> buildSearch(null)
                is Screen.Placeholder -> buildPlaceholder(screen.section)
                is Screen.Detail -> buildDetail(screen.detail)
                is Screen.Reader -> buildReader()
                null -> Unit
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
        grid?.let { old -> coverRunner?.let(old::removeCallbacks); old.adapter = null }
        pane.removeAllViews()
        grid = null; chapterGrid = null; adapter = null; coverRunner = null; lastItems = null; activeQueryId = -1
        hotTab = null; recentTab = null; listHeading = null; searchInput = null; searchHint = null
        pageStatus = null; pageRetry = null; overlay = null; overlayText = null; overlayRetry = null
        readerImage = null; readerStatus = null; readerHeading = null; readerLastUrl = null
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
        searchHint = label("输入关键词搜索漫画；轻小说尚未接入", 22f, 0xFF9DA4AE.toInt())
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
                menu[MainSection.COMICS]?.requestFocus(); true
            } else false
        }
    }

    private fun updateTabs(recent: Boolean) {
        for ((view, selected) in listOf(hotTab to !recent, recentTab to recent)) {
            view ?: continue
            view.setTextColor(if (selected || view.hasFocus()) Color.WHITE else 0xFF9CA3AE.toInt())
            view.background = if (view.hasFocus()) rounded(0xFF34373D.toInt(), 8f) else if (selected) rounded(0xFF25282D.toInt(), 8f) else null
        }
    }

    private fun addCatalogGrid(column: LinearLayout) {
        val list = RecyclerView(this).apply {
            layoutManager = GridLayoutManager(this@MainActivity, 6).apply { initialPrefetchItemCount = 12 }
            clipToPadding = false; clipChildren = true
            setPadding(pt(8), pt(18), pt(8), pt(12))
            setHasFixedSize(true); setItemViewCacheSize(12)
            recycledViewPool.setMaxRecycledViews(0, 24)
            itemAnimator = null
            descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
            addItemDecoration(object : RecyclerView.ItemDecoration() {
                override fun getItemOffsets(outRect: Rect, view: View, parent: RecyclerView, state: RecyclerView.State) {
                    outRect.set(0, 0, pt(24), pt(24))
                }
            })
        }
        grid = list
        val comicAdapter = ComicGridAdapter(::pt, { position, comic ->
            catalogPosition = position; chapterPosition = 0; model.open(comic)
        }, { position, keyCode ->
            when {
                keyCode == KeyEvent.KEYCODE_DPAD_LEFT && position % 6 == 0 -> { menu[model.state.value.section]?.requestFocus(); true }
                keyCode == KeyEvent.KEYCODE_DPAD_UP && position < 6 -> {
                    if (model.state.value.section == MainSection.SEARCH) searchInput?.requestFocus() else selectedTab()?.requestFocus()
                    true
                }
                else -> false
            }
        }, ::scheduleCovers)
        adapter = comicAdapter
        list.adapter = comicAdapter
        coverRunner = object : Runnable {
            override fun run() {
                if (grid !== list || !list.isAttachedToWindow || !list.isShown || list.scrollState != RecyclerView.SCROLL_STATE_IDLE) return
                if (list.isComputingLayout) { list.postOnAnimation(this); return }
                val focused = list.findFocus()?.let(list::findContainingViewHolder) as? ComicGridAdapter.Holder
                if (focused?.loadPendingCover() == true) { list.postOnAnimation(this); return }
                for (i in 0 until list.childCount) {
                    val child = list.getChildAt(i)
                    if (child.bottom < 0 || child.top > list.height + pt(180)) continue
                    if ((list.getChildViewHolder(child) as? ComicGridAdapter.Holder)?.loadPendingCover() == true) {
                        list.postOnAnimation(this); return
                    }
                }
            }
        }
        list.addOnChildAttachStateChangeListener(object : RecyclerView.OnChildAttachStateChangeListener {
            override fun onChildViewAttachedToWindow(view: View) { scheduleCovers() }
            override fun onChildViewDetachedFromWindow(view: View) = Unit
        })
        list.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrollStateChanged(recyclerView: RecyclerView, newState: Int) {
                if (newState == RecyclerView.SCROLL_STATE_IDLE) scheduleCovers() else coverRunner?.let(recyclerView::removeCallbacks)
            }
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                val layout = recyclerView.layoutManager as? GridLayoutManager ?: return
                if (comicAdapter.itemCount > 0 && layout.findLastVisibleItemPosition() >= comicAdapter.itemCount - 6) model.loadMore()
            }
        })
        column.addView(list, LinearLayout.LayoutParams(-1, 0, 1f))
        val foot = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        pageStatus = label("", 17f, 0xFF9BA2AD.toInt())
        pageRetry = button("重试加载更多") { model.loadMore(retry = true) }.apply { visibility = View.GONE }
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

    private fun updateCatalog(screen: Screen.Catalog) {
        updateTabs(screen.recent)
        listHeading?.text = if (screen.keyword == null) screen.title else "漫画 · ${screen.keyword}"
        searchHint?.apply { text = if (screen.keyword == null) "输入关键词搜索漫画；轻小说尚未接入" else "轻小说尚未接入"; visibility = if (screen.keyword != null) View.VISIBLE else View.GONE }
        grid?.visibility = View.VISIBLE
        pageStatus?.text = when { screen.loadingMore -> "正在加载更多…"; screen.moreError != null -> "加载更多失败"; else -> "" }
        pageRetry?.visibility = if (screen.moreError != null) View.VISIBLE else View.GONE
        val list = grid ?: return
        val currentAdapter = adapter ?: return
        if (activeQueryId != screen.queryId) { activeQueryId = screen.queryId; lastItems = null }
        if (lastItems !== screen.comics) {
            lastItems = screen.comics
            currentAdapter.submitList(screen.comics) {
                if (restoreCatalogFocus && (model.state.value.screen as? Screen.Catalog)?.queryId == screen.queryId && currentAdapter.itemCount > 0) {
                    val position = catalogPosition.coerceIn(0, currentAdapter.itemCount - 1)
                    restoreItemFocus(list, position) { grid === list && (model.state.value.screen as? Screen.Catalog)?.queryId == screen.queryId }
                    restoreCatalogFocus = false
                }
                scheduleCovers()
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

    private fun buildDetail(detail: ComicDetail) {
        val column = contentColumn()
        val info = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val cover = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = rounded(0xFF252933.toInt(), 12f); clipToOutline = true
        }
        val url = detail.comic.cover.takeIf { it.isNotBlank() }?.let {
            if (detail.comic.source == Source.DOGE) GlideUrl(it, LazyHeaders.Builder().addHeader("Referer", "https://dogemanga.com/").build()) else GlideUrl(it)
        }
        Glide.with(cover).load(url).centerCrop().override(pt(150), pt(210)).into(cover)
        info.addView(cover, LinearLayout.LayoutParams(pt(150), pt(210)))
        val text = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(pt(26), 0, 0, 0) }
        text.addView(label(detail.comic.title, 34f, Color.WHITE).apply { typeface = Typeface.DEFAULT_BOLD }, LinearLayout.LayoutParams(-1, pt(55)))
        text.addView(label(detail.comic.authors.ifBlank { "作者未知" }, 21f, 0xFFB0B5BE.toInt()), LinearLayout.LayoutParams(-1, pt(40)))
        text.addView(label("章节 · ${detail.chapters.size} 项", 21f, 0xFFB0B5BE.toInt()), LinearLayout.LayoutParams(-1, pt(40)))
        info.addView(text, LinearLayout.LayoutParams(0, -2, 1f))
        column.addView(info, LinearLayout.LayoutParams(-1, pt(220)))
        column.addView(label("章节目录", 26f, Color.WHITE).apply { typeface = Typeface.DEFAULT_BOLD }, LinearLayout.LayoutParams(-1, pt(62)))
        if (detail.chapters.isEmpty()) { column.addView(label("暂无章节", 22f, 0xFF9DA4AE.toInt())); return }
        val list = RecyclerView(this).apply {
            layoutManager = GridLayoutManager(this@MainActivity, 5)
            setHasFixedSize(true); setItemViewCacheSize(15); itemAnimator = null
            clipToPadding = false; clipChildren = true
            adapter = ChapterAdapter(detail.chapters) { position, chapter -> chapterPosition = position; model.read(chapter) }
        }
        chapterGrid = list
        column.addView(list, LinearLayout.LayoutParams(-1, 0, 1f))
        chapterPosition = chapterPosition.coerceIn(0, detail.chapters.lastIndex)
        restoreItemFocus(list, chapterPosition) { chapterGrid === list && model.state.value.screen is Screen.Detail }
        addOverlay()
    }

    private fun buildReader() {
        pane.isFocusable = true; pane.isFocusableInTouchMode = true; pane.requestFocus()
        val column = contentColumn()
        readerHeading = label("", 22f, Color.WHITE)
        val toolbar = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        toolbar.addView(readerHeading, LinearLayout.LayoutParams(0, pt(58), 1f))
        toolbar.addView(button("上一页") { model.page(-1) }, LinearLayout.LayoutParams(pt(120), pt(48)).apply { marginStart = pt(12) })
        toolbar.addView(button("下一页") { model.page(1) }, LinearLayout.LayoutParams(pt(120), pt(48)).apply { marginStart = pt(12) })
        toolbar.addView(button("返回目录") { model.back() }, LinearLayout.LayoutParams(pt(140), pt(48)).apply { marginStart = pt(12) })
        column.addView(toolbar, LinearLayout.LayoutParams(-1, pt(58)))
        val host = FrameLayout(this)
        readerImage = ImageView(this).apply { scaleType = ImageView.ScaleType.FIT_CENTER }
        readerStatus = label("图片加载中…", 22f, 0xFFB0B5BE.toInt()).apply { gravity = Gravity.CENTER }
        host.addView(readerImage, FrameLayout.LayoutParams(-1, -1))
        host.addView(readerStatus, FrameLayout.LayoutParams(-1, -1))
        column.addView(host, LinearLayout.LayoutParams(-1, 0, 1f))
        column.addView(label("遥控器左右翻页 · 返回章节", 18f, 0xFF9DA4AE.toInt()).apply { gravity = Gravity.CENTER }, LinearLayout.LayoutParams(-1, pt(38)))
        addOverlay()
    }

    private fun updateReader(screen: Screen.Reader) {
        val total = screen.pages.size
        readerHeading?.text = "${screen.detail.comic.title} · ${screen.chapter.title} · ${if (total == 0) 0 else screen.index + 1}/$total"
        val image = readerImage ?: return
        val status = readerStatus ?: return
        val page = screen.pages.getOrNull(screen.index)
        if (page == null) { status.visibility = View.VISIBLE; status.text = "暂无可显示的页面"; return }
        if (readerLastUrl == page.url) return
        readerLastUrl = page.url
        status.visibility = View.VISIBLE; status.text = "图片加载中…"
        val url = GlideUrl(page.url, LazyHeaders.Builder().addHeader("Referer", page.referer).build())
        Glide.with(image).load(url).diskCacheStrategy(DiskCacheStrategy.NONE).listener(object : RequestListener<Drawable> {
            override fun onLoadFailed(e: GlideException?, model: Any?, target: Target<Drawable>, isFirstResource: Boolean): Boolean {
                status.text = "图片加载失败，请返回重试"; return false
            }
            override fun onResourceReady(resource: Drawable, model: Any, target: Target<Drawable>?, dataSource: DataSource, isFirstResource: Boolean): Boolean {
                status.visibility = View.GONE; return false
            }
        }).into(image)
    }

    private fun addOverlay() {
        val layer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
            setBackgroundColor(0xE608090C.toInt()); visibility = View.GONE
        }
        overlayText = label("", 25f, Color.WHITE).apply { gravity = Gravity.CENTER }
        overlayRetry = button("重试") {
            val current = model.state.value.screen as? Screen.Catalog
            if (model.state.value.error == null && current?.comics?.isEmpty() == true && current.next != null) model.loadMore(retry = true)
            else model.retry()
        }.apply { visibility = View.GONE }
        layer.addView(overlayText, LinearLayout.LayoutParams(-1, pt(64)))
        layer.addView(overlayRetry, LinearLayout.LayoutParams(pt(130), pt(56)).apply { topMargin = pt(14) })
        pane.addView(layer, FrameLayout.LayoutParams(-1, -1).apply {
            topMargin = pt(when (layoutKey) { "search" -> 260; "catalog" -> 170; else -> 0 })
        })
        overlay = layer
    }

    private fun updateOverlay(state: UiState) {
        val layer = overlay ?: return
        val screen = state.screen
        val empty = screen is Screen.Catalog && screen.ready && screen.comics.isEmpty() && state.error == null
        val shown = state.loading || state.error != null || empty
        layer.visibility = if (shown) View.VISIBLE else View.GONE
        overlayText?.text = when { state.loading || (empty && screen.loadingMore) -> "正在加载…"; state.error != null -> "加载失败：${state.error}"; empty -> "暂无内容"; else -> "" }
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
        gravity = Gravity.CENTER; isFocusable = true; isFocusableInTouchMode = false; isClickable = true
        defaultFocusHighlightEnabled = false; background = rounded(0xFF2B2D33.toInt(), 8f)
        setPadding(pt(16), 0, pt(16), 0)
        setOnFocusChangeListener { view, focused ->
            view.background = rounded(if (focused) Color.WHITE else 0xFF2B2D33.toInt(), 8f)
            (view as TextView).setTextColor(if (focused) 0xFF101114.toInt() else Color.WHITE)
        }
        setOnClickListener { click() }
    }
    private fun rounded(color: Int, radius: Float) = GradientDrawable().apply { setColor(color); cornerRadius = pt(radius).toFloat() }

    private fun restoreItemFocus(list: RecyclerView, position: Int, stillCurrent: () -> Boolean) {
        val version = focusVersion
        list.scrollToPosition(position)
        fun attempt(remaining: Int) {
            if (focusVersion != version || !stillCurrent()) return
            val view = list.findViewHolderForAdapterPosition(position)?.itemView
            if (view != null && view.isAttachedToWindow && view.requestFocus()) return
            if (remaining > 0) list.postOnAnimationDelayed({ attempt(remaining - 1) }, 32L)
        }
        list.post { attempt(12) }
    }

    private inner class ChapterAdapter(private val items: List<Chapter>, private val click: (Int, Chapter) -> Unit) : RecyclerView.Adapter<ChapterAdapter.Holder>() {
        inner class Holder(val text: TextView) : RecyclerView.ViewHolder(text)
        override fun getItemCount() = items.size
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
            val text = button("", {})
            text.layoutParams = RecyclerView.LayoutParams(-1, pt(72)).apply { setMargins(pt(6), pt(6), pt(6), pt(6)) }
            return Holder(text)
        }
        override fun onBindViewHolder(holder: Holder, position: Int) {
            val chapter = items[position]
            if (!TextUtils.equals(holder.text.text, chapter.title)) holder.text.text = chapter.title
            holder.text.setOnClickListener { val index = holder.bindingAdapterPosition; if (index != RecyclerView.NO_POSITION) click(index, items[index]) }
        }
    }
}
