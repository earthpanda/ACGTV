package com.earthpanda.acgtv

import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.text.TextUtils
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.FrameLayout
import android.widget.TextView
import androidx.leanback.widget.ViewHolderTask
import androidx.leanback.widget.VerticalGridView
import androidx.core.view.doOnNextLayout
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.RecyclerView
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.LinearLayoutManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay

class NovelDetailActivity : TvActivity() {
    private lateinit var ui: NovelUi
    private lateinit var book: NovelBook
    private lateinit var store: NovelStore
    private lateinit var navigation: GridNavigation
    private lateinit var grid: VerticalGridView
    private lateinit var rows: NovelChapterRows
    private lateinit var title: TextView
    private lateinit var author: TextView
    private lateinit var intro: TextView
    private lateinit var tags: TextView
    private lateinit var volume: RecyclerView
    private lateinit var directoryControls: LinearLayout
    private var volumeAdapter: NovelTypeAdapter? = null
    private var volumeLoader: DeferredTabLoader<Int>? = null
    private lateinit var count: TextView
    private lateinit var read: TextView
    private lateinit var favorite: TextView
    private lateinit var order: TextView
    private var actionButtons: List<TextView> = emptyList()
    private var lastActionIndex = 0
    private lateinit var status: TextView
    private lateinit var spinner: LoadingIndicator
    private lateinit var cover: NovelCover
    private var detail: NovelDetail? = null
    private var loading: Job? = null
    private var refreshTimer: Job? = null
    private var volumeIndex = 0
    private var boundVolumeIndex = -1
    private var chapterIndex = 0
    private var preferredColumn = 0
    private var targetIndex: Int? = null
    private var focusVersion = 0
    private var reversed = true
    private var freshDirectory = true
    private var progressRequest = 0
    private var favoriteRequest = 0
    private var favoriteSaving = false
    private val coverTask = Runnable { cover.load(ui.pt(275), ui.pt(390)) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        book = intent.novel() ?: run { finish(); return }
        ui = NovelUi(this); store = NovelStore(this); navigation = GridNavigation(resources.displayMetrics.xdpi / 72f)
        volumeIndex = savedInstanceState?.getInt("volume") ?: 0; chapterIndex = savedInstanceState?.getInt("chapter") ?: 0
        reversed = savedInstanceState?.getBoolean("reversed") ?: true
        freshDirectory = savedInstanceState == null
        build(); fetch()
    }
    override fun onSaveInstanceState(outState: Bundle) { outState.putInt("volume", volumeIndex); outState.putInt("chapter", chapterIndex); outState.putBoolean("reversed", reversed); super.onSaveInstanceState(outState) }
    private fun build() {
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(ui.background); setPadding(pt(70), pt(30), pt(70), 0) }
        root.addView(ui.label("轻小说  /  ${book.source.label}").apply {
            setPadding(pt(23), 0, pt(23), 0)
            background = ui.shape(0xFF202735.toInt(), 10)
        }, LinearLayout.LayoutParams(-2, pt(44)))
        val meta = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, pt(24), 0, 0) }
        cover = NovelCover(this, ui).apply { bind(book) }; meta.addView(cover, LinearLayout.LayoutParams(pt(275), pt(390)))
        val copy = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(pt(48), 0, 0, 0) }
        copy.addView(ui.label("${book.source.label}  ·  简体中文", 15f, 0xFFAFBEE1.toInt()))
        title = ui.label(book.title, 38f).apply { setSingleLine(); ellipsize = TextUtils.TruncateAt.END; typeface = android.graphics.Typeface.DEFAULT_BOLD }
        copy.addView(title, LinearLayout.LayoutParams(-1, -2).apply { topMargin = pt(13) })
        author = ui.label(book.author, 20f, ui.muted); copy.addView(author, LinearLayout.LayoutParams(-1, pt(40)))
        tags = ui.label(book.tags.joinToString("  ·  "), 16f, 0xFFADBEDB.toInt()); copy.addView(tags, LinearLayout.LayoutParams(-1, pt(34)))
        intro = ui.label(book.intro, 20f, 0xFFA9B1C0.toInt()).apply { setSingleLine(false); maxLines = 2; ellipsize = TextUtils.TruncateAt.END; setLineSpacing(pt(6).toFloat(), 1.1f) }
        copy.addView(intro, LinearLayout.LayoutParams(-1, pt(88)).apply { topMargin = pt(12) })
        val actions = LinearLayout(this)
        read = ui.button("开始阅读", primary = true, subtle = true) { val current = rows.items.getOrNull(chapterIndex) ?: detail?.chapters?.firstOrNull(); if (current != null) open(current) }
        favorite = ui.button("加入书架") {
            if (favoriteSaving) return@button
            favoriteRequest++
            favoriteSaving = true
            lifecycleScope.launch {
                try { favorite.text = if (store.toggle(book)) "已加入书架" else "加入书架" }
                finally { favoriteSaving = false }
            }
        }
        actions.addView(read, LinearLayout.LayoutParams(-2, pt(56)))
        actions.addView(favorite, LinearLayout.LayoutParams(-2, pt(56)).apply { marginStart = pt(16) })
        val description = ui.button("作品简介") { showIntro() }
        actions.addView(description, LinearLayout.LayoutParams(-2, pt(56)).apply { marginStart = pt(16) })
        actionButtons = listOf(read, favorite, description)
        copy.addView(actions, LinearLayout.LayoutParams(-1, -2).apply { topMargin = pt(15) })
        meta.addView(copy, LinearLayout.LayoutParams(0, pt(390), 1f)); root.addView(meta)
        val directory = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(0, pt(28), 0, pt(15)) }
        count = ui.label("目录与分卷", 26f); directory.addView(count, LinearLayout.LayoutParams(pt(420), -2))
        directoryControls = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; visibility = View.INVISIBLE }
        val volumeArea = FrameLayout(this)
        volume = RecyclerView(this).apply {
            layoutManager = TabLayoutManager(this@NovelDetailActivity).apply { initialPrefetchItemCount = 3 }
            setHasFixedSize(true); itemAnimator = null
            setPadding(pt(5), pt(5), pt(5), pt(5)); background = ui.shape(0xFF1D222D.toInt(), 14)
        }
        volumeArea.addView(volume, FrameLayout.LayoutParams(-2, pt(61), Gravity.END or Gravity.CENTER_VERTICAL))
        directoryControls.addView(volumeArea, LinearLayout.LayoutParams(0, pt(61), 1f))
        volumeLoader = DeferredTabLoader({ task, delay -> volume.postDelayed(task, delay); Unit }, { volume.removeCallbacks(it); Unit }, { bindVolume() })
        order = ui.button(if (reversed) "倒序" else "正序") {
            volumeLoader?.flush(); reversed = !reversed; chapterIndex = 0; bindVolume()
        }
        directoryControls.addView(order, LinearLayout.LayoutParams(pt(148), pt(56)).apply { marginStart = pt(16) })
        directory.addView(directoryControls, LinearLayout.LayoutParams(0, pt(61), 1f))
        root.addView(directory)
        val content = FrameLayout(this)
        grid = VerticalGridView(this).apply {
            setNumColumns(1); setWindowAlignment(VerticalGridView.WINDOW_ALIGN_BOTH_EDGE)
            setSmoothScrollByBehavior(navigation); setSmoothScrollMaxPendingMoves(3); setExtraLayoutSpace(pt(60))
            setPadding(pt(5), pt(8), pt(5), 0); clipToPadding = false; clipChildren = false
            setHasFixedSize(true); setItemViewCacheSize(1); itemAnimator = null
        }
        rows = NovelChapterRows(ui, { chapter -> chapterIndex = rows.items.indexOf(chapter); open(chapter) }, { index -> chapterIndex = index }, ::chapterKey, { navigation.suppressFocusVisuals })
        grid.adapter = rows
        content.addView(grid, FrameLayout.LayoutParams(-1, -1))
        spinner = LoadingIndicator(this, ::pt)
        content.addView(spinner, FrameLayout.LayoutParams(pt(80), pt(80), Gravity.CENTER))
        status = ui.button("") { fetch() }.apply { setTextSize(android.util.TypedValue.COMPLEX_UNIT_PT, 18f); visibility = View.GONE }
        content.addView(status, FrameLayout.LayoutParams(-2, pt(60), Gravity.CENTER))
        root.addView(content, LinearLayout.LayoutParams(-1, 0, 1f)); setContentView(root)
        cover.post(coverTask); read.requestFocus()
    }
    private fun fetch() {
        if (loading?.isActive == true) return
        if (detail == null) spinner.visibility = View.VISIBLE
        status.visibility = View.GONE; status.isFocusable = false
        loading = lifecycleScope.launch {
            try {
                NovelRepository(applicationContext).detailUpdates(book).collect { value ->
                    if (value == detail) return@collect
                    val previous = detail
                    val directoryChanged = previous?.volumes != value.volumes
                    val tabsChanged = previous?.volumes?.map { it.title } != value.volumes.map { it.title }
                    // Let a held direction settle before replacing chapter rows.
                    while (directoryChanged && detail != null && navigation.isHeld) delay(50)
                    if (directoryChanged) volumeLoader?.flush()
                    val selected = rows.items.getOrNull(chapterIndex)?.url
                    val previousVolume = detail?.volumes?.getOrNull(volumeIndex)?.title
                    val restoreVolumeFocus = volume.hasFocus()
                    val coverChanged = book.key != value.book.key || book.cover != value.book.cover || book.title != value.book.title
                    detail = value; book = value.book
                    if (freshDirectory) {
                        volumeIndex = ChapterDirectoryPolicy.latestVolume(value.volumes)
                        chapterIndex = 0; reversed = true; freshDirectory = false
                    } else if (directoryChanged && selected != null) {
                        val matching = value.volumes.indexOfFirst { volume -> volume.chapters.any { it.url == selected } }
                        volumeIndex = matching.takeIf { it >= 0 }
                            ?: value.volumes.indexOfFirst { it.title == previousVolume }.coerceAtLeast(0)
                        val chapters = value.volumes[volumeIndex].chapters
                        chapterIndex = (if (reversed) ChapterDirectoryPolicy.newestFirst(chapters) else chapters)
                            .indexOfFirst { it.url == selected }.coerceAtLeast(0)
                    }
                    var labelsChanged = 0
                    fun bindLabel(view: TextView, text: String) {
                        if (!TextUtils.equals(view.text, text)) { view.text = text; labelsChanged++ }
                    }
                    bindLabel(title, book.title); bindLabel(author, book.author); bindLabel(intro, book.intro)
                    bindLabel(tags, book.tags.joinToString("  ·  "))
                    if (coverChanged) { cover.bind(book); cover.post(coverTask) }
                    if (directoryChanged) {
                        if (tabsChanged || volumeAdapter == null) bindVolumeTabs()
                        bindVolume()
                        directoryControls.visibility = View.VISIBLE
                        spinner.visibility = View.GONE; status.visibility = View.GONE
                        if (tabsChanged && restoreVolumeFocus) focusVolume()
                        refreshProgress()
                    }
                    if (BuildConfig.DEBUG) android.util.Log.d("ACGTVNovel", "detail_bind labels=$labelsChanged cover=$coverChanged volume_tabs=$tabsChanged directory=$directoryChanged")
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { spinner.visibility = View.GONE; status.visibility = View.VISIBLE; status.text = "${e.message ?: "加载失败"} · 按确定重试"; status.isFocusable = true }
        }
    }
    private fun bindVolume() {
        val value = detail ?: return
        volumeIndex = volumeIndex.coerceIn(value.volumes.indices)
        val current = value.volumes[volumeIndex]
        val direction = if (reversed) "倒序" else "正序"
        if (!TextUtils.equals(order.text, direction)) order.text = direction
        if (volumeAdapter?.selected != volumeIndex.toString()) { volumeAdapter?.selected = volumeIndex.toString(); volumeAdapter?.refresh(volume) }
        val description = "目录与分卷  ·  ${value.volumes.size} 卷 ${value.chapters.size} 章"
        if (!TextUtils.equals(count.text, description)) count.text = description
        val chapters = if (reversed) ChapterDirectoryPolicy.newestFirst(current.chapters) else current.chapters
        val volumeChanged = boundVolumeIndex != volumeIndex
        val changed = volumeChanged || rows.items != chapters
        val focused = rows.focusedIndex(grid)
        val focusedChapter = focused?.let { rows.items.getOrNull(it)?.url }
        boundVolumeIndex = volumeIndex
        rows.submit(chapters)
        chapterIndex = chapterIndex.coerceIn(0, (rows.items.size - 1).coerceAtLeast(0)); preferredColumn = chapterIndex % 4
        if (!changed) return
        val restoreFocus = grid.hasFocus()
        if (!volumeChanged && restoreFocus && focused == chapterIndex && focusedChapter == chapters.getOrNull(chapterIndex)?.url) return
        if (!volumeChanged && !restoreFocus && grid.selectedPosition == chapterIndex / 4) return
        focusVersion++; targetIndex = null; grid.stopScroll()
        if (restoreFocus) focusChapter(chapterIndex, smooth = false)
        else grid.setSelectedPosition(chapterIndex / 4)
    }
    private suspend fun refreshProgress() {
        val detail = detail ?: return; val request = ++progressRequest
        val progress = store.progress(book)
        if (request != progressRequest) return
        val chapter = detail.chapters.firstOrNull { it.url == progress?.first }
        val label = if (chapter == null) "开始阅读" else "继续阅读"
        if (!TextUtils.equals(read.text, label)) read.text = label
        read.setOnClickListener { open(chapter ?: detail.chapters.first()) }
    }
    private suspend fun refreshFavorite() {
        val request = ++favoriteRequest
        val selected = store.isFavorite(book)
        val label = if (selected) "已加入书架" else "加入书架"
        if (request == favoriteRequest && !TextUtils.equals(favorite.text, label)) favorite.text = label
    }
    private fun open(chapter: NovelChapter) {
        if (chapter.restricted) { AlertDialog.Builder(this).setTitle("章节受限").setMessage("本章节需要登录或付费，请前往原站查看权限。").setPositiveButton("返回目录", null).show(); return }
        startActivity(Intent(this, NovelReaderActivity::class.java).putNovel(book).putExtra("chapter", chapter.url))
    }
    private fun bindVolumeTabs() {
        val value = detail ?: return
        volumeAdapter = NovelTypeAdapter(ui, value.volumes.mapIndexed { index, item -> NovelCategory(index.toString(), item.title) }, { item, immediate ->
            val index = item.id.toInt()
            if (index != volumeIndex) {
                volumeIndex = index; chapterIndex = 0; targetIndex = null; focusVersion++
                volumeAdapter?.selected = item.id; volumeAdapter?.refresh(volume); volumeLoader?.select(index)
            }
            if (immediate) volumeLoader?.flush()
        }, { volumeLoader?.flush(); focusChapter(chapterIndex) }, { read.requestFocus() }).apply { selected = volumeIndex.toString() }
        volume.adapter = volumeAdapter
        volume.scrollToPosition(volumeIndex)
    }
    private fun focusVolume() = focusVolumeItem(volumeIndex)
    private fun focusVolumeItem(index: Int) {
        val adapter = volumeAdapter ?: return
        val target = index.coerceIn(adapter.items.indices)
        focusVersion++; targetIndex = null; navigation.clear(); grid.stopScroll(); rows.refresh(grid)
        volume.stopScroll()
        val version = focusVersion
        val holder = volume.findViewHolderForAdapterPosition(target)
        if (holder != null && holder.itemView.left >= volume.paddingLeft && holder.itemView.right <= volume.width - volume.paddingRight) holder.itemView.requestFocus()
        else {
            volume.doOnNextLayout { if (version == focusVersion) volume.findViewHolderForAdapterPosition(target)?.itemView?.requestFocus() }
            volume.scrollToPosition(target)
        }
    }
    private fun showIntro() { AlertDialog.Builder(this).setTitle(book.title).setMessage(book.intro.ifBlank { "来源暂未提供简介" }).setPositiveButton("返回目录", null).show() }
    private fun chapterKey(index: Int, code: Int): Boolean {
        val current = targetIndex ?: index; val size = rows.items.size
        val row = current / 4; val col = current % 4
        when (code) {
            KeyEvent.KEYCODE_DPAD_LEFT -> if (col > 0) { preferredColumn = col - 1; focusChapter(current - 1) }
            KeyEvent.KEYCODE_DPAD_RIGHT -> if (col < 3 && current + 1 < size) { preferredColumn = col + 1; focusChapter(current + 1) }
            KeyEvent.KEYCODE_DPAD_UP -> if (row == 0) { focusVolume(); return true } else focusChapter(((row - 1) * 4 + preferredColumn).coerceAtMost(size - 1))
            KeyEvent.KEYCODE_DPAD_DOWN -> if (row < (size - 1) / 4) focusChapter(((row + 1) * 4 + preferredColumn).coerceAtMost(size - 1))
            else -> return false
        }; return true
    }
    private fun focusChapter(index: Int, smooth: Boolean = grid.hasFocus()) {
        if (rows.items.isEmpty()) return
        val target = index.coerceIn(rows.items.indices); targetIndex = target
        navigation.suppressFocusVisuals = true; rows.refresh(grid)
        val version = ++focusVersion
        val task = object : ViewHolderTask {
            override fun run(holder: RecyclerView.ViewHolder) {
                if (version != focusVersion) return
                rows.focus(grid, target); chapterIndex = target
                navigation.suppressFocusVisuals = navigation.isHeld; rows.refresh(grid)
                if (!navigation.isHeld) targetIndex = null
            }
        }
        fun position(remaining: Int) {
            if (version != focusVersion || isFinishing) return
            if (grid.isComputingLayout || grid.isLayoutRequested || grid.hasPendingAdapterUpdates()) {
                if (remaining > 0) grid.postOnAnimation { position(remaining - 1) }
                return
            }
            if (smooth) grid.setSelectedPositionSmooth(target / 4, task) else grid.setSelectedPosition(target / 4, task)
        }
        position(12)
    }
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN) {
            if (!grid.hasFocus() && event.keyCode in listOf(KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT)) { focusVersion++; targetIndex = null }
            val action = actionButtons.indexOfFirst { it.hasFocus() }
            if (action >= 0) {
                lastActionIndex = action
                when (event.keyCode) {
                    KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> {
                        val step = if (event.keyCode == KeyEvent.KEYCODE_DPAD_LEFT) -1 else 1
                        var target = action + step
                        while (target in actionButtons.indices && !actionButtons[target].isEnabled) target += step
                        actionButtons.getOrNull(target)?.requestFocus()
                        return true
                    }
                    KeyEvent.KEYCODE_DPAD_UP -> return true
                    KeyEvent.KEYCODE_DPAD_DOWN -> { if (directoryControls.visibility == View.VISIBLE) focusVolume(); return true }
                }
            } else if (::order.isInitialized && (volume.hasFocus() || order.hasFocus())) {
                when (event.keyCode) {
                    KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> {
                        val last = volumeAdapter?.items?.lastIndex ?: return true
                        if (order.hasFocus()) {
                            if (event.keyCode == KeyEvent.KEYCODE_DPAD_LEFT) focusVolumeItem(last)
                        } else {
                            val position = currentFocus?.let(volume::findContainingViewHolder)?.bindingAdapterPosition
                                ?.takeIf { it >= 0 } ?: volumeIndex
                            if (event.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT && position == last) { volumeLoader?.flush(); order.requestFocus() }
                            else focusVolumeItem((position + if (event.keyCode == KeyEvent.KEYCODE_DPAD_LEFT) -1 else 1).coerceIn(0, last))
                        }
                        return true
                    }
                    KeyEvent.KEYCODE_DPAD_UP -> { actionButtons.getOrNull(lastActionIndex)?.requestFocus(); return true }
                    KeyEvent.KEYCODE_DPAD_DOWN -> { volumeLoader?.flush(); focusChapter(chapterIndex); return true }
                }
            }
        }
        if (::navigation.isInitialized) {
            if (grid.hasFocus() && navigation.isReversing(event)) {
                focusVersion++; targetIndex = null; grid.stopScroll()
                preferredColumn = chapterIndex % 4
            }
            val held = navigation.isHeld
            if (grid.hasFocus() || event.action == KeyEvent.ACTION_UP) navigation.onKey(event)
            if (navigation.isHeld) { navigation.suppressFocusVisuals = true; rows.refresh(grid) }
            if (held && event.action == KeyEvent.ACTION_UP && !navigation.isHeld) targetIndex?.let(::focusChapter)
        }
        return super.dispatchKeyEvent(event)
    }
    override fun onResume() {
        super.onResume()
        if (::store.isInitialized) {
            lifecycleScope.launch { refreshFavorite(); if (detail != null) refreshProgress() }
            fetch()
            refreshTimer?.cancel()
            refreshTimer = lifecycleScope.launch { while (true) { delay(60_000); fetch() } }
        }
    }
    override fun onPause() { refreshTimer?.cancel(); loading?.cancel(); volumeLoader?.flush(); volumeLoader?.cancel(); focusVersion++; targetIndex = null; if (::navigation.isInitialized) { navigation.clear(); rows.refresh(grid); grid.stopScroll() }; super.onPause() }
    override fun onDestroy() { volumeLoader?.cancel(); if (::cover.isInitialized) cover.removeCallbacks(coverTask); super.onDestroy() }
}

internal class NovelChapterRows(
    private val ui: NovelUi, private val open: (NovelChapter) -> Unit, private val focused: (Int) -> Unit,
    private val key: (Int, Int) -> Boolean, private val suppress: () -> Boolean,
) : RecyclerView.Adapter<NovelChapterRows.Holder>() {
    private var lastDirection = KeyEvent.KEYCODE_UNKNOWN
    var items: List<NovelChapter> = emptyList(); private set
    inner class Holder(val row: LinearLayout, val buttons: List<TextView>) : RecyclerView.ViewHolder(row)
    fun submit(value: List<NovelChapter>) {
        if (items == value) return
        val previous = items
        val changes = DiffUtil.calculateDiff(object : DiffUtil.Callback() {
            override fun getOldListSize() = (previous.size + 3) / 4
            override fun getNewListSize() = (value.size + 3) / 4
            override fun areItemsTheSame(oldItemPosition: Int, newItemPosition: Int) = oldItemPosition == newItemPosition
            override fun areContentsTheSame(oldItemPosition: Int, newItemPosition: Int) =
                (0..3).all { previous.getOrNull(oldItemPosition * 4 + it) == value.getOrNull(newItemPosition * 4 + it) }
        }, false)
        lastDirection = KeyEvent.KEYCODE_UNKNOWN; items = value; changes.dispatchUpdatesTo(this)
    }
    override fun getItemCount() = (items.size + 3) / 4
    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val row = LinearLayout(ui.context).apply { orientation = LinearLayout.HORIZONTAL; layoutParams = RecyclerView.LayoutParams(-1, ui.pt(83)); setPadding(0, ui.pt(5), 0, ui.pt(11)) }
        val buttons = (0..3).map { col -> ui.button("") {}.apply {
            gravity = Gravity.CENTER_VERTICAL; setTextSize(android.util.TypedValue.COMPLEX_UNIT_PT, 18f); setPadding(ui.pt(20), 0, ui.pt(12), 0)
            row.addView(this, LinearLayout.LayoutParams(0, -1, 1f).apply { marginEnd = ui.pt(if (col == 3) 0 else 16) })
        } }
        val holder = Holder(row, buttons)
        buttons.forEachIndexed { col, button ->
            fun index() = holder.bindingAdapterPosition.takeUnless { it == RecyclerView.NO_POSITION }?.let { it * 4 + col }
            button.setOnFocusChangeListener { _, hasFocus -> index()?.let { if (hasFocus) focused(it); style(button, items.getOrNull(it), it) } }
            button.setOnClickListener { index()?.let(items::getOrNull)?.let(open) }
            button.setOnKeyListener { _, code, event ->
                event.action == KeyEvent.ACTION_DOWN && index()?.let { current ->
                    lastDirection = code
                    val handled = key(current, code)
                    if (button.hasFocus()) style(button, items.getOrNull(current), current)
                    handled
                } == true
            }
        }; return holder
    }
    private fun style(button: TextView, chapter: NovelChapter?, index: Int) {
        val focus = button.hasFocus() && (!suppress() || GridBoundaryPolicy.blocked(index, items.size, 4, lastDirection))
        if (button.tag != focus) { button.tag = focus; button.background = ui.shape(0xFF1E2530.toInt(), 10, Color.WHITE.takeIf { focus }) }
        val color = if (chapter?.restricted == true) 0xFFB7AA98.toInt() else if (focus) Color.WHITE else 0xFFBDC7D7.toInt()
        if (button.currentTextColor != color) button.setTextColor(color)
    }
    override fun onBindViewHolder(holder: Holder, position: Int) {
        if (BuildConfig.DEBUG) android.util.Log.d("ACGTVNovel", "chapter_row_bind row=$position")
        holder.buttons.forEachIndexed { col, button ->
            val chapter = items.getOrNull(position * 4 + col)
            val visibility = if (chapter == null) View.INVISIBLE else View.VISIBLE
            if (button.visibility != visibility) button.visibility = visibility
            val text = chapter?.let { (if (it.restricted) "🔒  " else "") + it.title }.orEmpty()
            if (!TextUtils.equals(button.text, text)) button.text = text
            style(button, chapter, position * 4 + col)
        }
    }
    fun focus(list: RecyclerView, index: Int) = (list.findViewHolderForAdapterPosition(index / 4) as? Holder)?.buttons?.getOrNull(index % 4)?.requestFocus() == true
    fun focusedIndex(list: RecyclerView): Int? {
        val focused = list.findFocus() ?: return null
        val holder = list.findContainingViewHolder(focused) as? Holder ?: return null
        val column = holder.buttons.indexOfFirst { it.hasFocus() }
        return (holder.bindingAdapterPosition * 4 + column).takeIf { column >= 0 && holder.bindingAdapterPosition >= 0 }
    }
    fun refresh(list: RecyclerView) { for (i in 0 until list.childCount) (list.getChildViewHolder(list.getChildAt(i)) as? Holder)?.takeIf { it.bindingAdapterPosition >= 0 }?.let { holder -> holder.buttons.forEachIndexed { col, button -> val index = holder.bindingAdapterPosition * 4 + col; style(button, items.getOrNull(index), index) } } }
}
