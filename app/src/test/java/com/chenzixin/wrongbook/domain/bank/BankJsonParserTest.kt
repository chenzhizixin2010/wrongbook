package com.chenzixin.wrongbook.domain.bank

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 外部题库 JSON 解析。
 *
 * 这些数据集字段命名五花八门，解析器必须「能认就认、认不出就跳过」，
 * 而且是纯函数，所以行为要在这里钉死，避免导入时静默丢题。
 */
class BankJsonParserTest {

    @Test
    fun `标准数组`() {
        val json = """
            [
              {"question":"求 f(2) 的值","answer":"4","analysis":"代入即可","subject":"数学","knowledge":"函数"},
              {"stem":"第二题","answer":"B"}
            ]
        """.trimIndent()
        val items = BankJsonParser.parse(json)
        assertEquals(2, items.size)
        assertEquals("求 f(2) 的值", items[0].stem)
        assertEquals("4", items[0].answer)
        assertEquals("数学", items[0].subject)
        assertEquals("函数", items[0].point)
    }

    @Test
    fun `包在 questions 里`() {
        val json = """{"questions":[{"stem":"只有题干"}]}"""
        assertEquals(1, BankJsonParser.parse(json).size)
    }

    @Test
    fun `包在 data 里`() {
        val json = """{"data":[{"content":"内容当题干"}]}"""
        assertEquals("内容当题干", BankJsonParser.parse(json).first().stem)
    }

    @Test
    fun `data 里再套一层`() {
        val json = """{"data":{"questions":[{"stem":"嵌套"}]}}"""
        assertEquals("嵌套", BankJsonParser.parse(json).first().stem)
    }

    @Test
    fun `中文键名`() {
        val json = """[{"题目":"一道中文题","答案":"选 A","解析":"因为 A","学科":"物理","考点":"力学"}]"""
        val item = BankJsonParser.parse(json).first()
        assertEquals("一道中文题", item.stem)
        assertEquals("选 A", item.answer)
        assertEquals("因为 A", item.analysis)
        assertEquals("物理", item.subject)
        assertEquals("力学", item.point)
    }

    @Test
    fun `选项数组会补齐字母`() {
        val json = """[{"stem":"选一个","options":["1","2","3","4"]}]"""
        val item = BankJsonParser.parse(json).first()
        assertEquals("A. 1\nB. 2\nC. 3\nD. 4", item.options)
        assertTrue(item.fullStem.contains("A. 1"))
    }

    @Test
    fun `没题干就跳过`() {
        val json = """[{"answer":"4"},{"stem":"有效"}]"""
        val items = BankJsonParser.parse(json)
        assertEquals(1, items.size)
        assertEquals("有效", items[0].stem)
    }

    @Test
    fun `坏 JSON 返回空表而不是崩`() {
        assertTrue(BankJsonParser.parse("{ not json").isEmpty())
        assertTrue(BankJsonParser.parse("").isEmpty())
        assertTrue(BankJsonParser.parse("[]").isEmpty())
        assertTrue(BankJsonParser.parse("""{"foo":"bar"}""").isEmpty())
    }

    @Test
    fun `来源目录都带许可证与链接`() {
        assertTrue(BankSources.all.size >= 5)
        BankSources.all.forEach { source ->
            assertTrue(source.name.isNotBlank())
            assertTrue(source.license.isNotBlank())
            assertTrue(source.url.startsWith("https://"))
            assertFalse(source.commercialOk) // 这些来源都不许商用
        }
        assertEquals(5, BankSources.all.map { it.id }.distinct().size)
    }
}
