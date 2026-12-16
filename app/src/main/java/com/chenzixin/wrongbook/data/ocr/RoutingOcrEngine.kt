package com.chenzixin.wrongbook.data.ocr

import android.graphics.Bitmap
import com.chenzixin.wrongbook.data.prefs.AppPrefs
import com.chenzixin.wrongbook.data.prefs.OcrEngineKind
import com.chenzixin.wrongbook.di.IoDispatcher
import com.chenzixin.wrongbook.domain.scan.OcrResult
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/**
 * 按设置把识别请求路由到 ML Kit / PaddleOCR / GLM-OCR。
 *
 * 兜底规则：选中的引擎不可用（模型没下载、Key 没填、调用失败、返回为空）→ 自动回退本地 ML Kit，
 * 保证「扫描入库」这条核心链路在任何配置下都不会因为缺模型/网络而不可用；
 * 同时把「实际用了哪个引擎、为什么回退」封装在 [OcrOutcome] 里，由 UI 明确告诉用户。
 *
 * 特别注意：[recognizeLocal] 永远不碰云端。方向探测、图片维护这类“后台重复调用”只能用本地引擎，
 * 否则选一次 GLM-OCR 就会在用户不知情时产生多次计费调用。
 */
@Singleton
class RoutingOcrEngine @Inject constructor(
    private val mlKit: MlKitOcrEngine,
    private val paddle: PaddleOcrEngine,
    private val glm: GlmOcrEngine,
    private val prefs: AppPrefs,
    @IoDispatcher private val io: CoroutineDispatcher,
) : OcrEngine {

    /** 一次识别实际用了什么：引擎标签、是否云端、回退原因。 */
    data class OcrOutcome(
        val result: OcrResult,
        val label: String,
        val cloud: Boolean,
        val notice: String? = null,
    )

    override suspend fun recognize(bitmap: Bitmap): OcrResult = recognizeWithInfo(bitmap).result

    /** 带来源说明的识别：扫描页用这个，把「到底走没走云端」如实显示出来。 */
    suspend fun recognizeWithInfo(bitmap: Bitmap): OcrOutcome = withContext(io) {
        val kind = runCatching { prefs.ocrEngine.first() }.getOrDefault(OcrEngineKind.MLKIT)
        when (kind) {
            OcrEngineKind.MLKIT -> OcrOutcome(
                result = mlKit.recognize(bitmap),
                label = "本地 · ML Kit",
                cloud = false,
            )

            OcrEngineKind.PADDLE -> {
                if (paddle.isReady()) {
                    val result = runCatching { paddle.recognize(bitmap) }.getOrNull()
                    if (result != null && result.lines.isNotEmpty()) {
                        OcrOutcome(result, "本地 · PaddleOCR", cloud = false)
                    } else {
                        val fallback = mlKit.recognize(bitmap)
                        OcrOutcome(
                            result = fallback,
                            label = "本地 · ML Kit",
                            cloud = false,
                            notice = "PaddleOCR 识别失败或没有结果，本次已改用 ML Kit。",
                        )
                    }
                } else {
                    val fallback = mlKit.recognize(bitmap)
                    OcrOutcome(
                        result = fallback,
                        label = "本地 · ML Kit",
                        cloud = false,
                        notice = "PaddleOCR 模型还没下载，本次用本地 ML Kit 识别。",
                    )
                }
            }

            OcrEngineKind.GLM -> {
                if (!glm.isReady()) {
                    val fallback = mlKit.recognize(bitmap)
                    OcrOutcome(
                        result = fallback,
                        label = "本地 · ML Kit",
                        cloud = false,
                        notice = "GLM-OCR 还没填 API Key，本次用本地 ML Kit 识别。",
                    )
                } else {
                    val attempt = runCatching { glm.recognize(bitmap) }
                    val cloudResult = attempt.getOrNull()
                    if (cloudResult != null && cloudResult.lines.isNotEmpty()) {
                        OcrOutcome(cloudResult, "云端 · GLM-OCR", cloud = true)
                    } else {
                        val reason = attempt.exceptionOrNull()?.message ?: "没有返回识别结果"
                        val fallback = mlKit.recognize(bitmap)
                        OcrOutcome(
                            result = fallback,
                            label = "本地 · ML Kit",
                            cloud = false,
                            notice = "GLM-OCR 识别失败：$reason。已改用本地 ML Kit。",
                        )
                    }
                }
            }
        }
    }

    /**
     * 只用本地引擎（ML Kit / 已下载的 PaddleOCR），永不调用云端。
     * 方向探测、老图维护、答案图摆正都走这里；用户选择「本次仅本地」时也走这里。
     */
    suspend fun recognizeLocalOutcome(bitmap: Bitmap): OcrOutcome = withContext(io) {
        val kind = runCatching { prefs.ocrEngine.first() }.getOrDefault(OcrEngineKind.MLKIT)
        if (kind == OcrEngineKind.PADDLE && paddle.isReady()) {
            val result = runCatching { paddle.recognize(bitmap) }.getOrNull()
            if (result != null && result.lines.isNotEmpty()) {
                return@withContext OcrOutcome(result, "本地 · PaddleOCR", cloud = false)
            }
        }
        OcrOutcome(mlKit.recognize(bitmap), "本地 · ML Kit", cloud = false)
    }

    suspend fun recognizeLocal(bitmap: Bitmap): OcrResult = recognizeLocalOutcome(bitmap).result

    /** 当前设置下「下一次识别」实际会用的引擎（UI 提示用）。 */
    suspend fun activeLabel(): String = withContext(io) {
        val kind = runCatching { prefs.ocrEngine.first() }.getOrDefault(OcrEngineKind.MLKIT)
        when {
            kind == OcrEngineKind.MLKIT -> "本地 · ML Kit"
            kind == OcrEngineKind.PADDLE -> if (paddle.isReady()) "本地 · PaddleOCR" else "本地 · ML Kit（PaddleOCR 模型未下载）"
            glm.isReady() -> "云端 · GLM-OCR（可能产生 API 费用）"
            else -> "本地 · ML Kit（GLM-OCR 未配置 Key）"
        }
    }
}
