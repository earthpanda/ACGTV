package com.earthpanda.acgtv

import android.content.Intent
import android.graphics.Color
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Parcelable
import android.content.Context
import android.view.LayoutInflater
import androidx.fragment.app.Fragment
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
import android.view.ViewTreeObserver
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.doOnPreDraw
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.leanback.widget.VerticalGridView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.RecyclerView
import androidx.recyclerview.widget.ConcatAdapter
import com.bumptech.glide.Glide
import com.bumptech.glide.load.resource.bitmap.CenterCrop
import com.bumptech.glide.load.resource.bitmap.RoundedCorners
import com.bumptech.glide.load.model.GlideUrl
import com.bumptech.glide.load.model.LazyHeaders
import com.bumptech.glide.request.target.Target
import kotlinx.coroutines.launch
import kotlin.math.roundToInt
import java.io.File

private const val CHAPTER_COLUMNS = 6

open class ContentFragment : Fragment(), TvPage {
    protected open val pageSection = MainSection.COMICS
    protected open val pageSource = Source.DOGE
    protected open val recentCatalog = false
    protected open val detailHost = false
    private val model: MainViewModel by lazy {
        ViewModelProvider(this, object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T =
                MainViewModel(!detailHost && pageSection == MainSection.COMICS, pageSource, pageSection, recentCatalog) as T
        })[MainViewModel::class.java]
    }
    private var contentPane: FrameLayout? = null
    private val pane get() = requireNotNull(contentPane)
    private var savedCatalogLayout: Parcelable? = null
    private var searchDraft: String? = null
    private var tabActive = true
    private val pageActive get() = tabActive && isResumed && !isHidden && parentFragment?.isHidden != true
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
    private val pagination = PaginationTrigger()
    private lateinit var navigation: GridNavigation
    private var glidePausedForNavigation = false
    private val catalogFocusListener = ViewTreeObserver.OnGlobalFocusChangeListener { _, _ ->
        val list = grid
        if (list != null && !list.hasFocus() &&
            (navigation.isHeld || navigation.suppressFocusVisuals || glidePausedForNavigation)) {
            adapter?.clearFocusVisuals(list)
            releaseNavigation()
            scheduleCovers()
            schedulePrewarm()
            if (BuildConfig.DEBUG) Log.d("ACGTVPerf", "catalog_navigation released reason=focus_left")
        }
    }
    private var lastItems: List<Comic>? = null
    private val catalogFocusPositions = mutableMapOf<String, Int>()
    private var committedQueryId = -1L
    private fun catalogFocusKey(screen: Screen.Catalog) = "${screen.source}:${screen.recent}:${screen.keyword.orEmpty()}"
    private var catalogPosition = 0
    private var chapterPosition = 0
    private var detailFavorite: TextView? = null
    private var detailOrder: TextView? = null
    private var detailActionButtons: List<TextView> = emptyList()
    private var comicFavoriteSaving = false
    private var comicFavoriteRequest = 0
    private var chapterNewestFirst = true
    private var restoreCatalogFocus = false
    private var activeQueryId = -1L
    private var listHeading: TextView? = null
    private var searchInput: EditText? = null
    private var searchHint: TextView? = null
    private var catalogFooter: CatalogFooterAdapter? = null
    private var pendingContentFocusVersion: Int? = null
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
    private var recordedReaderPosition = ""
    private var readerRestorePending = false
    private var focusVersion = 0
    private var detailStartedAt = 0L
    private val readerPreloads = mutableMapOf<Int, Target<File>>()
    private var chapterHoldColumn: Int? = null
    private var chapterRestorePending = false
    private var chapterRestoreVersion = 0
    private var chapterFocusSuppressed = false

    private fun pt(value: Number): Int = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_PT, value.toFloat(), resources.displayMetrics).roundToInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        chapterNewestFirst = savedInstanceState?.getBoolean("chapterNewestFirst") ?: true
        readerMode = runCatching { ReaderMode.valueOf(requireContext().getSharedPreferences("reader", Context.MODE_PRIVATE).getString("mode", "SCROLL") ?: "SCROLL") }.getOrDefault(ReaderMode.SCROLL)
        navigation = GridNavigation(resources.displayMetrics.xdpi / 72f)
        if (detailHost && model.state.value.screen == null) {
            val args = requireArguments()
            val source = runCatching { Source.valueOf(args.getString("source").orEmpty()) }.getOrNull()
            val id = args.getString("id").orEmpty()
            val title = args.getString("title").orEmpty()
            if (source !in listOf(Source.DOGE, Source.KUAIKAN) || id.isBlank() || title.isBlank() || ContentBlocklist.blocks(title)) {
                requireActivity().finish()
                return
            }
            detailStartedAt = SystemClock.elapsedRealtime()
            model.open(Comic(id, title, args.getString("cover").orEmpty(), args.getString("authors").orEmpty(), source!!))
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean("chapterNewestFirst", chapterNewestFirst)
        super.onSaveInstanceState(outState)
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View =
        FrameLayout(requireContext()).also {
            it.setBackgroundColor(0xFF08090C.toInt())
            it.clipChildren = false; it.clipToPadding = false
            contentPane = it
        }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        view.viewTreeObserver.addOnGlobalFocusChangeListener(catalogFocusListener)
        render(model.state.value)
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) { model.state.collect(::render) }
        }
    }

    override fun onResume() {
        super.onResume()
        if (!isHidden && parentFragment?.isHidden != true) {
            render(model.state.value)
            scheduleCovers(); schedulePrewarm(); scheduleChapterPrewarm()
        }
    }

    override fun onPause() {
        focusVersion++
        pagination.cancel()
        releaseNavigation()
        cancelPageCallbacks()
        grid?.stopScroll()
        chapterGrid?.stopScroll()
        super.onPause()
    }

    override fun setPageActive(active: Boolean) {
        if (tabActive == active) return
        tabActive = active
        if (!active) {
            focusVersion++
            pendingContentFocusVersion = null
            releaseNavigation()
            cancelPageCallbacks()
            grid?.stopScroll()
            chapterGrid?.stopScroll()
        } else if (pageActive) {
            render(model.state.value)
            scheduleCovers(); schedulePrewarm(); scheduleChapterPrewarm()
        }
    }

    private fun cancelPageCallbacks() {
        grid?.let { list ->
            coverRunner?.let(list::removeCallbacks)
            prewarmRunner?.let(list::removeCallbacks)
            prefetchRunner?.let(list::removeCallbacks)
        }
        chapterGrid?.let { list -> chapterPrewarmRunner?.let(list::removeCallbacks) }
        readerGrid?.let { list -> readerUpdateRunner?.let(list::removeCallbacks) }
        readerUpdatePending = false
    }

    override fun onDestroyView() {
        view?.viewTreeObserver?.takeIf { it.isAlive }?.removeOnGlobalFocusChangeListener(catalogFocusListener)
        savedCatalogLayout = grid?.layoutManager?.onSaveInstanceState()
        searchDraft = searchInput?.text?.toString() ?: searchDraft
        clearContent()
        layoutKey = null
        committedQueryId = -1L
        contentPane = null
        super.onDestroyView()
    }

    override fun handleBack(): Boolean {
        if (model.state.value.screen is Screen.Detail) restoreCatalogFocus = true
        return model.back()
    }

    fun setSearchSource(source: Source) { model.setSearchSource(source) }
    fun hasCatalogFocusMemory(): Boolean = (model.state.value.screen as? Screen.Catalog)?.let {
        catalogFocusPositions.containsKey(catalogFocusKey(it))
    } == true

    override fun handleKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN) focusVersion++
        if (event.action == KeyEvent.ACTION_DOWN && model.state.value.screen is Screen.Detail) {
            val action = detailActionButtons.indexOfFirst { it.hasFocus() }
            val order = detailOrder
            if (action >= 0) {
                when (event.keyCode) {
                    KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> {
                        detailActionButtons[(action + if (event.keyCode == KeyEvent.KEYCODE_DPAD_LEFT) -1 else 1).coerceIn(detailActionButtons.indices)].requestFocus()
                        return true
                    }
                    KeyEvent.KEYCODE_DPAD_UP -> return true
                    KeyEvent.KEYCODE_DPAD_DOWN -> { if (order?.visibility == View.VISIBLE) order.requestFocus(); return true }
                }
            } else if (order?.hasFocus() == true) {
                when (event.keyCode) {
                    KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> return true
                    KeyEvent.KEYCODE_DPAD_UP -> { detailActionButtons.lastOrNull()?.requestFocus(); return true }
                    KeyEvent.KEYCODE_DPAD_DOWN -> {
                        val size = (model.state.value.screen as? Screen.Detail)?.detail?.chapters?.size ?: 0
                        if (size > 0) { chapterPosition = (CHAPTER_COLUMNS - 1).coerceAtMost(size - 1); restoreChapterFocus() }
                        return true
                    }
                }
            } else if (event.keyCode == KeyEvent.KEYCODE_DPAD_UP && chapterGrid?.hasFocus() == true &&
                chapterGrid?.let { chapterAdapter?.focusedRow(it) } == 0) {
                releaseNavigation(); chapterGrid?.stopScroll()
                order?.requestFocus(); return true
            }
        }
        if (event.action == KeyEvent.ACTION_UP && event.keyCode in listOf(
                KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN,
                KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT)) {
            navigation.onKey(event)
            scheduleFocusRestore()
            resumeImagesWhenIdle()
            scheduleCovers()
        }
        val activeGrid = grid
        if (activeGrid?.hasFocus() == true) {
            val currentAdapter = adapter
            if (navigation.isReversing(event)) {
                navigation.restoreVersion++
                activeGrid.stopScroll()
                val row = activeGrid.findFocus()?.let(activeGrid::findContainingViewHolder)?.absoluteAdapterPosition
                if (row != null && row != RecyclerView.NO_POSITION) activeGrid.setSelectedPosition(row)
            }
            if (event.action == KeyEvent.ACTION_DOWN &&
                (event.keyCode == KeyEvent.KEYCODE_DPAD_UP || event.keyCode == KeyEvent.KEYCODE_DPAD_LEFT)) {
                pagination.cancel()
                prefetchRunner?.let(activeGrid::removeCallbacks)
            }
            if (event.action == KeyEvent.ACTION_DOWN &&
                (event.keyCode == KeyEvent.KEYCODE_DPAD_DOWN || event.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT)) {
                pagination.forward((model.state.value.screen as? Screen.Catalog)?.loadingMore == true)
                currentAdapter?.let { requestMoreNearEnd(activeGrid, it) }
            }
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
            if (navigation.isReversing(event)) {
                chapterRestoreVersion++
                activeChapters.stopScroll()
                chapterAdapter?.focusedRow(activeChapters)?.let { activeChapters.setSelectedPosition(it) }
            }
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
        return false
    }

    override fun onStop() {
        releaseNavigation()
        super.onStop()
    }

    override fun focusContent() {
        when (model.state.value.screen) {
            is Screen.Catalog -> if (model.state.value.section == MainSection.SEARCH) searchInput?.requestFocus() else focusCatalogContent()
            Screen.SearchStart -> searchInput?.requestFocus()
            is Screen.Detail -> restoreChapterFocus()
            else -> Unit
        }
    }

    private fun focusCatalogContent() {
        val screen = model.state.value.screen as? Screen.Catalog
        if (screen == null || !screen.ready || screen.comics.isEmpty() || committedQueryId != screen.queryId) {
            pendingContentFocusVersion = focusVersion
            return
        }
        pendingContentFocusVersion = null
        val list = grid ?: return
        val currentAdapter = adapter ?: return
        val position = (catalogFocusPositions[catalogFocusKey(screen)] ?: 0).coerceIn(0, screen.comics.lastIndex)
        restoreCardFocus(list, currentAdapter, position, screen.queryId)
    }

    private fun focusSidebar() { (activity as? MainActivity)?.focusSidebar() }

    private fun focusAboveContent() {
        if (pageSection == MainSection.SEARCH) searchInput?.requestFocus()
        else (parentFragment as? ComicSourceFragment)?.focusSelectedTab()
    }

    private fun render(state: UiState) {
        if (!tabActive) return
        val screen = state.screen
        if (screen is Screen.Detail && screen.ready && screen.detail.chapters.isNotEmpty() && arguments?.getBoolean("resume-home") == true) {
            arguments?.putBoolean("resume-home", false)
            viewLifecycleOwner.lifecycleScope.launch {
                val chapter = ComicStore(requireContext()).chapter(screen.detail.comic)
                if ((model.state.value.screen as? Screen.Detail)?.detail?.comic == screen.detail.comic) {
                    model.read(screen.detail.chapters.firstOrNull { it.id == chapter } ?: screen.detail.chapters.first())
                }
            }
        }
        val key = when (screen) {
            is Screen.Catalog -> if (screen.keyword == null) "catalog" else "search"
            Screen.SearchStart -> "search"
            is Screen.Placeholder -> "placeholder:${screen.section}"
            is Screen.Detail -> "detail:${screen.detail.comic.source}:${screen.detail.comic.id}:${screen.ready}"
            is Screen.Reader -> "reader:${screen.chapter.id}:${screen.ready}"
            null -> "empty"
        }
        if (key != layoutKey) {
            val retainedControl = if (screen is Screen.Detail && layoutKey?.startsWith("detail:${screen.detail.comic.source}:${screen.detail.comic.id}:") == true) {
                when {
                    detailFavorite?.hasFocus() == true -> "favorite"
                    detailOrder?.hasFocus() == true -> "order"
                    else -> detailActionButtons.indexOfFirst { it.hasFocus() }.takeIf { it >= 0 }?.let { "action:$it" }
                }
            } else null
            focusVersion++
            clearContent()
            layoutKey = key
            when (screen) {
                is Screen.Catalog -> if (screen.keyword == null) buildCatalog() else buildSearch(screen.keyword)
                Screen.SearchStart -> buildSearch(null)
                is Screen.Placeholder -> buildPlaceholder(screen.section)
                is Screen.Detail -> buildDetail(screen.detail, screen.ready, retainedControl)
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
                searchHint?.apply {
                    text = "当前来源：${model.selectedSource.label}；轻小说尚未接入"
                    visibility = View.VISIBLE
                }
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
        grid?.let { old -> coverRunner?.let(old::removeCallbacks); prewarmRunner?.let(old::removeCallbacks); prefetchRunner?.let(old::removeCallbacks); adapter?.releaseCovers(old); old.adapter = null }
        chapterGrid?.let { old -> chapterPrewarmRunner?.let(old::removeCallbacks); old.adapter = null }
        contentPane?.let(::clearImages)
        pane.removeAllViews()
        grid = null; chapterGrid = null; adapter = null; chapterAdapter = null; coverRunner = null; prewarmRunner = null; chapterPrewarmRunner = null; prefetchRunner = null; lastItems = null; activeQueryId = -1
        listHeading = null; searchInput = null; searchHint = null
        catalogFooter = null; overlay = null; overlayText = null; overlayLoading = null; overlayRetry = null
        readerGrid = null; readerUpdateRunner = null; readerUpdatePending = false; readerHeading = null; readerModeButton = null; readerRestorePending = false
        detailFavorite = null; detailOrder = null; detailActionButtons = emptyList()
        pane.isFocusableInTouchMode = false; pane.isFocusable = false
    }

    private fun clearImages(view: View) {
        if (view is ImageView) { Glide.with(view).clear(view); view.setImageDrawable(null) }
        if (view is ViewGroup) for (index in 0 until view.childCount) clearImages(view.getChildAt(index))
    }

    private fun contentColumn(bottomPadding: Int = pt(24)): LinearLayout = LinearLayout(requireContext()).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(pt(48), if (pageSection == MainSection.COMICS && !detailHost) 0 else pt(38), pt(32), bottomPadding)
        clipChildren = true; clipToPadding = false
        pane.addView(this, FrameLayout.LayoutParams(-1, -1))
    }

    private fun buildCatalog() {
        addCatalogGrid(contentColumn(bottomPadding = 0))
        addOverlay()
    }

    private fun buildSearch(keyword: String?) {
        val column = contentColumn(bottomPadding = 0)
        column.addView(label("搜索", 38f, Color.WHITE).apply { typeface = Typeface.DEFAULT_BOLD }, LinearLayout.LayoutParams(-1, pt(62)))
        val row = LinearLayout(requireContext()).apply { gravity = Gravity.CENTER_VERTICAL }
        val input = EditText(requireContext()).apply {
            setSingleLine(true); inputType = InputType.TYPE_CLASS_TEXT; imeOptions = EditorInfo.IME_ACTION_SEARCH
            hint = "搜索漫画和轻小说"; setHintTextColor(0xFF858B96.toInt()); setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_PT, 22f); setPadding(pt(20), 0, pt(20), 0)
            disableDefaultFocusHighlight()
            background = TvFocusStyle.background(::pt, false, normalColor = 0xFF22242A.toInt())
            setOnFocusChangeListener { view, focused ->
                view.background = TvFocusStyle.background(::pt, focused, normalColor = 0xFF22242A.toInt())
            }
            setText(searchDraft ?: keyword.orEmpty())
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
        requireContext().getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(input.windowToken, 0)
        catalogPosition = 0
        model.search(keyword)
    }

    private fun addCatalogGrid(column: LinearLayout) {
        val list = createCatalogGrid(requireContext(), ::pt, navigation)
        grid = list
        list.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> pagination.touchStart(event.y)
                MotionEvent.ACTION_MOVE -> pagination.touchMove(event.y, (model.state.value.screen as? Screen.Catalog)?.loadingMore == true)
                MotionEvent.ACTION_UP -> pagination.touchEnd()
                MotionEvent.ACTION_CANCEL -> pagination.cancel()
            }
            false
        }
        val comicAdapter = ComicGridAdapter(::pt, { position, comic ->
            catalogPosition = position
            if (!ContentBlocklist.blocks(comic.title)) startActivity(Intent(requireContext(), ComicDetailActivity::class.java).apply {
                putExtra("source", comic.source.name); putExtra("id", comic.id); putExtra("title", comic.title)
                putExtra("cover", comic.cover); putExtra("authors", comic.authors)
            })
        }, { position, keyCode ->
            when {
                keyCode == KeyEvent.KEYCODE_DPAD_LEFT && position % COMIC_COLUMNS == 0 -> {
                    focusSidebar()
                    true
                }
                keyCode == KeyEvent.KEYCODE_DPAD_UP && position < COMIC_COLUMNS -> {
                    focusAboveContent()
                    true
                }
                else -> false
            }
        }, { navigation.animateFocus }, { navigation.suppressFocusVisuals }, ::scheduleCovers, { position ->
            (model.state.value.screen as? Screen.Catalog)?.let {
                catalogFocusPositions[catalogFocusKey(it)] = position
                catalogPosition = position
            }
        })
        adapter = comicAdapter
        val footer = CatalogFooterAdapter(::pt) { model.loadMore(retry = true) }
        catalogFooter = footer
        list.adapter = ConcatAdapter(ConcatAdapter.Config.Builder().setIsolateViewTypes(false).build(), comicAdapter, footer)
        list.addItemDecoration(object : RecyclerView.ItemDecoration() {
            override fun getItemOffsets(outRect: Rect, view: View, parent: RecyclerView, state: RecyclerView.State) {
                val holder = parent.getChildViewHolder(view)
                outRect.set(0, 0, 0, if (holder.bindingAdapter === comicAdapter &&
                    holder.bindingAdapterPosition == comicAdapter.itemCount - 1) pt(24) else 0)
            }
        })
        coverRunner = object : Runnable {
            override fun run() {
                if (!pageActive || grid !== list || !list.isAttachedToWindow || !list.isShown ||
                    (list.hasFocus() && navigation.isHeld) || list.scrollState != RecyclerView.SCROLL_STATE_IDLE) {
                    if (BuildConfig.DEBUG) Log.d("ACGTVPerf", "cover_dispatch blocked active=$pageActive current=${grid === list} attached=${list.isAttachedToWindow} shown=${list.isShown} held=${navigation.isHeld} scroll=${list.scrollState}")
                    return
                }
                if (list.isComputingLayout) { list.postOnAnimation(this); return }
                val focused = list.findFocus()?.let(list::findContainingViewHolder) as? PosterGridAdapter<Comic>.Holder
                if (focused?.loadPendingCover() == true) { list.postOnAnimation(this); return }
                if (list.hasFocus() && navigation.isRecent) { list.postDelayed(this, 100L); return }
                for (i in 0 until list.childCount) {
                    val child = list.getChildAt(i)
                    if (child.bottom < 0 || child.top > list.height + pt(180)) continue
                    if ((list.getChildViewHolder(child) as? PosterGridAdapter<Comic>.Holder)?.loadPendingCover() == true) {
                        list.postOnAnimation(this); return
                    }
                }
            }
        }
        prewarmRunner = object : Runnable {
            override fun run() {
                if (!pageActive || grid !== list || !list.isAttachedToWindow || !list.isShown || navigation.isHeld) return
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
            if (pageActive && grid === list && list.isAttachedToWindow && list.isShown) requestMoreNearEnd(list, comicAdapter)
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
                if (dy < 0) { pagination.cancel(); prefetchRunner?.let(list::removeCallbacks) }
                else if (dy > 0) requestMoreNearEnd(list, comicAdapter)
            }
        })
        column.addView(list, LinearLayout.LayoutParams(-1, 0, 1f))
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
        if (!pageActive || !pagination.pending) return
        val current = model.state.value.screen as? Screen.Catalog ?: return
        if (!current.ready || current.next == null || current.loadingMore || current.moreError != null || current.comics.isEmpty()) return
        val lastRow = list.lastVisibleRow(comicAdapter)
        if (!PaginationPolicy.nearEnd(comicAdapter.itemCount, lastRow)) return
        val delay = nextAutoLoadMs - SystemClock.uptimeMillis()
        if (delay > 0) {
            prefetchRunner?.let { list.removeCallbacks(it); list.postDelayed(it, delay) }
            return
        }
        nextAutoLoadMs = SystemClock.uptimeMillis() + 1500L
        if (!pagination.consume()) return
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
        pagination.cancel()
        navigation.clear()
        chapterFocusSuppressed = false
        chapterGrid?.let { chapterAdapter?.setFocusedVisual(it, true) }
        chapterHoldColumn = null; chapterRestorePending = false; chapterRestoreVersion++
        if (glidePausedForNavigation) { Glide.with(this).resumeRequests(); glidePausedForNavigation = false }
    }

    private fun updateCatalog(screen: Screen.Catalog) {
        listHeading?.text = if (screen.keyword == null) screen.title else "漫画 · ${screen.keyword}"
        searchHint?.apply { text = "当前来源：${screen.source.label}；轻小说尚未接入"; visibility = if (screen.keyword != null) View.VISIBLE else View.GONE }
        grid?.visibility = View.VISIBLE
        catalogFooter?.submit(screen.loadingMore && screen.comics.isNotEmpty(), screen.moreError)
        val list = grid ?: return
        val currentAdapter = adapter ?: return
        if (activeQueryId != screen.queryId) {
            activeQueryId = screen.queryId; committedQueryId = -1L; lastItems = null; nextAutoLoadMs = 0L; pagination.cancel()
        }
        list.isFocusable = screen.comics.isNotEmpty()
        list.descendantFocusability = if (screen.comics.isEmpty()) ViewGroup.FOCUS_BLOCK_DESCENDANTS else ViewGroup.FOCUS_AFTER_DESCENDANTS
        if (lastItems !== screen.comics) {
            if (BuildConfig.DEBUG) Log.d("ACGTVPerf", "catalog_bind source=${screen.source} recent=${screen.recent} items=${screen.comics.size} item_sources=${screen.comics.map { it.source }.distinct()}")
            lastItems = screen.comics
            currentAdapter.submitList(screen.comics) {
                if (grid !== list || (model.state.value.screen as? Screen.Catalog)?.queryId != screen.queryId) return@submitList
                committedQueryId = screen.queryId
                savedCatalogLayout?.let { list.layoutManager?.onRestoreInstanceState(it); savedCatalogLayout = null }
                if (restoreCatalogFocus && (model.state.value.screen as? Screen.Catalog)?.queryId == screen.queryId && currentAdapter.itemCount > 0) {
                    val position = catalogPosition.coerceIn(0, screen.comics.lastIndex)
                    restoreCardFocus(list, currentAdapter, position, screen.queryId)
                    restoreCatalogFocus = false
                }
                scheduleCovers()
                schedulePrewarm()
                list.post { if (grid === list && !list.isComputingLayout) list.invalidateItemDecorations() }
                if (pendingContentFocusVersion == focusVersion && pageActive) focusCatalogContent()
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

    private fun buildDetail(detail: ComicDetail, ready: Boolean, retainedControl: String? = null) {
        val layout = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(pt(72), pt(45), pt(60), pt(36))
            clipChildren = true; clipToPadding = false
        }
        pane.addView(layout, FrameLayout.LayoutParams(-1, -1))
        val artwork = LinearLayout(requireContext()).apply { orientation = LinearLayout.VERTICAL }
        val cover = ImageView(requireContext()).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = rounded(0xFF252933.toInt(), 12f); outlineProvider = null
        }
        val url = detail.comic.cover.takeIf { it.isNotBlank() }?.let {
            if (detail.comic.source == Source.DOGE) GlideUrl(it, LazyHeaders.Builder().addHeader("Referer", "https://dogemanga.com/").build()) else GlideUrl(it)
        }
        Glide.with(cover).load(url).override(pt(320), pt(450)).transform(CenterCrop(), RoundedCorners(pt(12))).into(cover)
        artwork.addView(cover, LinearLayout.LayoutParams(pt(320), pt(450)))
        layout.addView(artwork, LinearLayout.LayoutParams(pt(320), -1))
        val column = LinearLayout(requireContext()).apply { orientation = LinearLayout.VERTICAL; setPadding(pt(50), 0, 0, 0); clipChildren = true }
        layout.addView(column, LinearLayout.LayoutParams(0, -1, 1f))
        column.addView(label(detail.comic.title, 42f, Color.WHITE).apply { typeface = Typeface.DEFAULT_BOLD }, LinearLayout.LayoutParams(-1, pt(65)))
        column.addView(label(if (ready) detail.comic.authors.ifBlank { "作者未知" } else "", 22f, 0xFFB0B5BE.toInt()), LinearLayout.LayoutParams(-1, pt(42)))
        column.addView(label(if (ready) "${detail.comic.source.label} · ${detail.chapters.size} 项章节" else detail.comic.source.label, 20f, 0xFF929AA8.toInt()), LinearLayout.LayoutParams(-1, pt(46)))
        val store = ComicStore(requireContext())
        val actions = LinearLayout(requireContext()).apply { gravity = Gravity.CENTER_VERTICAL }
        val favorite = button("加入收藏") {}
        detailFavorite = favorite
        val favoriteQuery = ++comicFavoriteRequest
        viewLifecycleOwner.lifecycleScope.launch {
            val selected = store.isFavorite(detail.comic)
            if (favoriteQuery == comicFavoriteRequest) favorite.text = if (selected) "取消收藏" else "加入收藏"
        }
        favorite.setOnClickListener {
            if (comicFavoriteSaving) return@setOnClickListener
            comicFavoriteSaving = true; comicFavoriteRequest++
            viewLifecycleOwner.lifecycleScope.launch {
                try { favorite.text = if (store.toggle(detail.comic)) "取消收藏" else "加入收藏" }
                finally { comicFavoriteSaving = false }
            }
        }
        actions.addView(favorite, LinearLayout.LayoutParams(-2, pt(52)))
        if (ready && detail.chapters.isNotEmpty()) actions.addView(button("继续阅读") {
            viewLifecycleOwner.lifecycleScope.launch {
                val chapter = store.chapter(detail.comic)
                model.read(detail.chapters.firstOrNull { it.id == chapter } ?: detail.chapters.first())
            }
        }, LinearLayout.LayoutParams(-2, pt(52)).apply { marginStart = pt(16) })
        detailActionButtons = (0 until actions.childCount).map { actions.getChildAt(it) as TextView }
        column.addView(actions, LinearLayout.LayoutParams(-1, pt(64)))
        val latestChapters = ChapterDirectoryPolicy.newestFirst(detail.chapters, oldestFirst = detail.comic.source == Source.KUAIKAN)
        val directoryHeading = LinearLayout(requireContext()).apply { gravity = Gravity.CENTER_VERTICAL }
        directoryHeading.addView(label("章节目录", 27f, Color.WHITE).apply { typeface = Typeface.DEFAULT_BOLD }, LinearLayout.LayoutParams(0, -1, 1f))
        val order = button(if (chapterNewestFirst) "倒序" else "正序") {}.apply {
            visibility = if (ready && detail.chapters.isNotEmpty()) View.VISIBLE else View.INVISIBLE
            contentDescription = if (chapterNewestFirst) "当前倒序，切换为正序" else "当前正序，切换为倒序"
        }
        detailOrder = order
        order.setOnClickListener {
            chapterNewestFirst = !chapterNewestFirst
            order.text = if (chapterNewestFirst) "倒序" else "正序"
            order.contentDescription = if (chapterNewestFirst) "当前倒序，切换为正序" else "当前正序，切换为倒序"
            focusVersion++; releaseNavigation(); chapterGrid?.stopScroll(); chapterPosition = 0
            chapterAdapter?.submit(if (chapterNewestFirst) latestChapters else latestChapters.asReversed())
            chapterGrid?.setSelectedPosition(0)
            scheduleChapterPrewarm()
        }
        directoryHeading.addView(order, LinearLayout.LayoutParams(-2, pt(52)))
        column.addView(directoryHeading, LinearLayout.LayoutParams(-1, pt(62)))
        val chapterArea = FrameLayout(requireContext())
        column.addView(chapterArea, LinearLayout.LayoutParams(-1, 0, 1f))
        if (detail.chapters.isEmpty()) {
            if (ready) chapterArea.addView(label("暂无章节", 22f, 0xFF9DA4AE.toInt()), FrameLayout.LayoutParams(-1, pt(60)))
            addOverlay(chapterArea)
            if (!ready || retainedControl != null) favorite.requestFocus()
            return
        }
        val directory = if (chapterNewestFirst) latestChapters else latestChapters.asReversed()
        chapterPosition = 0
        val chapters = ChapterAdapter(directory) { position, chapter -> chapterPosition = position; model.read(chapter) }
        chapterAdapter = chapters
        val list = VerticalGridView(requireContext()).apply {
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
                if (!pageActive || chapterGrid !== list || !list.isAttachedToWindow || !list.isShown || navigation.isHeld) return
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
        when {
            retainedControl == "favorite" -> favorite.requestFocus()
            retainedControl == "order" -> order.requestFocus()
            retainedControl?.startsWith("action:") == true -> detailActionButtons.getOrNull(retainedControl.substringAfter(':').toIntOrNull() ?: 0)?.requestFocus()
            else -> restoreChapterFocus()
        }
        scheduleChapterPrewarm()
        addOverlay(chapterArea)
    }

    private fun buildReader(screen: Screen.Reader) {
        val column = contentColumn()
        readerHeading = label("", 22f, Color.WHITE)
        column.addView(readerHeading, LinearLayout.LayoutParams(-1, pt(58)))
        val list = VerticalGridView(requireContext()).apply {
            setNumColumns(1); setFocusScrollStrategy(VerticalGridView.FOCUS_SCROLL_ITEM)
            setItemViewCacheSize(2); setExtraLayoutSpace(pt(450))
            recycledViewPool.setMaxRecycledViews(0, 4)
            itemAnimator = null; overScrollMode = View.OVER_SCROLL_NEVER
            isFocusable = true; isFocusableInTouchMode = true
            descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
            clipToPadding = false
        }
        readerGrid = list
        val gestures = GestureDetector(requireContext(), object : GestureDetector.SimpleOnGestureListener() {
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
                            viewLifecycleOwner.lifecycleScope.launch {
                                val page = ComicStore(requireContext()).page(screen.detail.comic, screen.chapter)
                                if (readerGrid === list && list.adapter == null) {
                                    setReaderPages(screen, list, page)
                                    scheduleReaderUpdate()
                                }
                            }
                        }
                    }
                }
            }
        }
        list.requestFocus()
        scheduleReaderUpdate()
        readerModeButton = button(readerModeHint(), ::switchReaderMode).apply {
            setPadding(pt(6), 0, pt(6), 0)
            setTextSize(TypedValue.COMPLEX_UNIT_PT, 18f)
            setSingleLine(false); maxLines = 3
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
        requireContext().getSharedPreferences("reader", Context.MODE_PRIVATE).edit().putString("mode", readerMode.name).apply()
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
        val progressKey = "${reader.detail.comic.source}:${reader.detail.comic.id}:${reader.chapter.id}:$first"
        if (reader.ready && list.adapter != null && reader.pages.isNotEmpty() && recordedReaderPosition != progressKey) {
            recordedReaderPosition = progressKey
            ComicStore(requireContext()).record(reader.detail.comic, reader.chapter, first)
        }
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
        val layer = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
            visibility = View.GONE
        }
        overlayText = label("", 25f, Color.WHITE).apply { gravity = Gravity.CENTER }
        overlayLoading = LoadingIndicator(requireContext(), ::pt)
        overlayRetry = button("重试") {
            val current = model.state.value.screen as? Screen.Catalog
            if (model.state.value.error == null && current?.comics?.isEmpty() == true && current.next != null) model.loadMore(retry = true)
            else model.retry()
        }.apply { visibility = View.GONE }
        layer.addView(overlayLoading, LinearLayout.LayoutParams(-2, -2))
        layer.addView(overlayText, LinearLayout.LayoutParams(-1, pt(64)))
        layer.addView(overlayRetry, LinearLayout.LayoutParams(pt(130), pt(56)).apply { topMargin = pt(14) })
        container.addView(layer, FrameLayout.LayoutParams(-1, -1).apply {
            if (container === pane) topMargin = pt(when { layoutKey == "search" -> 260; layoutKey == "catalog" -> 0; else -> 0 })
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
        if (detailHost && pageActive && state.error != null && !overlayRetry!!.hasFocus()) overlayRetry?.requestFocus()
    }

    private fun label(value: String, size: Float, color: Int): TextView = TextView(requireContext()).apply {
        text = value; setTextColor(color); setTextSize(TypedValue.COMPLEX_UNIT_PT, size)
        setSingleLine(true); ellipsize = TextUtils.TruncateAt.END; gravity = Gravity.CENTER_VERTICAL
    }
    private fun button(value: String, click: () -> Unit): TextView = label(value, 20f, Color.WHITE).apply {
        val normal = TvFocusStyle.background(::pt, false, normalColor = 0xFF2B2D33.toInt())
        val focusedBackground = TvFocusStyle.background(::pt, true)
        gravity = Gravity.CENTER; isFocusable = true; isFocusableInTouchMode = false; isClickable = true
        disableDefaultFocusHighlight(); background = normal
        setPadding(pt(16), 0, pt(16), 0)
        setOnFocusChangeListener { view, focused ->
            view.background = if (focused) focusedBackground else normal
            (view as TextView).setTextColor(Color.WHITE)
        }
        setOnClickListener { click() }
    }
    private fun rounded(color: Int, radius: Float) = GradientDrawable().apply { setColor(color); cornerRadius = pt(radius).toFloat() }

    private fun restoreCardFocus(list: VerticalGridView, currentAdapter: ComicGridAdapter, position: Int, queryId: Long) {
        val version = focusVersion
        list.scrollToPosition(position / COMIC_COLUMNS)
        fun attempt(remaining: Int) {
            if (!pageActive || focusVersion != version || grid !== list || (model.state.value.screen as? Screen.Catalog)?.queryId != queryId) return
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
        list.scrollToPosition(position / CHAPTER_COLUMNS)
        fun attempt(remaining: Int) {
            if (!pageActive || focusVersion != version || chapterGrid !== list || model.state.value.screen !is Screen.Detail) return
            if (list.isComputingLayout || list.isLayoutRequested || list.hasPendingAdapterUpdates()) {
                if (remaining > 0) list.postOnAnimationDelayed({ attempt(remaining - 1) }, 32L)
                return
            }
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

    private inner class ChapterAdapter(private var items: List<Chapter>, private val click: (Int, Chapter) -> Unit) : RecyclerView.Adapter<ChapterAdapter.Holder>() {
        private var lastDirection = KeyEvent.KEYCODE_UNKNOWN
        fun submit(chapters: List<Chapter>) { lastDirection = KeyEvent.KEYCODE_UNKNOWN; items = chapters; notifyDataSetChanged() }
        private val preparedButtons = ArrayDeque<TextView>()
        inner class Holder(row: ConstraintLayout, val buttons: List<TextView>) : RecyclerView.ViewHolder(row)
        override fun getItemCount() = (items.size + CHAPTER_COLUMNS - 1) / CHAPTER_COLUMNS
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
            val row = ConstraintLayout(requireContext()).apply {
                layoutParams = RecyclerView.LayoutParams(-1, pt(84))
                clipChildren = false; clipToPadding = false
                descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
            }
            val buttons = (0 until CHAPTER_COLUMNS).map { column ->
                (if (preparedButtons.isEmpty()) button("", {}) else preparedButtons.removeFirst()).also { text ->
                    text.id = View.generateViewId()
                    val originalFocusListener = text.onFocusChangeListener
                    var showingFocus = false
                    text.marqueeRepeatLimit = -1
                    text.onFocusChangeListener = View.OnFocusChangeListener { view, focused ->
                        val rowIndex = chapterGrid?.getChildAdapterPosition(row) ?: RecyclerView.NO_POSITION
                        val index = rowIndex * CHAPTER_COLUMNS + column
                        val showFocus = view.hasFocus() && (!chapterFocusSuppressed || GridBoundaryPolicy.blocked(index, items.size, CHAPTER_COLUMNS, lastDirection))
                        if (showFocus == showingFocus) return@OnFocusChangeListener
                        showingFocus = showFocus
                        originalFocusListener?.onFocusChange(view, showFocus)
                        val ellipsize = if (showFocus) TextUtils.TruncateAt.MARQUEE else TextUtils.TruncateAt.END
                        if (text.ellipsize != ellipsize) text.ellipsize = ellipsize
                        if (text.isSelected != showFocus) text.isSelected = showFocus
                        if (BuildConfig.DEBUG && showFocus) Log.d("ACGTVPerf", "chapter_focus row=${chapterGrid?.getChildAdapterPosition(row)} column=$column")
                    }
                    row.addView(text, ConstraintLayout.LayoutParams(0, pt(72)))
                }
            }
            buttons.forEachIndexed { column, text ->
                text.layoutParams = ConstraintLayout.LayoutParams(0, pt(72)).apply {
                    horizontalWeight = 1f
                    if (column == 0) startToStart = ConstraintLayout.LayoutParams.PARENT_ID else startToEnd = buttons[column - 1].id
                    if (column == CHAPTER_COLUMNS - 1) endToEnd = ConstraintLayout.LayoutParams.PARENT_ID else endToStart = buttons[column + 1].id
                    topToTop = ConstraintLayout.LayoutParams.PARENT_ID
                    marginStart = pt(6); marginEnd = pt(6); topMargin = pt(6)
                }
            }
            val holder = Holder(row, buttons)
            buttons.forEachIndexed { column, text -> text.setOnClickListener {
                val rowIndex = holder.bindingAdapterPosition
                val index = rowIndex * CHAPTER_COLUMNS + column
                if (rowIndex != RecyclerView.NO_POSITION && index in items.indices) click(index, items[index])
            } }
            buttons.forEachIndexed { column, text -> text.setOnKeyListener { _, code, event ->
                if (event.action == KeyEvent.ACTION_DOWN && holder.bindingAdapterPosition != RecyclerView.NO_POSITION) {
                    val index = holder.bindingAdapterPosition * CHAPTER_COLUMNS + column
                    lastDirection = code
                    text.onFocusChangeListener?.onFocusChange(text, text.hasFocus())
                }
                false
            } }
            return holder
        }
        override fun onBindViewHolder(holder: Holder, position: Int) {
            holder.buttons.forEachIndexed { column, text ->
                val chapter = items.getOrNull(position * CHAPTER_COLUMNS + column)
                text.visibility = if (chapter == null) View.INVISIBLE else View.VISIBLE
                if (chapter != null && !TextUtils.equals(text.text, chapter.title)) text.text = chapter.title
            }
        }
        fun focusChapter(list: RecyclerView, position: Int): Boolean =
            (list.findViewHolderForAdapterPosition(position / CHAPTER_COLUMNS) as? Holder)?.buttons?.getOrNull(position % CHAPTER_COLUMNS)?.requestFocus() == true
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
            view.onFocusChangeListener?.onFocusChange(view, view.hasFocus())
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
            if (preparedButtons.size == CHAPTER_COLUMNS) list.recycledViewPool.putRecycledView(createViewHolder(list, 0))
        }
        override fun onDetachedFromRecyclerView(recyclerView: RecyclerView) { preparedButtons.clear(); super.onDetachedFromRecyclerView(recyclerView) }
    }
}
