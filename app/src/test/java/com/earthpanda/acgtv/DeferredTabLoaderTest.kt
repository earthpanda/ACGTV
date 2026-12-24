package com.earthpanda.acgtv

import org.junit.Assert.*
import org.junit.Test

class DeferredTabLoaderTest {
    private class Queue {
        val scheduled = mutableListOf<Runnable>()
        val removed = mutableListOf<Runnable>()
        val delays = mutableListOf<Long>()
        val loaded = mutableListOf<String>()
        val loader = DeferredTabLoader<String>({ task, delay -> scheduled.add(task); delays.add(delay) },
            { removed.add(it) }, { loaded.add(it) })
    }

    @Test fun rapidNavigationLoadsOnlyTheFinalTabAfterSettling() {
        val queue = Queue()
        queue.loader.select("first")
        queue.loader.select("second")
        queue.loader.select("last")
        assertTrue(queue.loaded.isEmpty())
        assertEquals(listOf(500L, 500L, 500L), queue.delays)
        queue.scheduled.forEach(Runnable::run)
        assertEquals(listOf("last"), queue.loaded)
        assertFalse(queue.loader.isPending)
    }

    @Test fun enteringContentFlushesOnceWithoutWaitingForTheDelay() {
        val queue = Queue()
        queue.loader.select("browse")
        queue.loader.flush()
        queue.loader.flush()
        queue.scheduled.single().run()
        assertEquals(listOf("browse"), queue.loaded)
        assertEquals(queue.scheduled, queue.removed)
    }

    @Test fun leavingTheScreenCancelsEvenAnAlreadyQueuedCallback() {
        val queue = Queue()
        queue.loader.select("abandoned")
        queue.loader.cancel()
        queue.scheduled.single().run()
        assertTrue(queue.loaded.isEmpty())
        queue.loader.select("returned")
        queue.scheduled.last().run()
        assertEquals(listOf("returned"), queue.loaded)
    }
}
