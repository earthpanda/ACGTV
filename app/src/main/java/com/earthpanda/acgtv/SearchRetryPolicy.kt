package com.earthpanda.acgtv

import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Locale

internal object SearchRetryPolicy {
    const val DEFAULT_DELAY_MS = 15_000L
    fun delayMillis(header: String?, now: Long): Long {
        val value = header?.trim().orEmpty()
        value.toLongOrNull()?.takeIf { it >= 0 }?.let { return it.coerceAtMost(Long.MAX_VALUE / 1000).times(1000).coerceAtLeast(1000) }
        val date = runCatching { SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss zzz", Locale.US).apply { isLenient = false }.parse(value)?.time }.getOrNull()
        return date?.let { (it - now).coerceAtLeast(1000) } ?: DEFAULT_DELAY_MS
    }
}
internal class SearchRateLimitException(val waitMillis: Long = SearchRetryPolicy.DEFAULT_DELAY_MS) :
    IOException("访问过频，请稍后请求")
