package com.earthpanda.acgtv

import java.text.Normalizer
import java.util.Locale
import java.io.IOException

internal class ContentBlockedException : IOException("该作品不可显示")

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
        "回复术士的重启人生", "回復術士的重啟人生", "回复术士的重来人生", "回復術士的重來人生",
        "回復術士のやり直し", "redo of healer", "kaifuku jutsushi no yarinaoshi",
        "异种族风俗娘评鉴指南", "異種族風俗娘評鑑指南", "异种族评鉴者", "異種族評鑑者",
        "異種族レビュアーズ", "interspecies reviewers", "ishuzoku reviewers",
        "终末的后宫", "終末的後宮", "终末后宫", "終末後宮", "終末のハーレム",
        "world's end harem", "shuumatsu no harem",
        "萝莉的时间", "蘿莉的時間", "萌少女的恋爱时光", "萌少女的戀愛時光", "小孩子的时间", "小孩子的時間",
        "こどものじかん", "kodomo no jikan", "nymphet",
    ).map(::normalize).distinct()

    fun blocks(title: String): Boolean {
        val normalized = normalize(title)
        return normalized.isNotEmpty() && titles.any(normalized::contains)
    }

    fun requireAllowed(title: String) {
        if (blocks(title)) throw ContentBlockedException()
    }

    private fun normalize(value: String): String = Normalizer.normalize(value, Normalizer.Form.NFKC)
        .lowercase(Locale.ROOT)
        .filter { it.isLetterOrDigit() }
}
