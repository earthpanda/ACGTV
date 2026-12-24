package com.earthpanda.acgtv

internal object ChapterDirectoryPolicy {
    fun <T> newestFirst(items: List<T>, oldestFirst: Boolean = true): List<T> =
        if (oldestFirst) items.asReversed() else items

    fun latestVolume(volumes: List<NovelVolume>) = volumes.lastIndex.coerceAtLeast(0)
}
