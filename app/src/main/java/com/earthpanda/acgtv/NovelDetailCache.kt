package com.earthpanda.acgtv

import android.content.Context
import android.util.AtomicFile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

internal data class CachedNovelDetail(val detail: NovelDetail, val savedAt: Long) {
    fun fresh(now: Long) = now >= savedAt && now - savedAt < 5 * 60_000L
}

/** Parsed directories survive process restarts; chapter bodies are not stored here. */
internal class NovelDetailCache(context: Context) {
    private val directory = File(context.applicationContext.cacheDir, "novel-directories")
    private fun file(book: NovelBook): File {
        require(book.source.enabled && book.id.isNotEmpty() && book.id.all(Char::isDigit))
        return File(directory, "${book.source.name}-${book.id}.json")
    }
    fun read(book: NovelBook): CachedNovelDetail? = runCatching {
        val json = JSONObject(AtomicFile(file(book)).openRead().bufferedReader().use { it.readText() })
        require(json.getInt("version") == 1)
        val cached = novelBook(json.getJSONObject("book"))
        ContentBlocklist.requireAllowed(cached.title)
        require(cached.key == book.key)
        val array = json.getJSONArray("volumes")
        val volumes = (0 until array.length()).map { index ->
            val volume = array.getJSONObject(index); val chapters = volume.getJSONArray("chapters")
            NovelVolume(volume.getString("title"), (0 until chapters.length()).map { position ->
                val chapter = chapters.getJSONObject(position)
                val url = chapter.getString("url")
                require(url.startsWith("${book.source.base}/book/${book.id}/"))
                NovelChapter(url, chapter.getString("title"), chapter.optBoolean("restricted"))
            })
        }
        require(volumes.isNotEmpty() && volumes.all { it.chapters.isNotEmpty() })
        CachedNovelDetail(NovelDetail(cached, volumes, json.optString("updated")), json.getLong("savedAt"))
    }.getOrNull()

    fun write(value: CachedNovelDetail) {
        directory.mkdirs()
        val detail = value.detail
        val json = JSONObject().put("version", 1).put("savedAt", value.savedAt).put("book", detail.book.json())
            .put("updated", detail.updated).put("volumes", JSONArray().apply {
                detail.volumes.forEach { volume -> put(JSONObject().put("title", volume.title).put("chapters", JSONArray().apply {
                    volume.chapters.forEach { chapter -> put(JSONObject().put("url", chapter.url)
                        .put("title", chapter.title).put("restricted", chapter.restricted)) }
                })) }
            })
        val atomic = AtomicFile(file(detail.book)); val stream = atomic.startWrite()
        try { stream.write(json.toString().toByteArray(Charsets.UTF_8)); atomic.finishWrite(stream) }
        catch (failure: Exception) { atomic.failWrite(stream); throw failure }
        directory.listFiles()?.filter { it.extension == "json" }?.sortedByDescending { it.lastModified() }
            ?.drop(24)?.forEach { it.delete() }
    }
}
