package com.earthpanda.acgtv

import android.content.Context
import android.os.Bundle
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.min

internal object HomeSnapshot {
    private fun safe(value: String, limit: Int = 80) = value.filter { !it.isISOControl() && it !in '\u202A'..'\u202E' && it !in '\u2066'..'\u2069' }.take(limit)
    private fun node(type: String, vararg pairs: Pair<String, Any>): JSONObject = JSONObject().put("type", type).apply { pairs.forEach { put(it.first, it.second) } }
    private fun JSONObject.children(vararg nodes: JSONObject) = put("children", JSONArray(nodes.toList()))
    private fun text(value: String, size: Double, color: String = "#F3F2F6") = node("text", "text" to safe(value, 200), "size" to size, "color" to color, "shadow" to false)
    private fun action(target: String, key: String) = JSONObject().put("activity", target).put("actionId", key)
    private fun focus() = JSONObject().put("scale", 1.015).put("ring", "#E8F4FF")
    private val shortcuts = listOf("search" to "搜索书名", "shelf" to "我的书架", "comic" to "漫画", "novel" to "轻小说")
    fun build(context: Context, request: Bundle, prepared: HomeEdition?, image: (HomeWork) -> String): JSONObject {
        val edition = prepared?.copy(works = prepared.works.filterNot { ContentBlocklist.blocks(it.title) })?.takeIf { it.works.isNotEmpty() }
        val target = "${context.packageName}/.HomeActionActivity"
        val snapshot = JSONObject().put("protocolMajor", 1).put("snapshotId", edition?.let { "feed-${homeHash(it.presentationIdentity).take(20)}" } ?: "preparing")
            .put("title", "今晚，读点喜欢的。").put("privacy", if (edition?.resumeKeys?.isNotEmpty() == true) "personal" else "public")
            .put("ttlSeconds", HomeFeedPolicy.SNAPSHOT_TTL_SECONDS).put("template", "media_row").put("items", JSONArray())
        if (edition == null) return snapshot
        val width = request.getInt("layoutWidthDp"); val height = request.getInt("layoutHeightDp")
        if (request.getInt("layout") >= 1 && width >= 600 && height >= 190) {
            return snapshot.put("template", "layout").put("layout", layout(target, edition, width, height, image))
        }
        val grid = request.getBoolean("mediaGrid")
        val items = edition.works.take(4).map { work ->
            JSONObject().put("id", work.nodeId).put("title", safe(work.title)).put("subtitle", safe(work.author, 160))
                .put("activity", target).put("actionId", workAction(edition, work)).apply {
                    image(work).takeIf { it.isNotEmpty() }?.let { put("image", it) }; put("showCaption", true)
                }
        } + shortcuts.take(if (grid) 4 else 2).map { (key, label) ->
            JSONObject().put("id", key).put("title", label).put("activity", target).put("actionId", key)
        }
        return snapshot.put("template", if (grid) "media_grid" else "media_row").put("items", JSONArray(items))
    }
    private fun workAction(edition: HomeEdition, work: HomeWork) = "${if (work.key in edition.resumeKeys) "resume" else "book"}:${work.key}"
    private fun layout(target: String, edition: HomeEdition, width: Int, height: Int, image: (HomeWork) -> String): JSONObject {
        val scale = min(width * 0.84 / 1460.0, height / 500.0)
        fun u(size: Number) = size.toDouble() * scale
        fun label(value: String, size: Number, muted: Boolean = false) = text(value, u(size), if (muted) "#9198AA" else "#F3F2F6")
        fun imageNode(work: HomeWork, w: Any, h: Any): JSONObject {
            val uri = image(work)
            return if (uri.isEmpty()) node("box", "width" to w, "height" to h, "background" to "#262E42")
                .children(label(work.title, 26).put("alignX", "center").put("alignY", "center").put("maxLines", 3).put("margin", u(20)))
            else node("image", "src" to uri, "width" to w, "height" to h, "fit" to "cover")
        }
        fun clickable(type: String, work: HomeWork) = node(type, "id" to work.nodeId, "label" to safe(work.title, 120),
            "action" to action(target, workAction(edition, work)), "focus" to focus(), "background" to "#202735", "radius" to u(20))
        val hero = edition.works.first()
        fun heading(work: HomeWork) = if (work.key in edition.resumeKeys) "接着读" else if (work.media == "novel") "轻小说" else "漫画"
        val heroCopy = node("column", "width" to "fill", "height" to "fill", "padding" to u(28)).children(
            label(heading(hero), 18).put("color", "#C2D0FF"),
            node("box", "height" to u(61)),
            label(hero.title, if (hero.title.length > 12) 32 else 40).put("width", u(180)).put("maxLines", 3).put("fontWeight", "bold"),
            label(hero.author.ifBlank { if (hero.media == "novel") "轻小说" else "漫画" }, 18, true).put("margin", JSONArray(listOf(0, u(12), 0, 0))),
            label(hero.tags.take(3).joinToString(" / "), 16, true).put("margin", JSONArray(listOf(0, u(10), 0, 0))),
            node("box", "weight" to 1),
            label(if (hero.key in edition.resumeKeys) "继续上次的故事  ↗" else "翻开这个故事  ↗", 20),
            label(if (hero.key in edition.resumeKeys) "回到上次阅读的位置" else "从一页开始，去往另一个世界。", 15, true).put("margin", JSONArray(listOf(0, u(9), 0, 0))))
        val heroCard = clickable("box", hero).put("width", u(416)).put("height", "fill").children(
            imageNode(hero, u(315), "fill").put("alignX", "end"),
            node("box", "width" to "fill", "height" to "fill", "background" to JSONObject().put("angle", 0)
                .put("colors", JSONArray(listOf("#FF171C27", "#D9171C27", "#00171C27")))), heroCopy)
        val books = edition.works.drop(1).take(3).map { work ->
            val card = clickable("box", work).put("width", "fill").put("weight", 1).children(
                imageNode(work, "fill", "fill"),
                node("box", "width" to "fill", "height" to "fill", "background" to JSONObject().put("angle", 270)
                    .put("colors", JSONArray(listOf("#00202735", "#00202735", "#A6202735")))),
                node("box", "width" to "fill", "height" to "fill").children(
                    label(if (work.media == "novel") "轻小说" else "漫画", 15).put("background", "#E811141B")
                        .put("padding", JSONArray(listOf(u(6), u(4), u(6), u(4))))
                        .put("margin", JSONArray(listOf(u(12), u(12), 0, 0))).put("radius", u(6))),
                node("column", "width" to "fill", "alignY" to "bottom", "padding" to u(15), "gap" to u(8), "background" to "#33202735").children(
                    label(work.title, 19).put("shadow", true).put("fontWeight", "medium"),
                    label(work.tags.take(2).joinToString(" · ").ifBlank { work.author }, 15, true).put("color", "#D3D7E0").put("shadow", true)))
            node("column", "width" to u(248), "height" to "fill", "gap" to u(18)).children(
                label(heading(work), 21).put("height", u(30)), card)
        }
        val recommendations = node("row", "width" to u(780), "height" to "fill", "gap" to u(18))
            .children(*books.toTypedArray())
        val hints = listOf("找到你想读的故事", "收藏与最近阅读", "下一格，新的冒险", "让想象，多走一页")
        val icons = listOf(R.drawable.home_search, R.drawable.home_shelf, R.drawable.home_comic, R.drawable.home_novel)
        val buttons = shortcuts.mapIndexed { index, (key, title) ->
            node("row", "id" to key, "label" to title, "action" to action(target, key), "focus" to focus(),
                "width" to "fill", "height" to u(84), "background" to "#202735", "radius" to u(16), "padding" to u(10), "gap" to u(10), "alignY" to "center").children(
                node("image", "src" to "android.resource://${target.substringBefore('/')}/${icons[index]}", "width" to u(26), "height" to u(26), "tint" to "#C2D0FF", "alignY" to "center"),
                node("column", "weight" to 1, "gap" to u(4), "alignY" to "center").children(label(title, 21), label(hints[index], 13, true)))
        }
        val quick = node("column", "width" to u(224), "height" to "fill", "gap" to u(18)).children(
            label("随时出发", 21).put("height", u(30)),
            node("column", "width" to "fill", "weight" to 1, "gap" to u(12)).children(*buttons.toTypedArray()))
        val content = node("column", "width" to u(1460), "height" to u(500), "alignX" to "center", "alignY" to "center", "gap" to u(24)).children(
            node("row", "width" to "fill", "height" to u(56)).children(
                label("今晚，读点喜欢的。", 34).put("weight", 1), label("漫画 · 轻小说 / ACGTV", 17, true).put("alignY", "bottom")),
            node("row", "width" to "fill", "weight" to 1, "gap" to u(20)).children(heroCard, recommendations, quick))
        return JSONObject().put("level", 1).put("initialFocus", hero.nodeId).put("root", node("box").children(content))
    }
}
