package com.earthpanda.acgtv

import org.junit.Assert.*
import org.junit.Test

class HomeFeedPolicyTest {
    private val pool = (0 until 20).map { HomeCandidate("work-$it", "作品 $it", it % 2 == 0) }
    @Test fun aNewEditionUsesUnseenWorksAndBothKinds() {
        val old = HomeFeedPolicy.select(pool, emptySet(), 1).toSet()
        val next = HomeFeedPolicy.select(pool, old, 2)
        assertEquals(4, next.size)
        assertTrue(next.none { it in old })
        assertTrue(next.any { key -> pool.first { it.key == key }.novel })
        assertTrue(next.any { key -> !pool.first { it.key == key }.novel })
    }
    @Test fun oneEditionRemainsStable() {
        assertEquals(HomeFeedPolicy.select(pool, emptySet(), 42), HomeFeedPolicy.select(pool, emptySet(), 42))
    }
    @Test fun smallPoolsReturnOnlyRealWorksWithoutDuplicates() {
        val result = HomeFeedPolicy.select(pool.take(2), pool.map { it.key }.toSet(), 3)
        assertEquals(2, result.size)
        assertEquals(result.size, result.toSet().size)
    }
    @Test fun equalTitlesAcrossProvidersAreOneRecommendation() {
        val duplicates = listOf(HomeCandidate("a", "同一 作品", true), HomeCandidate("b", "同一作品", true))
        assertEquals(1, HomeFeedPolicy.select(duplicates, emptySet(), 1).size)
    }
    @Test fun rotationIsNotAlwaysTheFirstThreeWorks() {
        val shown = (0L until 20L).flatMap { HomeFeedPolicy.select(pool, emptySet(), it) }.toSet()
        assertTrue(shown.size > 12)
    }
    @Test fun expiryAlsoHandlesClockChanges() {
        assertFalse(HomeFeedPolicy.due(1000, 999, 500))
        assertTrue(HomeFeedPolicy.due(1500, 1000, 500))
        assertTrue(HomeFeedPolicy.due(900, 1000, 500))
        assertTrue(HomeFeedPolicy.due(900, 0, 500))
    }
    @Test fun recommendationSlotsAreNovelRandomComicWhenAvailable() {
        repeat(20) { seed ->
            val keys = HomeFeedPolicy.recommendations(pool, emptySet(), seed.toLong())
            assertEquals(3, keys.size)
            assertTrue(pool.first { it.key == keys[0] }.novel)
            assertFalse(pool.first { it.key == keys[2] }.novel)
            assertEquals(3, keys.distinct().size)
        }
    }
    @Test fun unavailableKindsUseOtherRealWorks() {
        val comics = pool.filter { !it.novel }
        val keys = HomeFeedPolicy.recommendations(comics, emptySet(), 4)
        assertEquals(3, keys.size)
        assertTrue(keys.all { key -> comics.any { it.key == key } })
        assertEquals(3, keys.distinct().size)
    }
    @Test fun fetchAndRotationHaveOneTwoHourWindow() {
        assertEquals(7_200_000L, HomeFeedPolicy.REFRESH_MS)
        assertEquals(HomeFeedPolicy.REFRESH_MS, HomeFeedPolicy.ROTATION_MS)
        assertEquals(290, HomeFeedPolicy.SNAPSHOT_TTL_SECONDS)
    }
    @Test fun latestHistoriesLeadAlternatingRecommendations() {
        val keys = HomeFeedPolicy.arrange(pool, emptySet(), 42, "work-2", "work-3")
        assertEquals(listOf("work-2", "work-3"), keys.take(2))
        assertEquals(listOf(true, false, true, false), keys.map { key -> pool.first { it.key == key }.novel })
        assertEquals(4, keys.distinct().size)
    }
    @Test fun withoutHistoryAllFourSlotsAreAlternatingRecommendations() {
        repeat(20) { seed ->
            val keys = HomeFeedPolicy.arrange(pool, emptySet(), seed.toLong(), null, null)
            assertEquals(listOf(true, false, true, false), keys.map { key -> pool.first { it.key == key }.novel })
            assertEquals(4, keys.distinct().size)
        }
    }
    @Test fun newerHistoryDoesNotRotateOtherRecommendations() {
        val old = HomeFeedPolicy.arrange(pool, emptySet(), 4, "work-0", "work-1")
        val newResume = pool.first { it.novel && it.key !in old }.key
        val next = HomeFeedPolicy.arrange(pool, old.toSet(), 9, newResume, "work-1", old)
        assertEquals(newResume, next[0])
        assertEquals(old.drop(1), next.drop(1))
    }
    @Test fun fourSlotShortagesFallBackWithoutDuplicates() {
        val comics = pool.filter { !it.novel }
        val keys = HomeFeedPolicy.arrange(comics, emptySet(), 4, null, "work-1")
        assertEquals(4, keys.distinct().size)
        assertTrue(keys.all { key -> comics.any { it.key == key } })
        assertEquals(2, HomeFeedPolicy.arrange(pool.take(2), emptySet(), 4, null, null).size)
    }
    @Test fun blockedWorksCannotEnterRecommendationOrResumeSlots() {
        val blocked = listOf(HomeCandidate("blocked-novel", "回复术士的重启人生", true),
            HomeCandidate("blocked-comic", "我的英雄学院", false))
        val candidates = blocked + pool
        val chosen = HomeFeedPolicy.select(candidates, emptySet(), 1) +
            HomeFeedPolicy.recommendations(candidates, emptySet(), 1) +
            HomeFeedPolicy.arrange(candidates, emptySet(), 1, "blocked-novel", "blocked-comic")
        assertTrue(chosen.none { key -> blocked.any { it.key == key } })
    }
}
