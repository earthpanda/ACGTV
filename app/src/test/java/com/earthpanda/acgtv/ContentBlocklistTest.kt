package com.earthpanda.acgtv

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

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
}
