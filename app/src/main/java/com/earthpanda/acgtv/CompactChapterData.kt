package com.earthpanda.acgtv

import java.io.IOException

/** Reads the literal values used by the source page; does not execute its script. */
internal object CompactChapterData {
    private const val PREFIX = "window.__NUXT__=(function("
    private val property = Regex("(?:^|,)\\s*([A-Za-z_][A-Za-z0-9_]*)\\s*:\\s*(\"(?:\\\\.|[^\"\\\\])*\"|[A-Za-z_$][A-Za-z0-9_$]*|-?\\d+)")

    fun chapters(html: String): List<Chapter> {
        val start = html.indexOf(PREFIX)
        val end = if (start >= 0) html.indexOf("</script>", start) else -1
        if (start < 0 || end < 0) throw IOException("来源目录格式已变化")
        val script = html.substring(start, end)
        val paramsEnd = script.indexOf("){", PREFIX.length)
        val argsStart = script.lastIndexOf("}}(")
        if (paramsEnd < 0 || argsStart <= paramsEnd) throw IOException("来源目录格式已变化")
        val parameters = script.substring(PREFIX.length, paramsEnd).split(',')
        val arguments = splitArguments(script, argsStart + 3)
        if (parameters.size != arguments.size) throw IOException("来源目录参数不完整")
        val values = parameters.zip(arguments).toMap()
        val arrayStart = script.indexOf("comics:[{", paramsEnd)
        if (arrayStart < 0 || arrayStart >= argsStart) throw IOException("来源未返回章节目录")
        val contentStart = arrayStart + "comics:[".length
        val objects = splitObjects(script, contentStart, argsStart)
        if (objects.isEmpty()) throw IOException("来源未返回章节目录")
        return objects.map { item ->
            val fields = property.findAll(item).associate { it.groupValues[1] to it.groupValues[2] }
            fun value(name: String): String? = fields[name]?.let { token -> decode(values[token] ?: token) }
            val id = value("id")?.takeIf { it.all(Char::isDigit) && it.isNotEmpty() }
                ?: throw IOException("来源返回了无效章节")
            val title = value("title")?.takeIf { it.isNotBlank() } ?: throw IOException("来源返回了无效章节标题")
            val free = value("is_free") ?: throw IOException("来源未返回章节权限")
            val locked = value("locked") ?: throw IOException("来源未返回章节权限")
            val vip = value("need_vip") ?: throw IOException("来源未返回章节权限")
            val pay = value("is_pay_comic") ?: throw IOException("来源未返回章节权限")
            if (listOf(free, locked, vip, pay).any { it != "true" && it != "false" }) throw IOException("来源章节权限格式已变化")
            val restricted = free != "true" || locked == "true" || vip == "true" || pay == "true"
            Chapter(id, if (restricted) "$title · 需权限" else title, restricted)
        }.distinctBy { it.id }
    }

    private fun splitArguments(text: String, start: Int): List<String> {
        val result = ArrayList<String>()
        var from = start
        var depth = 0
        var quoted = false
        var escaped = false
        for (i in start until text.length) {
            val c = text[i]
            if (quoted) {
                if (escaped) escaped = false else if (c == '\\') escaped = true else if (c == '"') quoted = false
            } else when (c) {
                '"' -> quoted = true
                '[', '{', '(' -> depth++
                ']', '}' -> if (--depth < 0) throw IOException("来源目录参数格式无效")
                ')' -> if (depth == 0) { result.add(text.substring(from, i).trim()); return result } else depth--
                ',' -> if (depth == 0) { result.add(text.substring(from, i).trim()); from = i + 1 }
            }
        }
        throw IOException("来源目录参数不完整")
    }

    private fun splitObjects(text: String, start: Int, limit: Int): List<String> {
        val result = ArrayList<String>()
        var from = -1
        var depth = 0
        var quoted = false
        var escaped = false
        for (i in start until limit) {
            val c = text[i]
            if (quoted) {
                if (escaped) escaped = false else if (c == '\\') escaped = true else if (c == '"') quoted = false
            } else when (c) {
                '"' -> quoted = true
                '{' -> { if (depth++ == 0) from = i + 1 }
                '}' -> { if (--depth < 0) throw IOException("来源目录格式无效"); if (depth == 0) result.add(text.substring(from, i)) }
                ']' -> if (depth == 0) return result
            }
        }
        throw IOException("来源目录不完整")
    }

    fun decode(token: String): String? {
        val value = token.trim()
        if (!value.startsWith('"')) return value.takeIf { it == "true" || it == "false" || it.matches(Regex("-?\\d+")) }
        if (value.length < 2 || !value.endsWith('"')) return null
        val out = StringBuilder()
        var i = 1
        while (i < value.length - 1) {
            val c = value[i++]
            if (c != '\\') { out.append(c); continue }
            if (i >= value.length - 1) return null
            when (val escaped = value[i++]) {
                '"', '\\', '/' -> out.append(escaped)
                'b' -> out.append('\b')
                'f' -> out.append('\u000c')
                'n' -> out.append('\n')
                'r' -> out.append('\r')
                't' -> out.append('\t')
                'u' -> {
                    if (i + 4 > value.length - 1) return null
                    val code = value.substring(i, i + 4).toIntOrNull(16) ?: return null
                    out.append(code.toChar()); i += 4
                }
                else -> return null
            }
        }
        return out.toString()
    }
}
