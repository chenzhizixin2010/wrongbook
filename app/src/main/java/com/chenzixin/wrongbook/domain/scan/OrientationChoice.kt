package com.chenzixin.wrongbook.domain.scan

/**
 * 自动摆正的方向判定（纯函数，JVM 可测）。
 *
 * 0.14.0 的问题：只要某个旋转方向比 0° 多识别出一个字就转过去。
 * 实际使用中，正着的照片在 180° 下偶尔会“多读出”一点噪声，于是整张图被翻了过来，
 * 用户在框选页看到的就是「图片倒置」。
 *
 * 现在改成「证据充分才转」：
 * - 最高分必须 ≥ [MIN_GAIN_CHARS] 个有效字符；
 * - 且要比 0° 高出至少 [MIN_GAIN_RATIO] 倍（0° 本来就几乎读不出字时例外）。
 * 拿不准就保持 0°；用户还可以在拍照后的预览页点「旋转 90°」手动纠正。
 */
object OrientationChoice {

    /** 至少要多读出这么多字，才相信方向判断。 */
    const val MIN_GAIN_CHARS = 12

    /** 相比 0° 的提升倍数门槛。 */
    const val MIN_GAIN_RATIO = 1.25f

    /** 竖图只需要比较 0°/180°（横拍时相机已经给了 90° 的基准）；横图四个方向都比。 */
    fun candidates(portrait: Boolean): List<Int> =
        if (portrait) listOf(0, 180) else listOf(0, 90, 180, 270)

    fun choose(portrait: Boolean, scores: Map<Int, Int>): Int {
        val base = scores[0] ?: 0
        val best = candidates(portrait).maxByOrNull { scores[it] ?: 0 } ?: 0
        if (best == 0) return 0
        val bestScore = scores[best] ?: 0
        if (bestScore < MIN_GAIN_CHARS) return 0
        if (base > 0 && bestScore < base * MIN_GAIN_RATIO) return 0
        return best
    }
}
