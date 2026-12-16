package com.chenzixin.wrongbook.domain.scan

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 自动摆正的方向判定。
 *
 * 重点是 0.14.0 那个 bug：正着的图被 180° 多读出的几个字符翻过去。
 * 这里钉住「证据不足就保持 0°」，同时保证真正拍反 / 横拍时还能转正。
 */
class OrientationChoiceTest {

    @Test
    fun `upright portrait stays at zero even when 180 reads a few more chars`() {
        // 正着的图：180° 多读了 30 个字（只是噪声），但没到 1.25 倍门槛 → 不翻
        assertEquals(0, OrientationChoice.choose(portrait = true, scores = mapOf(0 to 200, 180 to 230)))
    }

    @Test
    fun `upright portrait stays at zero on tie`() {
        assertEquals(0, OrientationChoice.choose(portrait = true, scores = mapOf(0 to 150, 180 to 150)))
    }

    @Test
    fun `upside down portrait is corrected when 180 is clearly better`() {
        assertEquals(180, OrientationChoice.choose(portrait = true, scores = mapOf(0 to 20, 180 to 200)))
    }

    @Test
    fun `tiny scores are ignored`() {
        // 只多读出 8 个字，证据不足，不转
        assertEquals(0, OrientationChoice.choose(portrait = true, scores = mapOf(0 to 0, 180 to 8)))
        assertEquals(0, OrientationChoice.choose(portrait = false, scores = mapOf(0 to 2, 90 to 11)))
    }

    @Test
    fun `landscape sideways page is rotated to 90 when clearly better`() {
        assertEquals(
            90,
            OrientationChoice.choose(portrait = false, scores = mapOf(0 to 10, 90 to 150, 180 to 5, 270 to 20)),
        )
    }

    @Test
    fun `landscape upright is not rotated for a small margin`() {
        assertEquals(
            0,
            OrientationChoice.choose(portrait = false, scores = mapOf(0 to 100, 90 to 110, 180 to 30, 270 to 20)),
        )
    }

    @Test
    fun `landscape upside down picks 270 when most chars there`() {
        assertEquals(
            270,
            OrientationChoice.choose(portrait = false, scores = mapOf(0 to 5, 90 to 20, 180 to 3, 270 to 120)),
        )
    }

    @Test
    fun `zero base means any strong candidate wins`() {
        assertEquals(
            90,
            OrientationChoice.choose(portrait = false, scores = mapOf(0 to 0, 90 to 50, 180 to 0, 270 to 40)),
        )
        assertEquals(180, OrientationChoice.choose(portrait = true, scores = mapOf(0 to 0, 180 to 40)))
    }

    @Test
    fun `candidates depend on orientation`() {
        assertEquals(listOf(0, 180), OrientationChoice.candidates(portrait = true))
        assertEquals(listOf(0, 90, 180, 270), OrientationChoice.candidates(portrait = false))
    }
}
