package com.chenzixin.wrongbook.domain.ocr

/**
 * PP-OCR（PaddleOCR）的纯计算部分：尺寸规划、检测框解码、CTC 解码。
 *
 * 抽出来是为了能在 JVM 上单测——模型推理本身必须在设备上用 ONNX Runtime 跑，
 * 但「图缩到多大、概率图怎么变框、时间步怎么变文字」全是确定性数学，不该靠肉眼验。
 *
 * 参考 PP-OCR 官方实现：
 * - 检测（DB）：输入缩到 32 的倍数、最长边 ≤ 960；概率图阈值 0.3；
 *   框按 `distance = area * ratio / perimeter` 外扩（ratio 1.6）
 * - 识别（CTC）：输入高 48；字表 index 0 是 blank，末尾 index 是空格
 */
object PpOcrMath {

    const val DET_MAX_SIDE = 960
    const val DET_STEP = 32
    const val REC_HEIGHT = 48
    const val REC_MAX_WIDTH = 320
    const val DET_THRESHOLD = 0.3f
    const val UNCLIP_RATIO = 1.6f

    /** 缩放结果：实际尺寸 + 两个方向的比例（用于把框映射回原图）。 */
    data class Sized(val width: Int, val height: Int, val scaleX: Float, val scaleY: Float)

    /**
     * 检测输入尺寸：等比缩到最长边 ≤ [maxSide]，再向上取整到 [step] 的倍数。
     *
     * 向上取整而不是向下：向下会把 33 缩成 32，边缘一行像素直接被丢掉。
     */
    fun detSize(
        width: Int,
        height: Int,
        maxSide: Int = DET_MAX_SIDE,
        step: Int = DET_STEP,
    ): Sized {
        if (width <= 0 || height <= 0) return Sized(step, step, 1f, 1f)
        val longest = maxOf(width, height)
        val ratio = if (longest > maxSide) maxSide.toFloat() / longest else 1f
        val rawW = (width * ratio).toInt().coerceAtLeast(1)
        val rawH = (height * ratio).toInt().coerceAtLeast(1)
        val w = ceilTo(rawW, step)
        val h = ceilTo(rawH, step)
        return Sized(w, h, w.toFloat() / width, h.toFloat() / height)
    }

    /** 识别输入尺寸：高固定 [height]，宽按比例、不超过 [maxWidth]，至少 16。 */
    fun recSize(
        width: Int,
        height: Int,
        height2: Int = REC_HEIGHT,
        maxWidth: Int = REC_MAX_WIDTH,
    ): Sized {
        if (width <= 0 || height <= 0) return Sized(16, height2, 1f, 1f)
        val ratio = height2.toFloat() / height
        val rawW = (width * ratio).toInt().coerceIn(16, maxWidth)
        return Sized(rawW, height2, rawW.toFloat() / width, height2.toFloat() / height)
    }

    private fun ceilTo(value: Int, step: Int): Int =
        ((value + step - 1) / step) * step

    data class Box(
        val left: Float,
        val top: Float,
        val right: Float,
        val bottom: Float,
    ) {
        val width: Float get() = (right - left).coerceAtLeast(0f)
        val height: Float get() = (bottom - top).coerceAtLeast(0f)
        val area: Float get() = width * height
        val perimeter: Float get() = 2f * (width + height)
    }

    /**
     * 概率图 → 文本框。
     *
     * 用连通域而不是轮廓检测：DB 的输出去掉阈值就是一堆粘连的笔画，
     * 连通域对「一行字」足够，且实现只有几十行、可测。
     */
    fun findBoxes(
        prob: FloatArray,
        width: Int,
        height: Int,
        threshold: Float = DET_THRESHOLD,
        minPixels: Int = 12,
    ): List<Box> {
        if (width <= 0 || height <= 0 || prob.size < width * height) return emptyList()
        val visited = BooleanArray(width * height)
        val queue = IntArray(width * height)
        val boxes = mutableListOf<Box>()

        for (start in 0 until width * height) {
            if (visited[start] || prob[start] < threshold) continue
            var head = 0
            var tail = 0
            queue[tail++] = start
            visited[start] = true
            var minX = width
            var maxX = -1
            var minY = height
            var maxY = -1
            var count = 0

            while (head < tail) {
                val idx = queue[head++]
                val x = idx % width
                val y = idx / width
                if (x < minX) minX = x
                if (x > maxX) maxX = x
                if (y < minY) minY = y
                if (y > maxY) maxY = y
                count++

                if (x > 0) {
                    val n = idx - 1
                    if (!visited[n] && prob[n] >= threshold) { visited[n] = true; queue[tail++] = n }
                }
                if (x < width - 1) {
                    val n = idx + 1
                    if (!visited[n] && prob[n] >= threshold) { visited[n] = true; queue[tail++] = n }
                }
                if (y > 0) {
                    val n = idx - width
                    if (!visited[n] && prob[n] >= threshold) { visited[n] = true; queue[tail++] = n }
                }
                if (y < height - 1) {
                    val n = idx + width
                    if (!visited[n] && prob[n] >= threshold) { visited[n] = true; queue[tail++] = n }
                }
            }

            if (count >= minPixels) {
                boxes += Box(
                    left = minX.toFloat(),
                    top = minY.toFloat(),
                    right = (maxX + 1).toFloat(),
                    bottom = (maxY + 1).toFloat(),
                )
            }
        }
        return boxes
    }

    /** 按 PP-OCR 的公式外扩：distance = area * ratio / perimeter。 */
    fun unclip(box: Box, ratio: Float = UNCLIP_RATIO): Box {
        if (box.area <= 0f || box.perimeter <= 0f) return box
        val distance = box.area * ratio / box.perimeter
        return Box(
            left = box.left - distance,
            top = box.top - distance,
            right = box.right + distance,
            bottom = box.bottom + distance,
        )
    }

    /** 把检测图上的框映射回原图并收敛到边界内。 */
    fun toOriginal(box: Box, sized: Sized, imageWidth: Int, imageHeight: Int): Box {
        val l = (box.left / sized.scaleX).coerceIn(0f, imageWidth.toFloat())
        val t = (box.top / sized.scaleY).coerceIn(0f, imageHeight.toFloat())
        val r = (box.right / sized.scaleX).coerceIn(0f, imageWidth.toFloat())
        val b = (box.bottom / sized.scaleY).coerceIn(0f, imageHeight.toFloat())
        return Box(minOf(l, r), minOf(t, b), maxOf(l, r), maxOf(t, b))
    }

    /**
     * 阅读顺序：先按行（纵向中心靠近的算同一行），行内再按 x。
     *
     * 直接 sortBy(top, left) 在两栏排版上会把右栏第一行排到左栏第二行前面，
     * 所以先按 y 聚行，容差取框高的一半。
     */
    fun readingOrder(boxes: List<Box>): List<Box> {
        if (boxes.size <= 1) return boxes
        val sorted = boxes.sortedBy { it.top }
        val rows = mutableListOf<MutableList<Box>>()
        for (box in sorted) {
            val row = rows.lastOrNull()
            val rowBox = row?.firstOrNull()
            val sameRow = rowBox != null &&
                kotlin.math.abs(box.top - rowBox.top) <= maxOf(rowBox.height, box.height) * 0.5f
            if (sameRow) row!!.add(box) else rows.add(mutableListOf(box))
        }
        return rows.flatMap { it.sortedBy { b -> b.left } }
    }

    /**
     * CTC 贪心解码。
     *
     * 规则：跳过 blank(0)、跳过与前一个时间步相同的字符、其余映射到字表。
     * 字表约定：index 1 对应字表第 0 项；index == dict.size + 1 表示空格。
     */
    fun ctcDecode(argmax: IntArray, dict: List<String>): String {
        val sb = StringBuilder()
        var prev = -1
        for (idx in argmax) {
            if (idx == prev) continue
            prev = idx
            if (idx <= 0) continue
            when {
                idx <= dict.size -> sb.append(dict[idx - 1])
                idx == dict.size + 1 -> sb.append(' ')
            }
        }
        return sb.toString()
    }
}
