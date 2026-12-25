package com.earthpanda.acgtv

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Assert.assertNull
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.json.JSONObject

class ContentBlocklistTest {
    @Test fun knownTitlesAndVariantsAreBlocked() {
        listOf(
            "我的英雄学院", "我的英雄學院 外传", "你的英雄学院", "僕のヒーローアカデミア", "My Hero Academia: Vigilantes",
            "進撃の巨人", "Attack on Titan", "雷電１８號", "RAIDEN-18",
            "在異世界開拓第二人生", "二度目の人生を異世界で", "漫畫中國入門",
        ).forEach { assertTrue(it, ContentBlocklist.blocks(it)) }
    }

    @Test fun unrelatedTitlesAreNotBlocked() {
        listOf("海贼王", "钢之炼金术师", "名侦探柯南", "英雄", "", "雷电将军").forEach {
            assertFalse(it, ContentBlocklist.blocks(it))
        }
    }

    @Test fun verifiedAdultTitlesAndAliasesAreBlocked() {
        listOf("回復術士的重啟人生 10", "回复术士的重来人生", "Redo of Healer", "回復術士のやり直し",
            "異種族風俗娘評鑑指南", "异种族评鉴者", "Interspecies Reviewers",
            "終末的後宮 After World", "World’s End Harem", "終末のハーレム",
            "萝莉的时间", "萌少女的戀愛時光", "こどものじかん", "Kodomo no Jikan").forEach {
            assertTrue(it, ContentBlocklist.blocks(it))
        }
    }

    @Test fun haremAndRomanceGenresAreNotBlanketBlocked() {
        listOf("后宫", "后宮", "恋爱与校园", "后宫日常", "成人礼", "我的便携式游戏女友", "修个妹的仙",
            "钢之炼金术师", "百姓贵族").forEach { assertFalse(it, ContentBlocklist.blocks(it)) }
    }

    @Test fun directAccessUsesTheSameRules() {
        assertThrows(ContentBlockedException::class.java) { ContentBlocklist.requireAllowed("回復術士的重啟人生") }
        ContentBlocklist.requireAllowed("后宫日常")
    }

    @Test fun persistedRecommendationsCannotRestoreBlockedTitles() {
        fun value(title: String) = JSONObject().put("media", "novel").put("source", "LINOVEL").put("id", "100")
            .put("title", title).put("cover", "").put("author", "")
        assertNull(HomeWork.read(value("在异世界开拓第二人生")))
        assertNull(HomeWork.read(value("回复术士的重启人生")))
        assertNotNull(HomeWork.read(value("后宫日常")))
    }
}
