package com.earthpanda.acgtv

import android.app.AlertDialog
import android.graphics.Typeface
import android.os.Bundle
import android.os.SystemClock
import android.text.TextPaint
import android.view.GestureDetector
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.lifecycle.lifecycleScope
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
    private lateinit var previous: TextView
    private lateinit var next: TextView
    private lateinit var settings: TextView
    private lateinit var clock: TextView
    private lateinit var spinner: LoadingIndicator
    private val repository = NovelRepository()
    private var detail: NovelDetail? = null
    private var chapter: NovelChapter? = null
    private var requested: NovelChapter? = null
    private var body: NovelContent? = null
    private var pages: List<NovelLeaf> = emptyList()
    private var pageIndex = 0
    private var job: Job? = null
    private var layoutJob: Job? = null
    private var prefetch: Job? = null
    private var generation = 0
    private var lastTurn = 0L
    private var dialog: AlertDialog? = null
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
                if (savedInstanceState == null) pendingOffset = store.progress(book)?.takeIf { it.first == intent.getStringExtra("chapter") }?.second ?: 0
                detail = repository.detail(book)
                val initial = detail!!.chapters.firstOrNull { it.url == url } ?: detail!!.chapters.first()
                job = null; load(initial, pendingOffset)
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { spinner.visibility = View.GONE; status.visibility = View.VISIBLE; status.text = "${e.message ?: "加载失败"} · 按确定返回目录"; status.setOnClickListener { finish() } }
        }
    }
    private fun build() {
        root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val header = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(pt(90), 0, pt(90), 0) }
        header.addView(ui.button("‹") { finish() }, LinearLayout.LayoutParams(pt(52), pt(46)))
        header.addView(ui.label(book.title, 17f, ui.muted).apply { setSingleLine(); ellipsize = android.text.TextUtils.TruncateAt.END },
            LinearLayout.LayoutParams(0, -1, 1f).apply { marginStart = pt(20) })
        clock = ui.label("", 17f, ui.muted); header.addView(clock, LinearLayout.LayoutParams(pt(105), -1))
        spinner = LoadingIndicator(this, ::pt, compact = true); header.addView(spinner, LinearLayout.LayoutParams(pt(40), pt(40)))
        settings = ui.button("阅读设置") { showSettings() }; header.addView(settings)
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
        val footer = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(pt(90), 0, pt(90), 0) }
        previous = ui.button("‹  上一页") { turn(-1) }; footer.addView(previous)
        progress = ui.label("", 15f, ui.muted).apply { gravity = Gravity.CENTER }; footer.addView(progress, LinearLayout.LayoutParams(0, -1, 1f))
        next = ui.button("下一页  ›") { turn(1) }; footer.addView(next)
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
        requested = value; pendingOffset = offset
        spinner.visibility = View.VISIBLE; status.visibility = View.GONE; status.isFocusable = false
        if (body == null) { columns.visibility = View.INVISIBLE; image.visibility = View.GONE }
        job = lifecycleScope.launch {
            try {
                val result = repository.content(book, value)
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
                spinner.visibility = View.GONE; status.visibility = View.VISIBLE; status.text = "${e.message ?: "加载失败"} · 按确定重试"; status.isFocusable = true; status.setOnClickListener { load(value, offset) }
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
        if (pageIndex >= pages.size - 2 && prefetch?.isActive != true) {
            chapters.getOrNull(index+1)?.takeUnless { it.restricted }?.let { upcoming ->
                prefetch = lifecycleScope.launch { try { repository.content(book, upcoming) } catch (e: CancellationException) { throw e } catch (_: Exception) {} }
            }
        }
    }
    private fun turn(delta: Int) {
        if (job?.isActive == true || layoutJob?.isActive == true) return
        if (pageIndex + delta in pages.indices) { pageIndex += delta; showPage(); return }
        val chapters = detail?.chapters.orEmpty(); val index = chapters.indexOfFirst { it.url == chapter?.url }
        val next = chapters.getOrNull(index + delta)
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
        val panel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(pt(28), pt(18), pt(28), pt(16)) }
        fun group(labels: List<String>, choose: (Int) -> Unit) {
            val row = LinearLayout(this)
            labels.forEachIndexed { index, label -> row.addView(ui.button(label) { choose(index) }, LinearLayout.LayoutParams(0, pt(56), 1f).apply { marginEnd = pt(12) }) }
            panel.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = pt(18) })
        }
        group(listOf("夜色", "暖纸", "纯黑")) { store.theme = listOf("dark", "paper", "ink")[it]; applyTheme() }
        val size = ui.label("字号 ${store.font} pt", 21f); panel.addView(size, LinearLayout.LayoutParams(-1, pt(44)))
        group(listOf("A−", "A＋")) { val offset = anchor(); store.font += if (it == 0) -2 else 2; size.text = "字号 ${store.font} pt"; paginate(offset) }
        group(listOf("紧凑", "舒适", "宽松")) { val offset = anchor(); store.leading = listOf(1.65f, 1.95f, 2.2f)[it]; paginate(offset) }
        group(listOf("上一章", "章节目录", "下一章")) { choice ->
            if (choice == 1) { dialog?.dismiss(); chooseChapter() }
            else { val chapters = detail?.chapters.orEmpty(); val index = chapters.indexOfFirst { it.url == chapter?.url }; chapters.getOrNull(index + if (choice == 0) -1 else 1)?.let { dialog?.dismiss(); load(it) } }
        }
        dialog = AlertDialog.Builder(this).setTitle("阅读设置").setView(panel).setPositiveButton("继续阅读") { _, _ -> content.requestFocus() }.create()
        dialog?.setOnDismissListener { content.requestFocus() }; dialog?.show(); dialog?.window?.setLayout(pt(760), -2)
    }
    private fun chooseChapter() {
        val value = detail ?: return
        dialog = AlertDialog.Builder(this).setTitle("选择分卷").setItems(value.volumes.map { it.title }.toTypedArray()) { _, which ->
            val volume = value.volumes[which]
            dialog = AlertDialog.Builder(this).setTitle(volume.title).setItems(volume.chapters.map { (if (it.restricted) "需权限 · " else "") + it.title }.toTypedArray()) { _, index -> load(volume.chapters[index]) }.setNegativeButton("返回", null).show()
        }.setNegativeButton("返回", null).show()
    }
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (::content.isInitialized && dialog?.isShowing != true && content.hasFocus() && event.action == KeyEvent.ACTION_DOWN) {
            when (event.keyCode) {
                KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_PAGE_UP, KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_PAGE_DOWN -> {
                    if (event.repeatCount == 0 || SystemClock.uptimeMillis() - lastTurn > 180) { lastTurn = SystemClock.uptimeMillis(); turn(if (event.keyCode in listOf(KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_PAGE_UP)) -1 else 1) }; return true
                }
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_MENU -> { if (status.visibility == View.VISIBLE && status.isFocusable) status.performClick() else showSettings(); return true }
                KeyEvent.KEYCODE_DPAD_UP -> { settings.requestFocus(); return true }
                KeyEvent.KEYCODE_DPAD_DOWN -> { next.requestFocus(); return true }
            }
        }
        return super.dispatchKeyEvent(event)
    }
    override fun onSaveInstanceState(outState: Bundle) { outState.putInt("offset", anchor()); outState.putString("chapter", chapter?.url ?: requested?.url); super.onSaveInstanceState(outState) }
    override fun onPause() { if (!suppressInitialSave) chapter?.let { store.saveProgress(book, it, anchor()) }; prefetch?.cancel(); super.onPause() }
    override fun onDestroy() { dialog?.dismiss(); if (::image.isInitialized) Glide.with(applicationContext).clear(image); super.onDestroy() }
}
