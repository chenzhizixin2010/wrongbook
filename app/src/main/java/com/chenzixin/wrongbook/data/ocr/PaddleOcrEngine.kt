package com.chenzixin.wrongbook.data.ocr

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.graphics.Bitmap
import com.chenzixin.wrongbook.di.IoDispatcher
import com.chenzixin.wrongbook.domain.ocr.PpOcrMath
import com.chenzixin.wrongbook.domain.scan.OcrLine
import com.chenzixin.wrongbook.domain.scan.OcrLineCleaner
import com.chenzixin.wrongbook.domain.scan.OcrResult
import java.nio.FloatBuffer
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

/**
 * PaddleOCR（PP-OCRv4）本地推理：DB 检测 + CTC 识别。
 *
 * 只在用户于设置里选了「PaddleOCR」并且模型已下载时才被路由到；
 * 模型缺失时上层会回退 ML Kit，这里不做静默降级。
 *
 * 用 ONNX Runtime mobile（6.9MB，纯 CPU）而不是 Paddle-Lite：后者不在 Maven 上，
 * 只能手工塞 .so，反而更难维护（见 DECISIONS D65）。
 */
@Singleton
class PaddleOcrEngine @Inject constructor(
    private val store: PpOcrModelStore,
    @IoDispatcher private val io: CoroutineDispatcher,
) : OcrEngine {

    private var env: OrtEnvironment? = null
    private var det: OrtSession? = null
    private var rec: OrtSession? = null
    private var dict: List<String>? = null

    fun isReady(): Boolean = store.status().ready

    override suspend fun recognize(bitmap: Bitmap): OcrResult = withContext(io) {
        val sessions = ensureSessions()
            ?: return@withContext OcrResult(bitmap.width, bitmap.height, emptyList())
        val words = dict ?: return@withContext OcrResult(bitmap.width, bitmap.height, emptyList())

        val boxes = detect(sessions.first, bitmap)
        if (boxes.isEmpty()) return@withContext OcrResult(bitmap.width, bitmap.height, emptyList())

        val lines = boxes.mapNotNull { box ->
            val text = recognizeBox(sessions.second, bitmap, box, words)
            if (text.isBlank()) return@mapNotNull null
            OcrLine(
                text = text,
                left = box.left,
                top = box.top,
                right = box.right,
                bottom = box.bottom,
                confidence = 0.75f,
            )
        }
        OcrResult(
            imageWidth = bitmap.width,
            imageHeight = bitmap.height,
            lines = OcrLineCleaner.clean(lines),
        )
    }

    // ---------------------------------------------------------------- 检测

    private fun detect(session: OrtSession, bitmap: Bitmap): List<PpOcrMath.Box> {
        val sized = PpOcrMath.detSize(bitmap.width, bitmap.height)
        // 必须精确缩到 sized.width × sized.height（32 的倍数），不能用 maxSide 那种"长边贴合"
        val scaled = if (sized.width == bitmap.width && sized.height == bitmap.height) {
            bitmap
        } else {
            Bitmap.createScaledBitmap(bitmap, sized.width, sized.height, true)
        }
        val input = toNchw(scaled, sized.width, sized.height, detNormalize = true)
        if (scaled !== bitmap) scaled.recycle()
        val envRef = env ?: return emptyList()

        OnnxTensor.createTensor(envRef, FloatBuffer.wrap(input), longArrayOf(1, 3, sized.height.toLong(), sized.width.toLong()))
            .use { tensor ->
                session.run(mapOf(session.inputNames.first() to tensor)).use { result ->
                    val out = result.get(0) as? OnnxTensor ?: return emptyList()
                    val prob = FloatArray(sized.width * sized.height)
                    out.floatBuffer.get(prob)
                    val boxes = PpOcrMath.findBoxes(prob, sized.width, sized.height)
                    return PpOcrMath.readingOrder(
                        boxes
                            .map { PpOcrMath.unclip(it) }
                            .map { PpOcrMath.toOriginal(it, sized, bitmap.width, bitmap.height) }
                            .filter { it.width >= 4f && it.height >= 4f },
                    )
                }
            }
    }

    // ---------------------------------------------------------------- 识别

    private fun recognizeBox(
        session: OrtSession,
        bitmap: Bitmap,
        box: PpOcrMath.Box,
        dict: List<String>,
    ): String {
        val left = box.left.toInt().coerceIn(0, bitmap.width - 1)
        val top = box.top.toInt().coerceIn(0, bitmap.height - 1)
        val right = box.right.toInt().coerceIn(left + 1, bitmap.width)
        val bottom = box.bottom.toInt().coerceIn(top + 1, bitmap.height)
        val crop = runCatching { Bitmap.createBitmap(bitmap, left, top, right - left, bottom - top) }
            .getOrNull() ?: return ""

        val sized = PpOcrMath.recSize(crop.width, crop.height)
        val resized = if (sized.width == crop.width && sized.height == crop.height) {
            crop
        } else {
            Bitmap.createScaledBitmap(crop, sized.width, sized.height, true)
        }
        val input = toNchw(resized, sized.width, sized.height, detNormalize = false)
        if (resized !== crop) resized.recycle()
        if (crop !== bitmap) crop.recycle()

        val envRef = env ?: return ""
        OnnxTensor.createTensor(
            envRef,
            FloatBuffer.wrap(input),
            longArrayOf(1, 3, sized.height.toLong(), sized.width.toLong()),
        ).use { tensor ->
            session.run(mapOf(session.inputNames.first() to tensor)).use { result ->
                val out = result.get(0) as? OnnxTensor ?: return ""
                val buffer = out.floatBuffer
                val total = buffer.remaining()
                val classes = dict.size + 2 // blank + 字表 + 空格
                if (classes <= 2 || total % classes != 0) return ""
                val steps = total / classes
                val argmax = IntArray(steps)
                val row = FloatArray(classes)
                for (t in 0 until steps) {
                    buffer.position(t * classes)
                    buffer.get(row)
                    var best = 0
                    var bestScore = row[0]
                    for (c in 1 until classes) {
                        if (row[c] > bestScore) {
                            bestScore = row[c]
                            best = c
                        }
                    }
                    argmax[t] = best
                }
                return PpOcrMath.ctcDecode(argmax, dict)
            }
        }
    }

    // ---------------------------------------------------------------- 预处理

    /**
     * Bitmap → NCHW FloatArray。
     *
     * 检测按 PaddleOCR 的 ImageNet 均值方差归一化（RGB），识别按 (x/255-0.5)/0.5 归一到 [-1,1]。
     */
    private fun toNchw(bitmap: Bitmap, width: Int, height: Int, detNormalize: Boolean): FloatArray {
        val pixels = IntArray(width * height)
        bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
        val plane = width * height
        val data = FloatArray(plane * 3)
        val meanR = 0.485f
        val meanG = 0.456f
        val meanB = 0.406f
        val stdR = 0.229f
        val stdG = 0.224f
        val stdB = 0.225f
        for (i in 0 until plane) {
            val p = pixels[i]
            val r = ((p shr 16) and 0xFF) / 255f
            val g = ((p shr 8) and 0xFF) / 255f
            val b = (p and 0xFF) / 255f
            if (detNormalize) {
                data[i] = (r - meanR) / stdR
                data[plane + i] = (g - meanG) / stdG
                data[plane * 2 + i] = (b - meanB) / stdB
            } else {
                data[i] = (r - 0.5f) / 0.5f
                data[plane + i] = (g - 0.5f) / 0.5f
                data[plane * 2 + i] = (b - 0.5f) / 0.5f
            }
        }
        return data
    }

    private fun ensureSessions(): Pair<OrtSession, OrtSession>? {
        det?.let { d -> rec?.let { r -> if (dict != null) return d to r } }
        if (!store.status().ready) return null
        return runCatching {
            val environment = env ?: OrtEnvironment.getEnvironment().also { env = it }
            val options = OrtSession.SessionOptions().apply { setIntraOpNumThreads(4) }
            det = environment.createSession(store.fileOf(PpOcrModelStore.Asset.DET).absolutePath, options)
            rec = environment.createSession(store.fileOf(PpOcrModelStore.Asset.REC).absolutePath, options)
            dict = store.loadDict()
            det!! to rec!!
        }.getOrNull()
    }
}
