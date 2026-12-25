package com.earthpanda.acgtv

import org.junit.Assert.*
import org.junit.Test

class NovelCatalogCachePolicyTest {
    @Test fun recentSnapshotsAvoidAnotherColdStartRequest() {
        assertTrue(NovelCatalogCachePolicy.isFresh(1_000_000, 1_000_001))
        assertTrue(NovelCatalogCachePolicy.isFresh(1_000_000, 1_299_999))
    }
    @Test fun expiredOrFutureSnapshotsRequireRefresh() {
        assertFalse(NovelCatalogCachePolicy.isFresh(1_000_000, 1_300_000))
        assertFalse(NovelCatalogCachePolicy.isFresh(1_000_000, 999_999))
    }
}
