package com.earthpanda.acgtv

import android.app.Activity
import android.content.Intent
import android.os.Bundle

/** Resolves opaque content actions locally and immediately opens an existing destination. */
class HomeActionActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        try {
            val action = intent.getStringExtra("com.gentv.tv.home.ACTION_ID").orEmpty()
            if (action.startsWith("book:") || action.startsWith("resume:")) {
                val resume = action.startsWith("resume:")
                val store = HomeFeedStore.get(this)
                val work = store.find(action.substringAfter(':')) ?: return
                if (ContentBlocklist.blocks(work.title)) return
                val destination = if (work.media == "novel") {
                    if (resume) Intent(this, NovelReaderActivity::class.java).putNovel(work.novel())
                        .putExtra("resume-home", true)
                        .apply { store.edition()?.takeIf { it.resumeKey == work.key }?.chapter?.let { putExtra("chapter", it) } }
                    else Intent(this, NovelDetailActivity::class.java).putNovel(work.novel())
                } else work.comic().detailIntent(this).putExtra("resume-home", resume)
                startActivity(destination)
            } else {
                val page = when (action) {
                    "search" -> "SEARCH"
                    "shelf" -> "MINE"
                    "novel" -> "LINOVEL"
                    "comic" -> getSharedPreferences("home-content", MODE_PRIVATE).getString("comicSource", "DOGE")
                        .let { if (it == "KUAIKAN") "KUAIKAN" else "DOGE" }
                    else -> return
                }
                startActivity(Intent(this, MainActivity::class.java).putExtra("homePage", page)
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
            }
        } finally { finish() }
    }
}
