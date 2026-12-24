package com.earthpanda.acgtv

import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentContainerView
import androidx.lifecycle.Lifecycle
import kotlin.math.roundToInt

open class ComicSourceFragment : Fragment(), TvPage {
    protected open val source = Source.DOGE
    private var recent = false
    private var displayedRecent: Boolean? = null
    private var pageActive = true
    private var catalogHost: FragmentContainerView? = null
    private var tabLoader: DeferredTabLoader<Boolean>? = null
    private var hotTab: TextView? = null
    private var recentTab: TextView? = null
    private val currentCatalog get() = displayedRecent?.let { childFragmentManager.findFragmentByTag(catalogTag(it)) as? ComicCatalogFragment }
    private fun catalogTag(value: Boolean) = "catalog:$value"
    private fun pt(value: Number) = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_PT, value.toFloat(), resources.displayMetrics
    ).roundToInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        recent = savedInstanceState?.getBoolean("recent") ?: false
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean("recent", recent)
        super.onSaveInstanceState(outState)
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        val column = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFF08090C.toInt())
        }
        val header = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pt(48), pt(38), pt(32), 0)
        }
        header.addView(TextView(requireContext()).apply {
            text = "漫画"; setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_PT, 38f)
            typeface = Typeface.DEFAULT_BOLD; gravity = Gravity.CENTER_VERTICAL
        }, LinearLayout.LayoutParams(-1, pt(62)))
        val tabs = LinearLayout(requireContext()).apply { gravity = Gravity.CENTER_VERTICAL }
        hotTab = tab("热门", false)
        recentTab = tab(if (source == Source.KUAIKAN) "最近上架" else "最近更新", true)
        tabs.addView(hotTab); tabs.addView(recentTab)
        header.addView(tabs, LinearLayout.LayoutParams(-1, pt(70)))
        column.addView(header, LinearLayout.LayoutParams(-1, -2))
        column.addView(FragmentContainerView(requireContext()).apply {
            id = R.id.catalog_content
            setBackgroundColor(0xFF08090C.toInt())
            catalogHost = this
        }, LinearLayout.LayoutParams(-1, 0, 1f))
        return column
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        tabLoader = DeferredTabLoader({ task, delay -> view.postDelayed(task, delay); Unit },
            { view.removeCallbacks(it); Unit }, ::showCatalog)
        showCatalog(recent)
    }

    override fun onResume() {
        super.onResume()
        if (pageActive && (displayedRecent != recent || catalogHost?.visibility != View.VISIBLE)) selectCatalog(recent)
    }

    override fun onPause() {
        tabLoader?.cancel()
        super.onPause()
    }

    private fun selectCatalog(isRecent: Boolean, immediate: Boolean = false) {
        if (recent == isRecent && displayedRecent == isRecent && tabLoader?.isPending == false && catalogHost?.visibility == View.VISIBLE) return
        recent = isRecent
        updateTabs()
        currentCatalog?.setPageActive(false)
        catalogHost?.visibility = View.INVISIBLE
        tabLoader?.select(isRecent)
        if (immediate) tabLoader?.flush()
    }

    private fun tab(value: String, isRecent: Boolean) = TextView(requireContext()).apply {
        text = value; setTextSize(TypedValue.COMPLEX_UNIT_PT, 22f)
        gravity = Gravity.CENTER; setSingleLine(true)
        isFocusable = true; isClickable = true; defaultFocusHighlightEnabled = false
        setPadding(pt(20), 0, pt(20), 0)
        layoutParams = LinearLayout.LayoutParams(-2, pt(50)).apply { marginEnd = pt(14) }
        setOnFocusChangeListener { _, focused ->
            if (focused && recent != isRecent) selectCatalog(isRecent)
            updateTabs()
        }
        setOnClickListener { selectCatalog(isRecent, immediate = true) }
        setOnKeyListener { _, code, event ->
            if (event.action != KeyEvent.ACTION_DOWN) false
            else when {
                code == KeyEvent.KEYCODE_DPAD_LEFT && !isRecent -> {
                    (activity as? MainActivity)?.focusSidebar(); true
                }
                code == KeyEvent.KEYCODE_DPAD_DOWN || (code == KeyEvent.KEYCODE_DPAD_RIGHT && isRecent) -> {
                    focusContent(); true
                }
                else -> false
            }
        }
    }

    private fun showCatalog(isRecent: Boolean) {
        if (childFragmentManager.isStateSaved) return
        recent = isRecent
        val tag = catalogTag(isRecent)
        val target = childFragmentManager.findFragmentByTag(tag) ?: ComicCatalogFragment().apply {
            arguments = Bundle().apply { putString("source", source.name); putBoolean("recent", isRecent) }
        }
        val transaction = childFragmentManager.beginTransaction().setReorderingAllowed(true)
        for (fragment in childFragmentManager.fragments) if (fragment !== target) {
            transaction.hide(fragment).setMaxLifecycle(fragment, Lifecycle.State.STARTED)
        }
        if (target.isDetached) transaction.attach(target)
        else if (!target.isAdded) transaction.add(R.id.catalog_content, target, tag)
        transaction.show(target).setMaxLifecycle(target, Lifecycle.State.RESUMED)
            .setPrimaryNavigationFragment(target).commitNow()
        displayedRecent = isRecent
        (target as? TvPage)?.setPageActive(pageActive)
        catalogHost?.visibility = View.VISIBLE
        updateTabs()
        if (BuildConfig.DEBUG) android.util.Log.d("ACGTVPerf", "catalog_selected source=$source recent=$recent")
    }

    private fun updateTabs() {
        for ((tab, selected) in listOf(hotTab to !recent, recentTab to recent)) {
            tab ?: continue
            tab.isSelected = selected
            tab.setTextColor(TvFocusStyle.textColor(tab.hasFocus(), selected))
            tab.background = TvFocusStyle.background(::pt, tab.hasFocus(), selected)
        }
    }

    fun focusSelectedTab() { (if (recent) recentTab else hotTab)?.requestFocus() }

    fun releaseHiddenViews() {
        if (childFragmentManager.isStateSaved) return
        val transaction = childFragmentManager.beginTransaction().setReorderingAllowed(true)
        for (fragment in childFragmentManager.fragments) {
            if (fragment !== currentCatalog && !fragment.isDetached) transaction.detach(fragment)
        }
        transaction.commitNow()
    }
    override fun setPageActive(active: Boolean) {
        pageActive = active
        if (!active) tabLoader?.cancel()
        for (fragment in childFragmentManager.fragments) {
            (fragment as? TvPage)?.setPageActive(active && fragment === currentCatalog && displayedRecent == recent)
        }
        if (active && view != null && (displayedRecent != recent || catalogHost?.visibility != View.VISIBLE)) selectCatalog(recent)
    }

    override fun focusContent() {
        tabLoader?.flush()
        currentCatalog?.focusContent()
    }
    override fun handleKeyEvent(event: KeyEvent) = tabLoader?.isPending != true && currentCatalog?.handleKeyEvent(event) == true
    override fun handleBack() = currentCatalog?.handleBack() == true

    override fun onDestroyView() {
        tabLoader?.cancel()
        tabLoader = null; catalogHost = null; displayedRecent = null
        hotTab = null; recentTab = null
        super.onDestroyView()
    }
}

class DogeComicsFragment : ComicSourceFragment()
class KuaikanComicsFragment : ComicSourceFragment() { override val source = Source.KUAIKAN }

class ComicCatalogFragment : ContentFragment() {
    override val pageSource get() = Source.valueOf(requireArguments().getString("source")!!)
    override val recentCatalog get() = requireArguments().getBoolean("recent")
}

class SearchFragment : ContentFragment() { override val pageSection = MainSection.SEARCH }
class NovelsFragment : ContentFragment() { override val pageSection = MainSection.NOVELS }
class MineFragment : ContentFragment() { override val pageSection = MainSection.MINE }
class SettingsFragment : ContentFragment() { override val pageSection = MainSection.SETTINGS }
class ComicDetailFragment : ContentFragment() { override val detailHost = true }
