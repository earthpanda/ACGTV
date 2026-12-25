package com.earthpanda.acgtv

import android.content.Context
import android.graphics.Bitmap
import android.os.SystemClock
import android.util.AtomicFile
import android.util.Log
import com.bumptech.glide.Glide
import com.bumptech.glide.load.model.GlideUrl
import com.bumptech.glide.load.model.LazyHeaders
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

internal data class HomeWork(val media: String, val source: String, val id: String, val title: String,
    val author: String, val cover: String, val tags: List<String> = emptyList()) {
    val key get() = "$media:$source:$id"
    val nodeId get() = "work-${homeHash(key).take(20)}"
    fun novel() = NovelBook(id, title, author, cover, NovelSource.valueOf(source), tags)
    fun comic() = Comic(id, title, cover, author, Source.valueOf(source))
    fun json() = JSONObject().put("media", media).put("source", source).put("id", id).put("title", title)
        .put("author", author).put("cover", cover).put("tags", JSONArray(tags))
    companion object {
        fun from(book: NovelBook) = HomeWork("novel", book.source.name, book.id, book.title, book.author, book.cover, book.tags)
        fun from(book: Comic) = HomeWork("comic", book.source.name, book.id, book.title, book.authors, book.cover)
        fun read(value: JSONObject): HomeWork? = runCatching {
            val work = HomeWork(value.getString("media"), value.getString("source"), value.getString("id"),
                value.getString("title"), value.optString("author"), value.optString("cover"),
                value.optJSONArray("tags")?.let { a -> (0 until a.length()).map { a.getString(it) } }.orEmpty())
            require(work.title.isNotBlank() && work.id.isNotBlank() && work.key.length <= 72)
            ContentBlocklist.requireAllowed(work.title)
            require(if (work.media == "novel") NovelSource.valueOf(work.source).enabled
                else work.media == "comic" && Source.valueOf(work.source) in listOf(Source.DOGE, Source.KUAIKAN))
            work
        }.getOrNull()
    }
}

internal fun homeHash(value: String): String {
    val bytes = MessageDigest.getInstance("SHA-256").digest(value.toByteArray())
    val hex = "0123456789abcdef"
    return buildString(bytes.size * 2) { bytes.forEach { byte -> val n = byte.toInt() and 255; append(hex[n ushr 4]); append(hex[n and 15]) } }
}
internal data class HomeEdition(val works: List<HomeWork>, val savedAt: Long, val resumeKey: String?, val chapter: String?,
    val resumeKeys: Set<String> = if (resumeKey == null) emptySet() else setOf(resumeKey)) {
    val presentationIdentity get() = works.joinToString("|") { it.json().toString() } + ":${resumeKeys.sorted()}"
    val identity get() = "$presentationIdentity:$chapter"
}

/** A prepared edition survives process death; network work never runs on a snapshot request's critical path. */
internal class HomeFeedStore private constructor(private val app: Context) {
    companion object {
        @Volatile private var instance: HomeFeedStore? = null
        fun get(context: Context) = instance ?: synchronized(this) {
            instance ?: HomeFeedStore(context.applicationContext).also { instance = it }
        }
    }
    private val directory = File(app.filesDir, "home-content").apply { mkdirs() }
    private val coverDirectory = File(directory, "covers").apply { mkdirs() }
    private val editionFile = AtomicFile(File(directory, "edition.json"))
    private val poolFile = AtomicFile(File(directory, "candidates.json"))
    private val prefs = app.getSharedPreferences("home-content", Context.MODE_PRIVATE)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val running = AtomicBoolean(false)
    private val historyPending = AtomicBoolean(false)
    private val images = Semaphore(2)
    private val http = OkHttpClient.Builder().connectTimeout(4, TimeUnit.SECONDS).readTimeout(5, TimeUnit.SECONDS)
        .callTimeout(7, TimeUnit.SECONDS).build()
    private val listeners = CopyOnWriteArraySet<() -> Unit>()
    private var loaded = false
    @Volatile private var published: HomeEdition? = null
    private fun read(file: AtomicFile): JSONObject? = runCatching {
        require(file.baseFile.length() <= 200_000)
        JSONObject(file.openRead().bufferedReader().use { it.readText() })
    }.getOrNull()
    private fun write(file: AtomicFile, value: JSONObject) {
        val output = file.startWrite()
        try { output.write(value.toString().toByteArray()); file.finishWrite(output) }
        catch (error: Exception) { file.failWrite(output); throw error }
    }
    private fun works(value: JSONArray?) = value?.let { a ->
        (0 until a.length()).mapNotNull { HomeWork.read(a.getJSONObject(it)) }
    }.orEmpty()
    @Synchronized fun edition(): HomeEdition? {
        if (!loaded) {
            loaded = true
            published = read(editionFile)?.let { value ->
                val resume = value.optString("resumeKey").ifBlank { null }
                val keys = value.optJSONArray("resumeKeys")?.let { a -> (0 until a.length()).map { a.getString(it) }.toSet() }
                    ?: listOfNotNull(resume).toSet()
                HomeEdition(works(value.optJSONArray("works")), value.optLong("savedAt"), resume,
                    value.optString("chapter").ifBlank { null }, keys)
            }?.takeIf { it.works.isNotEmpty() }
        }
        return published
    }
    fun listen(callback: () -> Unit) { listeners.add(callback) }
    fun unlisten(callback: () -> Unit) { listeners.remove(callback) }
    fun imageFile(work: HomeWork) = File(coverDirectory, homeHash(work.cover) + ".jpg")
    fun imageUri(work: HomeWork) = imageFile(work).takeIf { it.isFile && it.length() > 0 }?.let {
        "content://${app.packageName}.homecovers/${it.name.removeSuffix(".jpg")}/${it.lastModified()}.jpg"
    }.orEmpty()
    fun cover(name: String): File? = name.takeIf { it.matches(Regex("[a-f0-9]{64}\\.jpg")) }
        ?.let { File(coverDirectory, it) }?.takeIf { it.isFile }
    fun find(key: String): HomeWork? = edition()?.works?.firstOrNull { it.key == key }
        ?: works(read(poolFile)?.optJSONArray("works")).firstOrNull { it.key == key }

    fun warm(historyChanged: Boolean = false) {
        if (historyChanged) historyPending.set(true)
        if (!running.compareAndSet(false, true)) return
        historyPending.set(false)
        scope.launch {
            try { update() }
            catch (error: CancellationException) { throw error }
            catch (error: Exception) { if (BuildConfig.DEBUG) Log.w("ACGTVHome", "refresh_failed type=${error.javaClass.simpleName}") }
            finally {
                running.set(false)
                if (historyPending.getAndSet(false)) warm()
            }
        }
    }
    private suspend fun update() {
        val started = SystemClock.elapsedRealtime()
        val previous = edition()
        val cached = read(poolFile)
        var pool = (works(cached?.optJSONArray("works")) + previous?.works.orEmpty()).distinctBy { it.key }
        val active = cached?.optJSONArray("activeSources")?.let { a -> (0 until a.length()).map { a.getString(it) }.toSet() }.orEmpty()
        if (active.isNotEmpty()) pool = pool.filter { it.source in active }
        val recentBooks = withTimeoutOrNull(1000) {
            val database = ReadingDatabase.get(app)
            listOfNotNull(database.latest("novel"), database.latest("comic"))
        } ?: return
        val histories = recentBooks.mapNotNull { book ->
            HomeWork.read(JSONObject().put("media", book.media).put("source", book.source).put("id", book.id)
                .put("title", book.title).put("author", book.author).put("cover", book.cover).put("tags", JSONArray(book.tags)))
        }
        val chapter = histories.firstOrNull()?.let { ReadingDatabase.get(app).progress(it.media, it.source, it.id)?.first }
        val now = System.currentTimeMillis()
        val networkDue = HomeFeedPolicy.due(now, cached?.optLong("savedAt") ?: 0, HomeFeedPolicy.REFRESH_MS)
            && HomeFeedPolicy.due(now, prefs.getLong("attempt", 0), HomeFeedPolicy.RETRY_MS)
        if (pool.isNotEmpty()) prepare(pool, histories, chapter, allowRotation = !networkDue)
        if (!networkDue) return
        prefs.edit().putLong("attempt", now).apply()
        val incoming = coroutineScope {
            val recent = now / HomeFeedPolicy.REFRESH_MS % 2 == 1L
            val novel = async { runCatching { NovelRepository(app, http).list(NovelSource.LINOVEL, recent = recent).books.map(HomeWork::from) }.getOrDefault(emptyList()) }
            val comic = async { runCatching { ComicRepository(http).list(recent, Source.DOGE).comics.map(HomeWork::from) }.getOrDefault(emptyList()) }
            val novels = novel.await(); val comics = comic.await()
            val fallback = if (novels.isEmpty() || comics.isEmpty()) runCatching {
                ComicRepository(http).list(recent, Source.KUAIKAN).comics.map(HomeWork::from)
            }.getOrDefault(emptyList()) else emptyList()
            novels + comics + fallback
        }
        if (incoming.isEmpty()) return
        val available = incoming.map { it.source }.toSet()
        pool = (incoming + pool.filter { it.source in available }).distinctBy { it.key }.take(80)
        write(poolFile, JSONObject().put("savedAt", now).put("activeSources", JSONArray(available.toList())).put("works", JSONArray(pool.map { it.json() })))
        prefs.edit().putString("comicSource", if (incoming.any { it.source == Source.DOGE.name }) Source.DOGE.name else Source.KUAIKAN.name).apply()
        prepare(pool, histories, chapter, forceRotation = previous == null || HomeFeedPolicy.due(now, previous.savedAt, HomeFeedPolicy.ROTATION_MS))
        if (BuildConfig.DEBUG) Log.d("ACGTVHome", "refresh_ready pool=${pool.size} elapsed_ms=${SystemClock.elapsedRealtime()-started}")
    }
    private suspend fun prepare(pool: List<HomeWork>, histories: List<HomeWork>, chapter: String?, allowRotation: Boolean = true, forceRotation: Boolean = false) {
        val old = edition(); val now = System.currentTimeMillis()
        val rotate = forceRotation || old == null || (allowRotation && (prefs.getInt("selectionSchema", 0) != 4 || HomeFeedPolicy.due(now, old.savedAt, HomeFeedPolicy.ROTATION_MS)))
        val preferredPool = if (pool.any { it.media == "comic" && it.source == Source.DOGE.name })
            pool.filter { it.media != "comic" || it.source == Source.DOGE.name } else pool
        val candidates = (histories + preferredPool).filterNot { ContentBlocklist.blocks(it.title) }.distinctBy { it.key }
        val keys = HomeFeedPolicy.arrange(candidates.map { HomeCandidate(it.key, it.title, it.media == "novel") },
            old?.works.orEmpty().map { it.key }.toSet(), now / HomeFeedPolicy.ROTATION_MS,
            histories.firstOrNull { it.media == "novel" }?.key, histories.firstOrNull { it.media == "comic" }?.key,
            if (rotate) emptyList() else old!!.works.map { it.key })
        val selected = keys.mapNotNull { key -> candidates.firstOrNull { it.key == key } }
        val next = HomeEdition(selected, if (rotate) now else old!!.savedAt, histories.firstOrNull()?.key, chapter,
            histories.map { it.key }.toSet())
        if (next.works.isEmpty()) return
        coroutineScope { next.works.map { work -> async { images.withPermit { prepareCover(work) } } }.awaitAll() }
        if (next.identity == old?.identity && next.savedAt == old.savedAt) return
        write(editionFile, JSONObject().put("savedAt", next.savedAt).put("resumeKey", next.resumeKey.orEmpty())
            .put("chapter", next.chapter.orEmpty()).put("resumeKeys", JSONArray(next.resumeKeys.toList())).put("works", JSONArray(next.works.map { it.json() })))
        published = next
        prefs.edit().putInt("selectionSchema", 4).apply()
        if (next.presentationIdentity != old?.presentationIdentity) listeners.forEach { it() }
        val keep = next.works.map { imageFile(it).name }.toSet()
        coverDirectory.listFiles()?.filter { it.name !in keep }?.sortedByDescending { it.lastModified() }?.drop(20)?.forEach { it.delete() }
    }
    private fun prepareCover(work: HomeWork) {
        if (!work.cover.startsWith("https://")) return
        val existing = imageFile(work)
        if (existing.isFile && !HomeFeedPolicy.due(System.currentTimeMillis(), existing.lastModified(), 24 * 60 * 60_000L)) return
        val attemptKey = "image:${homeHash(work.cover)}"
        val now = System.currentTimeMillis()
        if (!HomeFeedPolicy.due(now, prefs.getLong(attemptKey, 0), HomeFeedPolicy.RETRY_MS)) return
        prefs.edit().putLong(attemptKey, now).apply()
        val referer = if (work.media == "novel") NovelSource.valueOf(work.source).bookUrl(work.id)
            else if (work.source == Source.DOGE.name) "https://dogemanga.com/" else "https://www.kuaikanmanhua.com/"
        val target = Glide.with(app).asBitmap().load(GlideUrl(work.cover,
            LazyHeaders.Builder().addHeader("Referer", referer).build())).override(360, 480).fitCenter().timeout(5000).submit()
        val temporary = File(coverDirectory, imageFile(work).name + ".tmp")
        try {
            val bitmap = target.get(6, TimeUnit.SECONDS)
            temporary.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.JPEG, 86, it)) }
            if (existing.isFile && temporary.readBytes().contentEquals(existing.readBytes())) temporary.delete()
            else check(temporary.renameTo(existing))
        } catch (_: Exception) { temporary.delete() }
        finally { Glide.with(app).clear(target) }
    }
}
