package com.earthpanda.acgtv

import android.app.AlertDialog
import android.app.Dialog
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.Typeface
import android.os.Bundle
import android.os.SystemClock
import android.text.TextPaint
import android.view.GestureDetector
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.Window
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.lifecycle.lifecycleScope
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import com.bumptech.glide.Glide
import com.bumptech.glide.load.DataSource
import com.bumptech.glide.load.engine.GlideException
import com.bumptech.glide.request.RequestListener
import com.bumptech.glide.request.target.Target
import android.graphics.drawable.Drawable
import com.bumptech.glide.load.model.GlideUrl
import com.bumptech.glide.load.model.LazyHeaders
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class NovelReaderActivity : TvActivity() {
    private lateinit var ui: NovelUi
    private lateinit var store: NovelStore
    private lateinit var book: NovelBook
    private lateinit var root: LinearLayout
    private lateinit var content: FrameLayout
    private lateinit var columns: LinearLayout
    private lateinit var left: TextView
    private lateinit var right: TextView
    private lateinit var image: ImageView
    private lateinit var status: TextView
    private lateinit var heading: TextView
    private lateinit var kicker: TextView
    private lateinit var progress: TextView
    private lateinit var clock: TextView
    private lateinit var spinner: LoadingIndicator
    private val repository by lazy { NovelRepository(applicationContext) }
    private var detail: NovelDetail? = null
    private var chapter: NovelChapter? = null
    private var requested: NovelChapter? = null
    private var failedChapter: NovelChapter? = null
    private var body: NovelContent? = null
    private var pages: List<NovelLeaf> = emptyList()
    private var pageIndex = 0
    private var job: Job? = null
    private var layoutJob: Job? = null
    private var prefetch: Job? = null
    private val warming = LinkedHashMap<String, Deferred<NovelContent>>()
    private var prefetchFor: String? = null
    private var generation = 0
    private var lastTurn = 0L
    private var dialog: Dialog? = null
    private var pendingOffset = 0
    private var suppressInitialSave = true

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        book = intent.novel() ?: run { finish(); return }
        ui = NovelUi(this); store = NovelStore(this)
        pendingOffset = savedInstanceState?.getInt("offset") ?: 0
        build()
        val url = savedInstanceState?.getString("chapter") ?: intent.getStringExtra("chapter")
        status.visibility = View.GONE; spinner.visibility = View.VISIBLE
        job = lifecycleScope.launch {
            try {
                val saved = if (savedInstanceState == null) store.progress(book) else null
                val requestedUrl = if (savedInstanceState == null && intent.getBooleanExtra("resume-home", false)) saved?.first ?: url else url
                if (savedInstanceState == null) pendingOffset = saved?.takeIf { it.first == requestedUrl }?.second ?: 0
                detail = repository.detail(book)
                val initial = detail!!.chapters.firstOrNull { it.url == requestedUrl } ?: detail!!.chapters.first()
                job = null; load(initial, pendingOffset)
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { spinner.visibility = View.GONE; status.visibility = View.VISIBLE; status.text = "${e.message ?: "加载失败"} · 按确定返回目录"; status.setOnClickListener { finish() } }
        }
    }
    private fun build() {
        root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val header = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(pt(90), 0, pt(90), 0) }
        header.addView(ui.label(book.title, 17f, ui.muted).apply { setSingleLine(); ellipsize = android.text.TextUtils.TruncateAt.END },
            LinearLayout.LayoutParams(0, -1, 1f))
        clock = ui.label("", 17f, ui.muted); header.addView(clock, LinearLayout.LayoutParams(pt(105), -1))
        spinner = LoadingIndicator(this, ::pt, compact = true); header.addView(spinner, LinearLayout.LayoutParams(pt(40), pt(40)))
        root.addView(header, LinearLayout.LayoutParams(-1, pt(96)))
        val article = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(pt(165), pt(47), pt(165), pt(48)) }
        kicker = ui.label(book.source.label, 16f, ui.muted); article.addView(kicker, LinearLayout.LayoutParams(-1, pt(28)))
        heading = ui.label("", 34f).apply { setSingleLine(); ellipsize = android.text.TextUtils.TruncateAt.END }
        article.addView(heading, LinearLayout.LayoutParams(-1, pt(68)).apply { bottomMargin = pt(27) })
        content = FrameLayout(this).apply { isFocusable = true; isFocusableInTouchMode = true; disableDefaultFocusHighlight() }
        columns = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        fun textColumn() = ui.label("", store.font.toFloat()).apply {
            setSingleLine(false); ellipsize = null
            typeface = Typeface.SERIF; gravity = Gravity.TOP; includeFontPadding = false; letterSpacing = 0.035f
            setLineSpacing(0f, store.leading); isFocusable = false
        }
        left = textColumn(); right = textColumn()
        columns.addView(left, LinearLayout.LayoutParams(0, -1, 1f).apply { marginEnd = pt(56) })
        columns.addView(right, LinearLayout.LayoutParams(0, -1, 1f).apply { marginStart = pt(56) })
        content.addView(columns, FrameLayout.LayoutParams(-1, -1))
        image = ImageView(this).apply { scaleType = ImageView.ScaleType.FIT_CENTER; visibility = View.GONE }
        content.addView(image, FrameLayout.LayoutParams(-1, -1))
        status = ui.button("正在加载章节…") { requested?.let { load(it, pendingOffset) } }.apply { maxLines = 3; setSingleLine(false); gravity = Gravity.CENTER; setTextSize(android.util.TypedValue.COMPLEX_UNIT_PT, 19f) }
        content.addView(status, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
        article.addView(content, LinearLayout.LayoutParams(-1, 0, 1f)); root.addView(article, LinearLayout.LayoutParams(-1, 0, 1f))
        val footer = FrameLayout(this).apply { setPadding(pt(90), 0, pt(90), 0) }
        progress = ui.label("", 15f, ui.muted).apply { gravity = Gravity.CENTER }; footer.addView(progress, FrameLayout.LayoutParams(pt(600), -1, Gravity.CENTER))
        val controls = ui.label("上/左键：上一页\n下/右键：下一页 · MENU 设置", 15f, ui.muted).apply {
            setSingleLine(false); maxLines = 2; gravity = Gravity.END or Gravity.CENTER_VERTICAL; setLineSpacing(pt(5).toFloat(), 1f)
        }
        footer.addView(controls, FrameLayout.LayoutParams(pt(300), -1, Gravity.END))
        root.addView(footer, LinearLayout.LayoutParams(-1, pt(85))); setContentView(root); applyTheme()
        content.addOnLayoutChangeListener { _, l, t, r, b, oldL, oldT, oldR, oldB -> if (r-l != oldR-oldL || b-t != oldB-oldT) paginate(anchor()) }
        val gestures = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent) = true
            override fun onSingleTapUp(e: MotionEvent): Boolean { showSettings(); return true }
            override fun onFling(e1: MotionEvent?, e2: MotionEvent, velocityX: Float, velocityY: Float): Boolean {
                if (e1 == null || kotlin.math.abs(e2.x - e1.x) < pt(80)) return false
                turn(if (e2.x < e1.x) 1 else -1); return true
            }
        })
        content.setOnTouchListener { _, event -> gestures.onTouchEvent(event) }
        content.requestFocus()
    }
    private fun load(value: NovelChapter, offset: Int = 0) {
        if (job?.isActive == true && requested == value) return
        job?.cancel(); layoutJob?.cancel(); prefetch?.cancel(); val version = ++generation
        prefetchFor = null
        discardWarmExcept(setOf(value.url))
        requested = value; pendingOffset = offset
        failedChapter = null
        spinner.visibility = View.VISIBLE; status.visibility = View.GONE; status.isFocusable = false
        if (body == null) { columns.visibility = View.INVISIBLE; image.visibility = View.GONE }
        job = lifecycleScope.launch {
            try {
                val pending = warming[value.url]
                if (BuildConfig.DEBUG) android.util.Log.w("ACGTVNovel", "reader_content chapter_index=${detail?.chapters?.indexOf(value)} shared_prefetch=${pending != null} in_flight=${pending != null && !pending.isCompleted}")
                val result = if (pending == null) repository.content(book, value) else try {
                    pending.await()
                } catch (e: CancellationException) {
                    currentCoroutineContext().ensureActive()
                    if (warming[value.url] === pending) warming.remove(value.url)
                    repository.content(book, value)
                } catch (e: Exception) {
                    if (warming[value.url] === pending) warming.remove(value.url)
                    throw e
                }
                warming.remove(value.url)
                if (version != generation) return@launch
                if (result.restriction != null) {
                    spinner.visibility = View.GONE; status.visibility = View.VISIBLE
                    status.text = result.restriction; status.isFocusable = true
                    status.setOnClickListener { finish() }; return@launch
                }
                chapter = value; body = result; heading.text = value.title
                kicker.text = detail?.volumes?.firstOrNull { volume -> volume.chapters.any { it.url == value.url } }?.title ?: book.source.label
                paginate(offset)
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                if (version != generation) return@launch
                failedChapter = value
                if (BuildConfig.DEBUG) android.util.Log.w("ACGTVNovel", "reader_content_failed chapter_index=${detail?.chapters?.indexOf(value)} type=${e.javaClass.simpleName}")
                val message = if (e is java.io.InterruptedIOException) "章节请求超时" else e.message ?: "加载失败"
                spinner.visibility = View.GONE; status.visibility = View.VISIBLE; status.text = "$message · 按确定重试"; status.isFocusable = true; status.setOnClickListener { load(value, offset) }
            }
        }
    }
    private fun paginate(offset: Int) {
        val value = body ?: return
        val width = left.width; val height = minOf(content.height, pt(610))
        if (width <= 0 || height <= 0) return
        layoutJob?.cancel(); val version = generation
        left.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PT, store.font.toFloat()); right.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PT, store.font.toFloat())
        left.setLineSpacing(0f, store.leading); right.setLineSpacing(0f, store.leading)
        val paint = TextPaint(left.paint); val leading = store.leading
        layoutJob = lifecycleScope.launch {
            val started = SystemClock.elapsedRealtime()
            val leaves = withContext(Dispatchers.Default) { NovelPaginator.layout(value.blocks, paint, width, height, leading) }
            if (version != generation) return@launch
            pages = leaves; pageIndex = pages.indexOfLast { it.offset <= offset }.coerceAtLeast(0)
            spinner.visibility = View.GONE; status.visibility = View.GONE; suppressInitialSave = false; showPage()
            if (BuildConfig.DEBUG) android.util.Log.d("ACGTVNovel", "paginate_ms=${SystemClock.elapsedRealtime()-started} pages=${pages.size} blocks=${value.blocks.size} font=${store.font}")
        }
    }
    private fun showPage() {
        val value = pages.getOrNull(pageIndex) ?: return
        val current = chapter ?: return
        status.visibility = View.GONE
        Glide.with(applicationContext).clear(image)
        if (value.image != null) {
            columns.visibility = View.INVISIBLE; image.visibility = View.VISIBLE
            Glide.with(image).load(GlideUrl(value.image, LazyHeaders.Builder().addHeader("Referer", current.url).build()))
                .override(content.width.coerceAtLeast(1), content.height.coerceAtLeast(1)).fitCenter().dontAnimate().timeout(10000)
                .listener(object : RequestListener<Drawable> {
                    override fun onLoadFailed(e: GlideException?, model: Any?, target: Target<Drawable>, isFirstResource: Boolean): Boolean {
                        if (pages.getOrNull(pageIndex) == value) { status.text = "插图加载失败 · 按确定重试"; status.visibility = View.VISIBLE; status.isFocusable = true; status.setOnClickListener { showPage() } }
                        return false
                    }
                    override fun onResourceReady(resource: Drawable, model: Any, target: Target<Drawable>?, dataSource: DataSource, isFirstResource: Boolean): Boolean = false
                }).into(image)
        } else { columns.visibility = View.VISIBLE; image.visibility = View.GONE; left.text = value.left; right.text = value.right }
        val chapters = detail?.chapters.orEmpty(); val index = chapters.indexOfFirst { it.url == current.url }
        progress.text = "${pageIndex+1} / ${pages.size} 页  ·  第 ${index+1} / ${chapters.size} 章"
        clock.text = java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault()).format(java.util.Date())
        store.saveProgress(book, current, value.offset)
        prefetchNeighbors(current)
    }
    private fun discardWarmExcept(keep: Set<String>) {
        val unused = warming.keys.filterNot { it in keep }
        unused.forEach { warming.remove(it)?.cancel() }
    }
    private fun prefetchNeighbors(current: NovelChapter) {
        if (prefetchFor == current.url) return
        prefetchFor = current.url; prefetch?.cancel()
        val neighbors = NovelPrefetchPolicy.neighbors(detail?.chapters.orEmpty(), current)
        discardWarmExcept(neighbors.mapTo(mutableSetOf()) { it.url })
        prefetch = lifecycleScope.launch {
            delay(250)
            // Sequential work keeps decoding and parsing from competing with the first page.
            for (neighbor in neighbors) {
                if (BuildConfig.DEBUG) android.util.Log.w("ACGTVNovel", "reader_prefetch_start chapter_index=${detail?.chapters?.indexOf(neighbor)}")
                val pending = warming.getOrPut(neighbor.url) {
                    lifecycleScope.async(Dispatchers.IO) { repository.content(book, neighbor) }
                }
                try { pending.await(); if (BuildConfig.DEBUG) android.util.Log.w("ACGTVNovel", "reader_prefetch_ready chapter_index=${detail?.chapters?.indexOf(neighbor)}") }
                catch (e: CancellationException) { throw e }
                catch (e: Exception) {
                    if (BuildConfig.DEBUG) android.util.Log.w("ACGTVNovel", "reader_prefetch_failed chapter_index=${detail?.chapters?.indexOf(neighbor)} type=${e.javaClass.simpleName}")
                    if (warming[neighbor.url] === pending) warming.remove(neighbor.url)
                }
            }
        }
    }
    private fun turn(delta: Int) {
        if (job?.isActive == true || layoutJob?.isActive == true) return
        if (pageIndex + delta in pages.indices) { pageIndex += delta; showPage(); return }
        val chapters = detail?.chapters.orEmpty(); val index = chapters.indexOfFirst { it.url == chapter?.url }
        val next = chapters.getOrNull(index + delta)
        if (next != null && next == failedChapter) return
        if (next != null) load(next) else android.widget.Toast.makeText(this, if (delta < 0) "已经是第一章" else "已经是最后一章", android.widget.Toast.LENGTH_SHORT).show()
    }
    private fun anchor() = pages.getOrNull(pageIndex)?.offset ?: pendingOffset
    private fun applyTheme() {
        val palette = when (store.theme) {
            "paper" -> 0xFFE8E1D3.toInt() to 0xFF3B3831.toInt()
            "ink" -> 0xFF080A0D.toInt() to 0xFFB8BCC4.toInt()
            else -> 0xFF181B20.toInt() to 0xFFD9D7D2.toInt()
        }
        root.setBackgroundColor(palette.first); left.setTextColor(palette.second); right.setTextColor(palette.second); heading.setTextColor(palette.second)
    }
    private fun showSettings() {
        if (dialog?.isShowing == true) return
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(pt(40), pt(44), pt(40), pt(36))
            setBackgroundColor(0xFF1B202A.toInt())
        }
        panel.addView(ui.label("阅读设置", 34f).apply { typeface = Typeface.DEFAULT_BOLD }, LinearLayout.LayoutParams(-1, pt(60)))
        panel.addView(ui.label("调整到适合你的阅读方式", 18f, ui.muted), LinearLayout.LayoutParams(-1, pt(44)))
        var initialFocus: View? = null
        fun section(label: String) { panel.addView(ui.label(label, 20f, ui.muted), LinearLayout.LayoutParams(-1, pt(48)).apply { topMargin = pt(18) }) }
        fun group(labels: List<String>, selected: Int? = null, choose: (Int) -> Unit) {
            val row = LinearLayout(this)
            val buttons = labels.map { ui.button(it) {}.apply { setPadding(pt(10), 0, pt(10), 0) } }
            fun refresh(index: Int) { buttons.forEachIndexed { i, button -> button.isSelected = i == index; button.onFocusChangeListener?.onFocusChange(button, button.hasFocus()) } }
            buttons.forEachIndexed { index, button ->
                button.setOnClickListener { choose(index); if (selected != null) refresh(index) }
                button.setOnKeyListener { _, code, event ->
                    if (event.action == KeyEvent.ACTION_DOWN && code in listOf(KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT)) {
                        buttons[(index + if (code == KeyEvent.KEYCODE_DPAD_LEFT) -1 else 1).coerceIn(buttons.indices)].requestFocus(); true
                    } else false
                }
                row.addView(button, LinearLayout.LayoutParams(0, pt(62), 1f).apply { if (index < buttons.lastIndex) marginEnd = pt(12) })
            }
            if (selected != null) refresh(selected)
            if (initialFocus == null) initialFocus = buttons.getOrNull(selected ?: 0)
            panel.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = pt(12) })
        }
        section("阅读背景")
        group(listOf("夜色", "暖纸", "纯黑"), listOf("dark", "paper", "ink").indexOf(store.theme).coerceAtLeast(0)) { store.theme = listOf("dark", "paper", "ink")[it]; applyTheme() }
        val size = ui.label("字号 ${store.font} pt", 20f, ui.muted)
        panel.addView(size, LinearLayout.LayoutParams(-1, pt(48)).apply { topMargin = pt(18) })
        group(listOf("A−", "A＋")) { val offset = anchor(); store.font += if (it == 0) -2 else 2; size.text = "字号 ${store.font} pt"; paginate(offset) }
        section("行间距")
        group(listOf("紧凑", "舒适", "宽松"), listOf(1.65f, 1.95f, 2.2f).indexOfFirst { kotlin.math.abs(it - store.leading) < 0.05f }.coerceAtLeast(0)) { val offset = anchor(); store.leading = listOf(1.65f, 1.95f, 2.2f)[it]; paginate(offset) }
        section("章节导航")
        group(listOf("上一章", "章节目录", "下一章")) { choice ->
            if (choice == 1) { dialog?.dismiss(); chooseChapter() }
            else { val chapters = detail?.chapters.orEmpty(); val index = chapters.indexOfFirst { it.url == chapter?.url }; chapters.getOrNull(index + if (choice == 0) -1 else 1)?.let { dialog?.dismiss(); load(it) } }
        }
        panel.addView(View(this), LinearLayout.LayoutParams(-1, 0, 1f))
        panel.addView(ui.button("继续阅读", true) { dialog?.dismiss() }, LinearLayout.LayoutParams(-1, pt(62)))
        panel.addView(ui.label("MENU / 返回 · 收起设置", 17f, ui.muted).apply { gravity = Gravity.CENTER }, LinearLayout.LayoutParams(-1, pt(58)))
        val drawer = Dialog(this)
        drawer.requestWindowFeature(Window.FEATURE_NO_TITLE)
        drawer.setContentView(panel); drawer.setCanceledOnTouchOutside(true)
        drawer.setOnDismissListener { if (dialog === drawer) dialog = null; content.requestFocus() }
        drawer.setOnKeyListener { _, key, event ->
            if (key == KeyEvent.KEYCODE_MENU) { if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) drawer.dismiss(); true } else false
        }
        drawer.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT)); decorView.setPadding(0, 0, 0, 0)
            setGravity(Gravity.END); addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND); setDimAmount(0.12f)
            attributes = attributes.apply { windowAnimations = R.style.ReaderSettingsAnimation }
        }
        dialog = drawer; drawer.show(); drawer.window?.let { window ->
            window.setLayout(pt(600), -1)
            WindowCompat.getInsetsController(window, window.decorView).hide(WindowInsetsCompat.Type.systemBars())
        }
        initialFocus?.apply { isFocusableInTouchMode = true; requestFocus() }
    }
    private fun chooseChapter() {
        val value = detail ?: return
        dialog = AlertDialog.Builder(this).setTitle("选择分卷").setItems(value.volumes.map { it.title }.toTypedArray()) { _, which ->
            val volume = value.volumes[which]
            dialog = AlertDialog.Builder(this).setTitle(volume.title).setItems(volume.chapters.map { (if (it.restricted) "需权限 · " else "") + it.title }.toTypedArray()) { _, index -> load(volume.chapters[index]) }.setNegativeButton("返回", null).show()
        }.setNegativeButton("返回", null).show()
    }
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode == KeyEvent.KEYCODE_MENU) {
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0 && dialog?.isShowing != true) showSettings()
            return true
        }
        if (::content.isInitialized && dialog?.isShowing != true && content.hasFocus() && event.action == KeyEvent.ACTION_DOWN) {
            when (event.keyCode) {
                KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_PAGE_UP,
                KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_PAGE_DOWN -> {
                    if (event.repeatCount == 0) failedChapter = null
                    if (event.repeatCount == 0 || SystemClock.uptimeMillis() - lastTurn > 180) { lastTurn = SystemClock.uptimeMillis(); turn(if (event.keyCode in listOf(KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_PAGE_UP)) -1 else 1) }; return true
                }
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> { if (status.visibility == View.VISIBLE && status.isFocusable) status.performClick(); return true }
            }
        }
        return super.dispatchKeyEvent(event)
    }
    override fun onSaveInstanceState(outState: Bundle) { outState.putInt("offset", anchor()); outState.putString("chapter", chapter?.url ?: requested?.url); super.onSaveInstanceState(outState) }
    override fun onResume() { super.onResume(); if (body != null) chapter?.let(::prefetchNeighbors) }
    override fun onPause() {
        if (!suppressInitialSave) chapter?.let { store.saveProgress(book, it, anchor()) }
        lifecycleScope.launch(Dispatchers.IO) { HomeFeedStore.get(applicationContext).warm(historyChanged = true) }
        prefetch?.cancel(); prefetchFor = null
        discardWarmExcept(if (job?.isActive == true) setOfNotNull(requested?.url) else emptySet())
        super.onPause()
    }
    override fun onDestroy() { dialog?.dismiss(); if (::image.isInitialized) Glide.with(applicationContext).clear(image); super.onDestroy() }
}
