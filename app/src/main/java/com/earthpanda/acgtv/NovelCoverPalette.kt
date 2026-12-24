package com.earthpanda.acgtv

internal object NovelCoverPalette {
    private val colors = intArrayOf(
        0xFF293F48.toInt(), 0xFF453649.toInt(), 0xFF3F4540.toInt(),
        0xFF54403D.toInt(), 0xFF2E3B52.toInt(),
    )

    fun color(id: String): Int = colors[(id.hashCode() and Int.MAX_VALUE) % colors.size]
}
