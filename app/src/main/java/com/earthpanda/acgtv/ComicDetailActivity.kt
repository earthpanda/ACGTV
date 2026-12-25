package com.earthpanda.acgtv

import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.OnBackPressedCallback
import androidx.fragment.app.FragmentContainerView
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class ComicDetailActivity : TvActivity() {
    private val detailPage get() = supportFragmentManager.findFragmentByTag("detail") as? TvPage

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(FragmentContainerView(this).apply { id = R.id.detail_content })
        if (savedInstanceState == null) supportFragmentManager.beginTransaction()
            .add(R.id.detail_content, ComicDetailFragment().apply { arguments = intent.extras }, "detail")
            .commitNow()
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (detailPage?.handleBack() != true) finish()
            }
        })
    }

    override fun onPause() {
        super.onPause()
        lifecycleScope.launch(Dispatchers.IO) { HomeFeedStore.get(applicationContext).warm(historyChanged = true) }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean =
        detailPage?.handleKeyEvent(event) == true || super.dispatchKeyEvent(event)
}
