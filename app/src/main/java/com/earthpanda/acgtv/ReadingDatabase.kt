package com.earthpanda.acgtv

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.Executors

internal data class ReadingBook(val media: String, val source: String, val id: String, val title: String,
    val author: String, val cover: String, val tags: String = "[]", val intro: String = "") {
    val args get() = arrayOf(media, source, id)
}
internal fun NovelBook.readingBook() = ReadingBook("novel", source.name, id, title, author, cover, JSONArray(tags).toString(), intro)
internal fun Comic.readingBook() = ReadingBook("comic", source.name, id, title, authors, cover)

/** One background queue keeps reads ordered after previously queued position writes. */
internal class ReadingDatabase private constructor(private val app: Context) : SQLiteOpenHelper(app, "reading.db", null, 1) {
    companion object {
        @Volatile private var instance: ReadingDatabase? = null
        fun get(context: Context): ReadingDatabase = instance ?: synchronized(this) {
            instance ?: ReadingDatabase(context.applicationContext).also { instance = it }
        }
        private const val MATCH = "media=? AND source=? AND book_id=?"
    }
    private val dispatcher = Executors.newSingleThreadExecutor { task -> Thread(task, "reading-database").apply { isDaemon = true } }.asCoroutineDispatcher()
    private val writes = CoroutineScope(SupervisorJob() + dispatcher)

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("""CREATE TABLE books(media TEXT NOT NULL, source TEXT NOT NULL, book_id TEXT NOT NULL,
            title TEXT NOT NULL, author TEXT NOT NULL, cover TEXT NOT NULL, tags TEXT NOT NULL DEFAULT '[]',
            intro TEXT NOT NULL DEFAULT '', favorite_at INTEGER, read_at INTEGER, PRIMARY KEY(media,source,book_id))""")
        db.execSQL("""CREATE TABLE positions(media TEXT NOT NULL, source TEXT NOT NULL, book_id TEXT NOT NULL,
            chapter TEXT, offset INTEGER NOT NULL DEFAULT 0, directory_chapter TEXT,
            reversed INTEGER NOT NULL DEFAULT 0, PRIMARY KEY(media,source,book_id))""")
        db.execSQL("CREATE INDEX books_favorites ON books(media,favorite_at DESC)")
        db.execSQL("CREATE INDEX books_history ON books(media,read_at DESC)")
        migratePreferences(db)
    }
    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        error("A database migration is required from $oldVersion to $newVersion")
    }
    private fun putBook(db: SQLiteDatabase, book: ReadingBook) {
        val values = ContentValues().apply {
            put("media", book.media); put("source", book.source); put("book_id", book.id)
            put("title", book.title); put("author", book.author); put("cover", book.cover)
            put("tags", book.tags); put("intro", book.intro)
        }
        if (db.insertWithOnConflict("books", null, values, SQLiteDatabase.CONFLICT_IGNORE) == -1L)
            db.update("books", values, MATCH, book.args)
    }
    private fun putPosition(db: SQLiteDatabase, args: Array<String>, values: ContentValues) {
        db.insertWithOnConflict("positions", null, ContentValues().apply {
            put("media", args[0]); put("source", args[1]); put("book_id", args[2])
        }, SQLiteDatabase.CONFLICT_IGNORE)
        db.update("positions", values, MATCH, args)
    }
    private fun <T> transaction(db: SQLiteDatabase, action: () -> T): T {
        db.beginTransaction()
        try { return action().also { db.setTransactionSuccessful() } } finally { db.endTransaction() }
    }
    suspend fun list(media: String, favorites: Boolean): List<ReadingBook> = withContext(dispatcher) {
        val column = if (favorites) "favorite_at" else "read_at"
        readableDatabase.query("books", arrayOf("source", "book_id", "title", "author", "cover", "tags", "intro"),
            "media=? AND $column IS NOT NULL", arrayOf(media), null, null, "$column DESC", "300").use { cursor ->
            buildList { while (cursor.moveToNext()) add(ReadingBook(media, cursor.getString(0), cursor.getString(1), cursor.getString(2),
                cursor.getString(3), cursor.getString(4), cursor.getString(5), cursor.getString(6))) }
        }
    }
    suspend fun isFavorite(book: ReadingBook): Boolean = withContext(dispatcher) {
        readableDatabase.query("books", arrayOf("favorite_at"), MATCH, book.args, null, null, null).use { it.moveToFirst() && !it.isNull(0) }
    }
    suspend fun toggle(book: ReadingBook): Boolean = withContext(dispatcher) {
        val db = writableDatabase
        transaction(db) {
            putBook(db, book)
            val exists = db.query("books", arrayOf("favorite_at"), MATCH, book.args, null, null, null).use { it.moveToFirst() && !it.isNull(0) }
            db.update("books", ContentValues().apply { if (exists) putNull("favorite_at") else put("favorite_at", System.currentTimeMillis()) }, MATCH, book.args)
            !exists
        }
    }
    suspend fun progress(media: String, source: String, id: String): Pair<String, Int>? = withContext(dispatcher) {
        readableDatabase.query("positions", arrayOf("chapter", "offset"), MATCH, arrayOf(media, source, id), null, null, null).use {
            if (it.moveToFirst() && !it.isNull(0)) it.getString(0) to it.getInt(1) else null
        }
    }
    suspend fun directory(book: ReadingBook): Pair<String, Boolean>? = withContext(dispatcher) {
        readableDatabase.query("positions", arrayOf("directory_chapter", "reversed"), MATCH, book.args, null, null, null).use {
            if (it.moveToFirst() && !it.isNull(0)) it.getString(0) to (it.getInt(1) != 0) else null
        }
    }
    private fun enqueue(action: (SQLiteDatabase) -> Unit) {
        writes.launch {
            try { action(writableDatabase) } catch (failure: Exception) { Log.e("ACGTVReading", "Unable to save reading state", failure) }
        }
    }
    fun saveProgress(book: ReadingBook, chapter: String, offset: Int) = enqueue { db ->
        transaction(db) {
            putBook(db, book)
            db.update("books", ContentValues().apply { put("read_at", System.currentTimeMillis()) }, MATCH, book.args)
            putPosition(db, book.args, ContentValues().apply { put("chapter", chapter); put("offset", offset.coerceAtLeast(0)); put("directory_chapter", chapter) })
        }
    }
    fun saveDirectory(book: ReadingBook, chapter: String, reversed: Boolean) = enqueue { db ->
        putPosition(db, book.args, ContentValues().apply { put("directory_chapter", chapter); put("reversed", if (reversed) 1 else 0) })
    }
    private fun migratePreferences(db: SQLiteDatabase) {
        val now = System.currentTimeMillis()
        for ((media, name) in listOf("novel" to "novels", "comic" to "comic-library")) {
            val prefs = app.getSharedPreferences(name, Context.MODE_PRIVATE)
            for ((field, column) in listOf("favorites" to "favorite_at", "history" to "read_at")) {
                val array = runCatching { JSONArray(prefs.getString(field, "[]")) }.getOrElse { JSONArray() }
                for (index in 0 until array.length()) {
                    val item = array.optJSONObject(index) ?: continue
                    val id = item.optString("id"); val source = item.optString("source"); val title = item.optString("title")
                    if (id.isBlank() || source.isBlank() || title.isBlank()) continue
                    val book = ReadingBook(media, source, id, title, item.optString(if (media == "novel") "author" else "authors"),
                        item.optString("cover"), item.optJSONArray("tags")?.toString() ?: "[]", item.optString("intro"))
                    putBook(db, book)
                    db.update("books", ContentValues().apply { put(column, now - index) }, MATCH, book.args)
                }
            }
            for ((key, raw) in prefs.all) {
                if (!key.startsWith("progress:") || raw !is String) continue
                val identity = key.removePrefix("progress:"); val source = identity.substringBefore(':'); val id = identity.substringAfter(':', "")
                if (source.isBlank() || id.isBlank()) continue
                val item = runCatching { JSONObject(raw) }.getOrNull() ?: continue
                val chapter = item.optString("chapter").takeIf(String::isNotBlank) ?: continue
                putPosition(db, arrayOf(media, source, id), ContentValues().apply {
                    put("chapter", chapter); put("directory_chapter", chapter)
                    put("offset", item.optInt(if (media == "novel") "offset" else "page", 0).coerceAtLeast(0))
                })
            }
        }
    }
}
