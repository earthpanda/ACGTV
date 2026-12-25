package com.earthpanda.acgtv

/** A forward interaction permits one automatic page; loading never queues another page. */
internal class PaginationTrigger {
    var pending = false
        private set
    private var touchY: Float? = null

    fun forward(loading: Boolean) { pending = !loading }
    fun cancel() { pending = false; touchY = null }
    fun consume(): Boolean {
        if (!pending) return false
        pending = false
        return true
    }
    fun touchStart(y: Float) { touchY = y }
    fun touchMove(y: Float, loading: Boolean) {
        val previous = touchY
        touchY = y
        if (previous != null) {
            if (y < previous) forward(loading)
            else if (y > previous) pending = false
        }
    }
    fun touchEnd() { touchY = null }
}
