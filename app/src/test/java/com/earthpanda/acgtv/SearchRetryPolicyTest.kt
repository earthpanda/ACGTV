package com.earthpanda.acgtv

import org.junit.Assert.assertEquals
import org.junit.Test

class SearchRetryPolicyTest {
    @Test fun honorsServerSeconds() { assertEquals(120_000L, SearchRetryPolicy.delayMillis("120", 0)) }
    @Test fun honorsServerDate() { assertEquals(60_000L, SearchRetryPolicy.delayMillis("Thu, 01 Jan 1970 00:01:00 GMT", 0)) }
    @Test fun missingOrInvalidHintUsesConservativeFallback() {
        assertEquals(15_000L, SearchRetryPolicy.delayMillis(null, 0))
        assertEquals(15_000L, SearchRetryPolicy.delayMillis("bad header", 0))
        assertEquals(15_000L, SearchRetryPolicy.delayMillis("-1", 0))
    }
    @Test fun expiredHintStillAvoidsTightRetryLoop() { assertEquals(1000L, SearchRetryPolicy.delayMillis("0", 0)) }
}
