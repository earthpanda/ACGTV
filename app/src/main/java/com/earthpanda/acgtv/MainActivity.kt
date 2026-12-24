package com.earthpanda.acgtv

import android.graphics.Color
import android.graphics.Typeface
import android.content.ComponentCallbacks2
import android.os.Bundle
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.util.TypedValue
import androidx.activity.OnBackPressedCallback
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentContainerView
import androidx.lifecycle.Lifecycle

class MainActivity : TvActivity() {
    private enum class Page(val label: String, val icon: Int) {
        SEARCH("搜索", R.drawable.nav_search),
        KUAIKAN("快看漫画", R.drawable.nav_grid),
        DOGE("漫画狗", R.drawable.nav_layers),
        LINOVEL("轻之文库", R.drawable.nav_book),
        KANA("不可能的世界", R.drawable.nav_book),
        MINE("我的书架", R.drawable.nav_bookmark),
        SETTINGS("设置", R.drawable.nav_settings);

        fun create(): Fragment = when (this) {
            SEARCH -> SearchFragment()
            KUAIKAN -> KuaikanComicsFragment()
            DOGE -> DogeComicsFragment()
            LINOVEL -> LinovelNovelsFragment()
            KANA -> KanaNovelsFragment()
            MINE -> MineFragment()
            SETTINGS -> SettingsFragment()
        }
    }

    private val menu = mutableMapOf<Page, LinearLayout>()
    private val recentPages = ArrayDeque<Page>()
    private var selectedPage = Page.DOGE
    private var displayedPage: Page? = null
    private var searchSource = Source.DOGE
    private var shellReady = false
    private lateinit var contentHost: FragmentContainerView
    private val tabLoader by lazy {
        DeferredTabLoader<Page>({ task, delay -> contentHost.postDelayed(task, delay); Unit },
            { contentHost.removeCallbacks(it); Unit }, ::showPage)
    }
    private val currentPage get() = displayedPage?.let { supportFragmentManager.findFragmentByTag(it.name) as? TvPage }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        selectedPage = savedInstanceState?.getString("page")?.let { runCatching { Page.valueOf(it) }.getOrNull() } ?: Page.DOGE
        searchSource = savedInstanceState?.getString("searchSource")?.let { runCatching { Source.valueOf(it) }.getOrNull() } ?: Source.DOGE
        buildShell()
        showPage(selectedPage)
        shellReady = true
        menu[selectedPage]?.requestFocus()
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (tabLoader.isPending) {
                    tabLoader.cancel()
                    showPage(displayedPage ?: selectedPage)
                    focusSidebar()
                    return
                }
                if (currentPage?.handleBack() == true) return
                if (selectedPage !in listOf(Page.DOGE, Page.KUAIKAN, Page.LINOVEL, Page.KANA)) {
                    val target = if (searchSource == Source.KUAIKAN) Page.KUAIKAN else Page.DOGE
                    showPage(target)
                    focusSidebar()
                } else finish()
            }
        })
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("page", selectedPage.name)
        outState.putString("searchSource", searchSource.name)
        super.onSaveInstanceState(outState)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean =
        (!tabLoader.isPending && currentPage?.handleKeyEvent(event) == true) || super.dispatchKeyEvent(event)

    override fun onPostResume() {
        super.onPostResume()
        if (displayedPage != selectedPage || contentHost.visibility != View.VISIBLE) selectPage(selectedPage)
    }

    override fun onPause() {
        tabLoader.cancel()
        super.onPause()
    }

    override fun onDestroy() {
        tabLoader.cancel()
        super.onDestroy()
    }

    fun focusSidebar() { menu[selectedPage]?.requestFocus() }
    fun discover(novels: Boolean) {
        val page = if (novels) recentPages.lastOrNull { it == Page.LINOVEL || it == Page.KANA } ?: Page.LINOVEL
            else if (searchSource == Source.KUAIKAN) Page.KUAIKAN else Page.DOGE
        selectPage(page, immediate = true)
        currentPage?.focusContent()
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level < ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW || supportFragmentManager.isStateSaved) return
        val current = displayedPage?.let { supportFragmentManager.findFragmentByTag(it.name) }
        val transaction = supportFragmentManager.beginTransaction().setReorderingAllowed(true)
        for (fragment in supportFragmentManager.fragments) {
            if (fragment !== current && !fragment.isDetached) transaction.detach(fragment)
        }
        transaction.commitNow()
        (current as? ComicSourceFragment)?.releaseHiddenViews()
        recentPages.clear(); displayedPage?.let(recentPages::addLast)
    }

    private fun selectPage(page: Page, immediate: Boolean = false) {
        if (selectedPage == page && displayedPage == page && !tabLoader.isPending && contentHost.visibility == View.VISIBLE) return
        selectedPage = page
        updateMenu()
        currentPage?.setPageActive(false)
        contentHost.visibility = View.INVISIBLE
        contentHost.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
        tabLoader.select(page)
        if (immediate) tabLoader.flush()
    }

    private fun showPage(page: Page) {
        if (supportFragmentManager.isStateSaved) return
        val started = android.os.SystemClock.elapsedRealtime()
        tabLoader.cancel()
        if (displayedPage != page) currentPage?.setPageActive(false)
        if (page == Page.KUAIKAN) searchSource = Source.KUAIKAN
        if (page == Page.DOGE) searchSource = Source.DOGE
        val tag = page.name
        val target = supportFragmentManager.findFragmentByTag(tag) ?: page.create()
        selectedPage = page
        recentPages.remove(page)
        recentPages.addLast(page)
        while (recentPages.size > 2) recentPages.removeFirst()
        val transaction = supportFragmentManager.beginTransaction().setReorderingAllowed(true)
        for (fragment in supportFragmentManager.fragments) {
            if (fragment === target) continue
            val keepView = recentPages.any { it.name == fragment.tag }
            if (keepView && !fragment.isDetached) {
                transaction.hide(fragment).setMaxLifecycle(fragment, Lifecycle.State.STARTED)
            } else if (!fragment.isDetached) transaction.detach(fragment)
        }
        if (target.isDetached) transaction.attach(target)
        else if (!target.isAdded) transaction.add(R.id.main_content, target, tag)
        transaction.show(target).setMaxLifecycle(target, Lifecycle.State.RESUMED)
            .setPrimaryNavigationFragment(target).commitNow()
        displayedPage = page
        if (target is SearchFragment) target.setSearchSource(searchSource)
        (target as? TvPage)?.setPageActive(true)
        contentHost.descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
        contentHost.visibility = View.VISIBLE
        updateMenu()
        if (BuildConfig.DEBUG) android.util.Log.d("ACGTVPerf", "page_selected page=$selectedPage fragment=${target.javaClass.simpleName} switch_ms=${android.os.SystemClock.elapsedRealtime() - started}")
    }

    private fun buildShell() {
        val root = ConstraintLayout(this).apply { setBackgroundColor(0xFF08090C.toInt()) }
        val sidebar = LinearLayout(this).apply {
            id = View.generateViewId()
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFF181A1F.toInt())
            setPadding(pt(18), pt(36), pt(18), pt(24))
        }
        val brand = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        brand.addView(ImageView(this).apply {
            setImageResource(R.drawable.nav_book); setColorFilter(0xFF27324E.toInt())
            background = NovelUi(this@MainActivity).shape(0xFFC2D0FF.toInt(), 12)
            setPadding(pt(8), pt(8), pt(8), pt(8)); importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, LinearLayout.LayoutParams(pt(40), pt(40)))
        brand.addView(text("ACGTV", 30f).apply { typeface = Typeface.DEFAULT_BOLD }, LinearLayout.LayoutParams(0, -1, 1f).apply { marginStart = pt(12) })
        sidebar.addView(brand, LinearLayout.LayoutParams(-1, pt(60)))
        sidebar.addView(text("你的故事，从这里开始", 13f).apply { setTextColor(0xFF858D9F.toInt()) }, LinearLayout.LayoutParams(-1, pt(34)).apply { bottomMargin = pt(24) })
        for (page in Page.entries) {
            if (page == Page.MINE) sidebar.addView(View(this), LinearLayout.LayoutParams(1, 0, 1f))
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                setPadding(pt(14), 0, pt(8), 0)
                isFocusable = true; isClickable = true; disableDefaultFocusHighlight()
                contentDescription = page.label
            }
            row.addView(ImageView(this).apply {
                setImageResource(page.icon)
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, LinearLayout.LayoutParams(pt(28), pt(28)))
            row.addView(text(page.label, 20f), LinearLayout.LayoutParams(0, -1, 1f).apply { marginStart = pt(12) })
            row.addView(text("•", 18f).apply { gravity = Gravity.CENTER; importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }, LinearLayout.LayoutParams(pt(16), -1))
            row.setOnFocusChangeListener { _, focused ->
                if (focused && shellReady && selectedPage != page) selectPage(page)
                updateMenu()
            }
            row.setOnClickListener { selectPage(page, immediate = true) }
            row.setOnKeyListener { _, code, event ->
                if (event.action == KeyEvent.ACTION_DOWN && code == KeyEvent.KEYCODE_DPAD_RIGHT) {
                    selectPage(page, immediate = true)
                    currentPage?.focusContent(); true
                } else false
            }
            sidebar.addView(row, LinearLayout.LayoutParams(-1, pt(58)).apply { bottomMargin = pt(10) })
            menu[page] = row
        }
        sidebar.addView(text("•  让阅读慢下来", 13f).apply { setTextColor(0xFF94B7A9.toInt()); setPadding(pt(12), 0, 0, 0) }, LinearLayout.LayoutParams(-1, pt(26)))
        root.addView(sidebar, ConstraintLayout.LayoutParams(pt(250), 0).apply {
            startToStart = ConstraintLayout.LayoutParams.PARENT_ID
            topToTop = ConstraintLayout.LayoutParams.PARENT_ID; bottomToBottom = ConstraintLayout.LayoutParams.PARENT_ID
        })
        val divider = View(this).apply { id = View.generateViewId(); setBackgroundColor(0xFF30343B.toInt()) }
        root.addView(divider, ConstraintLayout.LayoutParams(pt(1).coerceAtLeast(1), 0).apply {
            startToEnd = sidebar.id
            topToTop = ConstraintLayout.LayoutParams.PARENT_ID; bottomToBottom = ConstraintLayout.LayoutParams.PARENT_ID
        })
        contentHost = FragmentContainerView(this).apply {
            id = R.id.main_content
            setBackgroundColor(0xFF08090C.toInt())
        }
        root.addView(contentHost, ConstraintLayout.LayoutParams(0, 0).apply {
            startToEnd = divider.id; endToEnd = ConstraintLayout.LayoutParams.PARENT_ID
            topToTop = ConstraintLayout.LayoutParams.PARENT_ID; bottomToBottom = ConstraintLayout.LayoutParams.PARENT_ID
        })
        setContentView(root)
    }

    private fun updateMenu() {
        for ((page, row) in menu) {
            val selected = page == selectedPage
            row.isSelected = selected
            row.background = TvFocusStyle.background(::pt, row.hasFocus(), selected)
            val color = TvFocusStyle.textColor(row.hasFocus(), selected)
            (row.getChildAt(0) as ImageView).setColorFilter(color)
            (row.getChildAt(1) as TextView).setTextColor(color)
            (row.getChildAt(2) as TextView).apply { visibility = if (selected) View.VISIBLE else View.INVISIBLE; setTextColor(0xFFC2D0FF.toInt()) }
        }
    }

    private fun text(value: String, size: Float) = TextView(this).apply {
        text = value; setTextColor(Color.WHITE); setTextSize(TypedValue.COMPLEX_UNIT_PT, size)
        gravity = Gravity.CENTER_VERTICAL; setSingleLine(true)
    }
}
