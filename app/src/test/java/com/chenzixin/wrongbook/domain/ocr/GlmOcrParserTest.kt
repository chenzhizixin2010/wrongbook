package com.chenzixin.wrongbook.domain.ocr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GlmOcrParserTest {

    private val layoutResponse = """
        {
          "id": "task_1",
          "model": "GLM-OCR",
          "layout_details": [[
            {"index":1,"label":"text","bbox_2d":[0.1,0.1,0.9,0.2],"content":"1. 已知函数 f(x)=x^2\n求最小值"},
            {"index":2,"label":"formula","bbox_2d":[0.1,0.25,0.5,0.35],"content":"f(x)=x^2-4x+3"},
            {"index":3,"label":"image","bbox_2d":[0.1,0.4,0.5,0.5],"content":"https://cdn.example/x.png"},
            {"index":4,"label":"table","bbox_2d":[0.2,0.6,0.8,0.8],"content":"<table><tr><td>甲</td><td>乙</td></tr></table>"}
          ]],
          "md_results": "# 标题\n不该在 layout 可用时重复使用"
        }
    """.trimIndent()

    @Test
    fun `text block is split into lines and bbox is scaled to pixels`() {
        val lines = GlmOcrParser.parse(layoutResponse, imageWidth = 1000, imageHeight = 2000)
        val textLines = lines.filter { it.text.startsWith("1.") || it.text == "求最小值" }
        assertEquals(2, textLines.size)
        val first = lines.minByOrNull { it.top }!!
        assertEquals("1. 已知函数 f(x)=x^2", first.text)
        assertEquals(100f, first.left, 0.01f)
        assertEquals(200f, first.top, 0.01f)
        assertEquals(900f, first.right, 0.01f)
        assertEquals(300f, first.bottom, 0.01f)
    }

    @Test
    fun `formula is wrapped for later markdown rendering`() {
        val lines = GlmOcrParser.parse(layoutResponse, 1000, 2000)
        assertTrue(lines.any { it.text == "\$\$f(x)=x^2-4x+3\$\$" })
    }

    @Test
    fun `image blocks are skipped and table html becomes text`() {
        val lines = GlmOcrParser.parse(layoutResponse, 1000, 2000)
        assertTrue(lines.none { it.text.contains("cdn.example") })
        assertTrue(lines.any { it.text.contains("甲") && it.text.contains("乙") && !it.text.contains("<td>") })
    }

    @Test
    fun `markdown fallback is used when layout details are missing`() {
        val body = """
            {"md_results":"2. 第二题\n已知 x>0\n3. 第三题"}
        """.trimIndent()
        val lines = GlmOcrParser.parse(body, 800, 1200)
        assertEquals(listOf("2. 第二题", "已知 x>0", "3. 第三题"), lines.map { it.text })
        assertEquals(0f, lines.first().top, 0.01f)
        assertEquals(800f, lines.first().right, 0.01f)
    }

    @Test
    fun `malformed or empty bodies yield no lines`() {
        assertTrue(GlmOcrParser.parse("not json", 100, 100).isEmpty())
        assertTrue(GlmOcrParser.parse("{}", 100, 100).isEmpty())
        assertTrue(GlmOcrParser.parse("""{"layout_details":[[]]}""", 100, 100).isEmpty())
        assertTrue(GlmOcrParser.parse(layoutResponse, 0, 100).isEmpty())
    }

    @Test
    fun `error message is extracted from nested error object`() {
        assertNotNull(GlmOcrParser.errorMessage("""{"error":{"code":"1214","message":"参数错误"}}"""))
        assertEquals("参数错误", GlmOcrParser.errorMessage("""{"error":{"code":"1214","message":"参数错误"}}"""))
        assertEquals("余额不足", GlmOcrParser.errorMessage("""{"message":"余额不足"}"""))
        assertEquals(null, GlmOcrParser.errorMessage("""{"id":"ok"}"""))
    }
}
