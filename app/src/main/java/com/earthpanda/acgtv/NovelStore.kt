package com.earthpanda.acgtv

import android.content.Context
import android.content.Intent
import org.json.JSONArray
import org.json.JSONObject

internal fun NovelBook.json() = JSONObject().put("id", id).put("title", title).put("author", author)
    .put("cover", cover).put("source", source.name).put("tags", JSONArray(tags)).put("intro", intro)
internal fun novelBook(json: JSONObject) = NovelBook(json.getString("id"), json.getString("title"), json.optString("author"),
    json.optString("cover"), NovelSource.valueOf(json.getString("source")),
    json.optJSONArray("tags")?.let { array -> (0 until array.length()).map { array.getString(it) } }.orEmpty(), json.optString("intro"))
internal fun Intent.putNovel(book: NovelBook): Intent = putExtra("novel", book.json().toString())
internal fun Intent.novel(): NovelBook? = runCatching { novelBook(JSONObject(getStringExtra("novel") ?: return null)) }
    .getOrNull()?.takeIf { it.source.enabled && it.id.all(Char::isDigit) && it.id.isNotEmpty() && it.title.isNotBlank() && !ContentBlocklist.blocks(it.title) }

internal class NovelStore(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences("novels", Context.MODE_PRIVATE)
    private val database = ReadingDatabase.get(context)
    private suspend fun books(favorites: Boolean) = database.list("novel", favorites).mapNotNull { item -> runCatching {
        val tags = JSONArray(item.tags)
        NovelBook(item.id, item.title, item.author, item.cover, NovelSource.valueOf(item.source),
            (0 until tags.length()).map { tags.getString(it) }, item.intro)
    }.getOrNull()?.takeIf { it.source.enabled } }
    suspend fun favorites() = books(true)
    suspend fun history() = books(false)
    suspend fun isFavorite(book: NovelBook) = database.isFavorite(book.readingBook())
    suspend fun toggle(book: NovelBook) = database.toggle(book.readingBook())
    suspend fun progress(book: NovelBook) = database.progress("novel", book.source.name, book.id)
    suspend fun directory(book: NovelBook) = database.directory(book.readingBook())
    fun saveDirectory(book: NovelBook, chapter: NovelChapter, reversed: Boolean) = database.saveDirectory(book.readingBook(), chapter.url, reversed)
    fun saveProgress(book: NovelBook, chapter: NovelChapter, offset: Int) = database.saveProgress(book.readingBook(), chapter.url, offset)
    var font: Int
        get() = preferences.getInt("font", 30).coerceIn(24, 36)
        set(value) { preferences.edit().putInt("font", value.coerceIn(24, 36)).apply() }
    var leading: Float
        get() = preferences.getFloat("leading", 1.95f).coerceIn(1.6f, 2.2f)
        set(value) { preferences.edit().putFloat("leading", value).apply() }
    var theme: String
        get() = preferences.getString("theme", "dark").orEmpty()
        set(value) { preferences.edit().putString("theme", value).apply() }
}
