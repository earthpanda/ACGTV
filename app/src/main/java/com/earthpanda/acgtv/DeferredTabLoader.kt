package com.earthpanda.acgtv

internal class DeferredTabLoader<T>(
    private val post: (Runnable, Long) -> Unit,
    private val remove: (Runnable) -> Unit,
    private val load: (T) -> Unit,
    private val delayMs: Long = 500L,
) {
    private var pending: Runnable? = null
    val isPending get() = pending != null

    fun select(value: T) {
        cancel()
        val task = object : Runnable {
            override fun run() {
                if (pending !== this) return
                pending = null
                load(value)
            }
        }
        pending = task
        post(task, delayMs)
    }

    fun flush() {
        val task = pending ?: return
        remove(task)
        task.run()
    }

    fun cancel() {
        pending?.let(remove)
        pending = null
    }
}
