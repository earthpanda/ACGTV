package com.earthpanda.acgtv

import android.content.Context
import android.content.Intent

internal fun Comic.detailIntent(context: Context) = Intent(context, ComicDetailActivity::class.java)
    .putExtra("source", source.name).putExtra("id", id).putExtra("title", title)
    .putExtra("cover", cover).putExtra("authors", authors)

internal class ComicStore(context: Context) {
    private val database = ReadingDatabase.get(context)
    private suspend fun books(favorites: Boolean) = database.list("comic", favorites).mapNotNull { item -> runCatching {
        Comic(item.id, item.title, item.cover, item.author, Source.valueOf(item.source))
    }.getOrNull() }
    suspend fun favorites() = books(true)
    suspend fun history() = books(false)
    suspend fun isFavorite(book: Comic) = database.isFavorite(book.readingBook())
    suspend fun toggle(book: Comic) = database.toggle(book.readingBook())
    fun record(book: Comic, chapter: Chapter, page: Int) = database.saveProgress(book.readingBook(), chapter.id, page)
    suspend fun chapter(book: Comic) = database.progress("comic", book.source.name, book.id)?.first
    suspend fun page(book: Comic, chapter: Chapter): Int = database.progress("comic", book.source.name, book.id)?.takeIf { it.first == chapter.id }?.second ?: 0
}
