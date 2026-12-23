package com.earthpanda.acgtv

internal object PaginationPolicy {
    fun nearEnd(totalRows: Int, lastVisibleRow: Int): Boolean =
        totalRows > 0 && lastVisibleRow >= 0 && lastVisibleRow >= totalRows - 3

    fun merge(existing: List<Comic>, incoming: List<Comic>, next: String?, seenCursors: Set<String>): Result {
        val unique = (existing + incoming).distinctBy { it.source to it.id }
        val safeNext = next?.takeUnless { it in seenCursors }
        return Result(unique, safeNext, unique.size == existing.size && safeNext != null)
    }

    data class Result(val comics: List<Comic>, val next: String?, val noNewContent: Boolean)
}
