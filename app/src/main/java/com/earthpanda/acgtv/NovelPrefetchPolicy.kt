package com.earthpanda.acgtv

internal object NovelPrefetchPolicy {
    fun neighbors(chapters: List<NovelChapter>, current: NovelChapter): List<NovelChapter> {
        val index = chapters.indexOfFirst { it.url == current.url }
        if (index < 0) return emptyList()
        return listOfNotNull(chapters.getOrNull(index + 1), chapters.getOrNull(index - 1))
            .filterNot { it.restricted }.distinctBy { it.url }
    }
}
