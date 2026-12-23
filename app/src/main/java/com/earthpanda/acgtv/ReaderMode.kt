package com.earthpanda.acgtv

internal enum class ReaderMode(val label: String) {
    SCROLL("滚动模式"), PAGE("翻页模式");

    fun next() = if (this == SCROLL) PAGE else SCROLL
}
