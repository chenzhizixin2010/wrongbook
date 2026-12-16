package com.chenzixin.wrongbook.data.ocr

import android.graphics.Bitmap
import com.chenzixin.wrongbook.core.ImageUtils.rotated
import com.chenzixin.wrongbook.core.ImageUtils.scaledToMaxSide
import com.chenzixin.wrongbook.domain.scan.OrientationChoice
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 自动摆正：横着拍的照片先转正，再交给 OCR。
 *
 * 判据：候选方向上分别跑一遍低分辨率**本地** OCR，有效字符最多的方向为正；
 * 但必须比 0° 明显更好才会转（判定规则见 [OrientationChoice]），拿不准保持原样。
 *
 * 探针永远走 [RoutingOcrEngine.recognizeLocal]：方向探测会跑 2~4 次识别，
 * 如果选了 GLM-OCR 就去打云端，用户会为一个「看不见」的判断付 4 次钱。
 */
@Singleton
class OcrOrienter @Inject constructor(
    private val ocr: RoutingOcrEngine,
) {

    /** 打分用的缩略图长边；太小会把小字糊掉，太大又慢。 */
    private val probeSide = 1200

    suspend fun upright(bitmap: Bitmap): Bitmap {
        val portrait = bitmap.width <= bitmap.height
        val candidates = OrientationChoice.candidates(portrait)
        val small = if (maxOf(bitmap.width, bitmap.height) > probeSide) {
            bitmap.scaledToMaxSide(probeSide)
        } else {
            bitmap
        }

        val scores = mutableMapOf<Int, Int>()
        candidates.forEach { deg ->
            val rotated = if (deg == 0) small else small.rotated(deg.toFloat())
            val score = runCatching {
                ocr.recognizeLocal(rotated).lines.sumOf { line -> line.text.count { it.isLetterOrDigit() } }
            }.getOrDefault(0)
            if (rotated !== small) rotated.recycle()
            scores[deg] = score
        }

        val bestDeg = OrientationChoice.choose(portrait, scores)
        if (small !== bitmap) small.recycle()
        return if (bestDeg == 0) bitmap else bitmap.rotated(bestDeg.toFloat())
    }
}
