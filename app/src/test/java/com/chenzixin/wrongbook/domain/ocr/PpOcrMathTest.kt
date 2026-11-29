package com.chenzixin.wrongbook.domain.ocr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * PP-OCR 的纯计算部分：尺寸规划、检测框、CTC 解码。
 *
 * 推理本身只能上设备验，但「缩到多大」「概率图怎么变框」「时间步怎么变文字」是确定性的，
 * 这里把它们钉死，避免以后调参时把步长/阈值搞错（这类错误肉眼很难发现）。
 */
class PpOcrMathTest {

    @Test
    fun `检测尺寸对齐到 32 的倍数且不超上限`() {
        val sized = PpOcrMath.detSize(1200, 900)
        assertEquals(0, sized.width % 32)
        assertEquals(0, sized.height % 32)
        assertTrue(sized.width <= PpOcrMath.DET_MAX_SIDE)
        assertTrue(sized.height <= PpOcrMath.DET_MAX_SIDE)
    }

    @Test
    fun `小图不放大`() {
        val sized = PpOcrMath.detSize(300, 200)
        assertTrue(sized.width <= 320)
        assertEquals(0, sized.width % 32)
    }

    @Test
    fun `尺寸向上取整而不是向下`() {
        // 33 → 64（向上），不是 32
        val sized = PpOcrMath.detSize(33, 33)
        assertEquals(64, sized.width)
        assertEquals(64, sized.height)
    }

    @Test
    fun `非法尺寸不崩`() {
        assertEquals(32, PpOcrMath.detSize(0, 0).width)
        assertEquals(32, PpOcrMath.detSize(-5, 10).width)
    }

    @Test
    fun `识别高度固定 48 且宽度不超上限`() {
        val sized = PpOcrMath.recSize(800, 40)
        assertEquals(PpOcrMath.REC_HEIGHT, sized.height)
        assertTrue(sized.width <= PpOcrMath.REC_MAX_WIDTH)
        assertTrue(sized.width >= 16)
    }

    @Test
    fun `概率图能找出两个框`() {
        val w = 40
        val h = 20
        val prob = FloatArray(w * h)
        // 第一块：x 2..9, y 2..6
        for (y in 2..6) for (x in 2..9) prob[y * w + x] = 0.9f
        // 第二块：x 20..30, y 10..15
        for (y in 10..15) for (x in 20..30) prob[y * w + x] = 0.8f
        val boxes = PpOcrMath.findBoxes(prob, w, h)
        assertEquals(2, boxes.size)
        val first = boxes.minBy { it.left }
        assertEquals(2f, first.left, 0.01f)
        assertEquals(10f, first.right, 0.01f)
    }

    @Test
    fun `低于阈值的噪声不算框`() {
        val w = 20
        val h = 20
        val prob = FloatArray(w * h) { 0.1f }
        assertEquals(0, PpOcrMath.findBoxes(prob, w, h).size)
    }

    @Test
    fun `太小的斑点被过滤`() {
        val w = 20
        val h = 20
        val prob = FloatArray(w * h)
        prob[5 * w + 5] = 0.9f // 单个像素
        assertEquals(0, PpOcrMath.findBoxes(prob, w, h, minPixels = 12).size)
    }

    @Test
    fun `外扩按面积周长比`() {
        val box = PpOcrMath.Box(10f, 10f, 20f, 20f) // 10×10，面积 100，周长 40
        val expanded = PpOcrMath.unclip(box, ratio = 1.6f)
        // distance = 100*1.6/40 = 4 → 左右各外扩 4：10-4=6，20+4=24
        assertEquals(6f, expanded.left, 0.01f)
        assertEquals(24f, expanded.right, 0.01f)
    }

    @Test
    fun `框映射回原图并裁剪到边界`() {
        val sized = PpOcrMath.Sized(width = 100, height = 100, scaleX = 0.5f, scaleY = 0.5f)
        val box = PpOcrMath.Box(10f, 10f, 60f, 60f)
        val original = PpOcrMath.toOriginal(box, sized, 200, 200)
        assertEquals(20f, original.left, 0.01f)
        assertEquals(120f, original.right, 0.01f)

        val beyond = PpOcrMath.Box(-50f, -50f, 500f, 500f)
        val clamped = PpOcrMath.toOriginal(beyond, sized, 200, 200)
        assertEquals(0f, clamped.left, 0.01f)
        assertEquals(200f, clamped.right, 0.01f)
    }

    @Test
    fun `阅读顺序先按行再按列`() {
        val boxes = listOf(
            PpOcrMath.Box(200f, 10f, 300f, 30f),  // 第一行右
            PpOcrMath.Box(0f, 12f, 100f, 32f),    // 第一行左
            PpOcrMath.Box(0f, 100f, 100f, 120f),  // 第二行
        )
        val ordered = PpOcrMath.readingOrder(boxes)
        assertEquals(listOf(0f, 200f, 0f), ordered.map { it.left })
    }

    @Test
    fun `CTC 解码跳过 blank 与重复`() {
        val dict = listOf("a", "b", "c")
        // blank(0) a a b blank c  → "abc"
        assertEquals("abc", PpOcrMath.ctcDecode(intArrayOf(0, 1, 1, 2, 0, 3), dict))
    }

    @Test
    fun `CTC 末尾索引表示空格`() {
        val dict = listOf("a", "b")
        // a(1) 空格(3) b(2)
        assertEquals("a b", PpOcrMath.ctcDecode(intArrayOf(1, 3, 2), dict))
    }

    @Test
    fun `CTC 全是 blank 得到空串`() {
        assertEquals("", PpOcrMath.ctcDecode(intArrayOf(0, 0, 0), listOf("a")))
        assertEquals("", PpOcrMath.ctcDecode(IntArray(0), listOf("a")))
    }

    @Test
    fun `CTC 越界索引不产生字符，也不会把重复字合并`() {
        val dict = listOf("a")
        // 1 → "a"；99 越界被忽略（但它不是 blank，所以后面的 1 仍算新字符）
        assertEquals("aa", PpOcrMath.ctcDecode(intArrayOf(1, 99, 1), dict))
        // 真正用 blank 分隔的重复字才是两个
        assertEquals("aa", PpOcrMath.ctcDecode(intArrayOf(1, 0, 1), dict))
    }
}
