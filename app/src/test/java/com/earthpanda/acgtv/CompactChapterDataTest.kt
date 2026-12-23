package com.earthpanda.acgtv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class CompactChapterDataTest {
    @Test fun extractsLiteralValuesAndMarksRestrictedChapters() {
        val html = """<script>window.__NUXT__=(function(a,b,c,d,e,f){return {comics:[{id:a,title:b,is_free:c,locked:d,need_vip:d,is_pay_comic:d},{id:e,title:f,is_free:d,locked:c,need_vip:d,is_pay_comic:d}]}}(10,"\u7b2c\u4e00\u8bdd",true,false,11,"第二话"));</script>"""
        val result = CompactChapterData.chapters(html)
        assertEquals(listOf("10", "11"), result.map { it.id })
        assertEquals("第一话", result[0].title)
        assertEquals(false, result[0].restricted)
        assertTrue(result[1].restricted)
    }

    @Test(expected = IOException::class) fun rejectsMissingPermissionData() {
        CompactChapterData.chapters("""<script>window.__NUXT__=(function(a,b){return {comics:[{id:a,title:b}]}}(10,"第一话"));</script>""")
    }

    @Test fun decodesOnlyLiteralStrings() {
        assertEquals("https://example.com/a", CompactChapterData.decode("\"https:\\u002F\\u002Fexample.com\\u002Fa\""))
        assertEquals(null, CompactChapterData.decode("someFunction()"))
    }
}
