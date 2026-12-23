package com.earthpanda.acgtv

import java.text.Normalizer
import java.util.Locale

/** Matches known titles and their variants; unrelated works by the same author are unaffected. */
internal object ContentBlocklist {
    private val titles = listOf(
        "我的英雄学院", "我的英雄學院", "你的英雄学院", "你的英雄學院", "僕のヒーローアカデミア", "ぼくのヒーローアカデミア",
        "my hero academia", "boku no hero academia",
        "进击的巨人", "進擊的巨人", "進撃の巨人", "attack on titan", "shingeki no kyojin",
        "雷电18号", "雷電18號", "雷电18", "雷電18", "雷电十八号", "雷電十八號", "raiden 18",
        "在异世界开拓第二人生", "在異世界開拓第二人生", "二度目の人生を異世界で",
        "young again in another world", "nidome no jinsei wo isekai de", "nidome no jinsei o isekai de",
        "漫画中国入门", "漫畫中國入門", "マンガ中国入門",
    ).map(::normalize).distinct()

    fun blocks(title: String): Boolean {
        val normalized = normalize(title)
        return normalized.isNotEmpty() && titles.any(normalized::contains)
    }

    private fun normalize(value: String): String = Normalizer.normalize(value, Normalizer.Form.NFKC)
        .lowercase(Locale.ROOT)
        .filter { it.isLetterOrDigit() }
}
