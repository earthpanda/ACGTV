package com.earthpanda.acgtv

internal object NovelPagingPolicy {
    fun nearEnd(bookCount: Int, lastVisiblePosterRow: Int, focusedBook: Int? = null): Boolean {
        if (bookCount <= 0) return false
        val rows = (bookCount + COMIC_COLUMNS - 1) / COMIC_COLUMNS
        val threshold = (rows - 2).coerceAtLeast(0)
        return lastVisiblePosterRow >= threshold || focusedBook?.let { it in 0 until bookCount && it / COMIC_COLUMNS >= threshold } == true
    }
}
