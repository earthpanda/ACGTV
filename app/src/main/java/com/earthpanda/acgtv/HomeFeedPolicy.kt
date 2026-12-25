package com.earthpanda.acgtv

import java.util.Random

internal data class HomeCandidate(val key: String, val title: String, val novel: Boolean)

internal object HomeFeedPolicy {
    const val ROTATION_MS = 2 * 60 * 60_000L
    const val REFRESH_MS = 2 * 60 * 60_000L
    const val RETRY_MS = 2 * 60_000L
    const val SNAPSHOT_TTL_SECONDS = 290

    fun select(pool: List<HomeCandidate>, previous: Set<String>, seed: Long, count: Int = 4): List<String> {
        val unique = pool.distinctBy { it.title.lowercase().filter(Char::isLetterOrDigit) }.toMutableList()
        java.util.Collections.shuffle(unique, Random(seed))
        val fresh = unique.filter { it.key !in previous }
        val ordered = fresh + unique.filter { it.key in previous }
        val chosen = mutableListOf<HomeCandidate>()
        ordered.firstOrNull { it.novel }?.let(chosen::add)
        ordered.firstOrNull { !it.novel }?.let { if (chosen.size < count) chosen.add(it) }
        ordered.forEach { if (chosen.size < count && it !in chosen) chosen.add(it) }
        return chosen.take(count).map { it.key }
    }

    fun due(now: Long, savedAt: Long, interval: Long) = savedAt <= 0 || now < savedAt || now - savedAt >= interval

    fun recommendations(pool: List<HomeCandidate>, previous: Set<String>, seed: Long): List<String> {
        val unique = pool.distinctBy { it.title.lowercase().filter(Char::isLetterOrDigit) }.toMutableList()
        java.util.Collections.shuffle(unique, Random(seed))
        val remaining = (unique.filter { it.key !in previous } + unique.filter { it.key in previous }).toMutableList()
        fun take(novel: Boolean?): HomeCandidate? {
            val index = remaining.indexOfFirst { novel == null || it.novel == novel }
            return if (index < 0) null else remaining.removeAt(index)
        }
        val left = take(true) ?: take(null)
        val right = take(false)
        val middle = take(null)
        return listOfNotNull(left, middle, right ?: take(null)).map { it.key }
    }

    fun arrange(pool: List<HomeCandidate>, previous: Set<String>, seed: Long,
                novelResume: String?, comicResume: String?, stableKeys: List<String> = emptyList()): List<String> {
        val shuffled = pool.distinctBy { it.title.lowercase().filter(Char::isLetterOrDigit) }.toMutableList()
        java.util.Collections.shuffle(shuffled, Random(seed))
        val remaining = (shuffled.filter { it.key !in previous } + shuffled.filter { it.key in previous }).toMutableList()
        fun pick(novel: Boolean, resume: String?, slot: Int): HomeCandidate? {
            val fixed = remaining.indexOfFirst { it.key == resume && it.novel == novel }
            val stable = remaining.indexOfFirst { it.key == stableKeys.getOrNull(slot) }
            val desired = remaining.indexOfFirst { it.novel == novel }
            val index = when {
                fixed >= 0 -> fixed
                stable >= 0 && (remaining[stable].novel == novel || desired < 0) -> stable
                desired >= 0 -> desired
                remaining.isNotEmpty() -> 0
                else -> -1
            }
            return if (index >= 0) remaining.removeAt(index) else null
        }
        return listOfNotNull(pick(true, novelResume, 0), pick(false, comicResume, 1),
            pick(true, null, 2), pick(false, null, 3)).map { it.key }
    }
}
