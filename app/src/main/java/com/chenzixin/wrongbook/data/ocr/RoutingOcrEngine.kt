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
 * 按设置把识别请求路由到 ML Kit 或 PaddleOCR。
 *
 * 兜底规则：选了 PaddleOCR 但模型还没下载 / 加载失败 → 自动用 ML Kit，
 * 保证「扫描入库」这条核心链路在任何配置下都不会因为缺模型而不可用。
 */
@Singleton
class RoutingOcrEngine @Inject constructor(
    private val mlKit: MlKitOcrEngine,
    private val paddle: PaddleOcrEngine,
    private val prefs: AppPrefs,
    @IoDispatcher private val io: CoroutineDispatcher,
) : OcrEngine {

    override suspend fun recognize(bitmap: Bitmap): OcrResult = withContext(io) {
        val kind = runCatching { prefs.ocrEngine.first() }.getOrDefault(OcrEngineKind.MLKIT)
        if (kind == OcrEngineKind.PADDLE && paddle.isReady()) {
            val result = runCatching { paddle.recognize(bitmap) }.getOrNull()
            if (result != null && result.lines.isNotEmpty()) return@withContext result
        }
        mlKit.recognize(bitmap)
    }

    /** 本次实际用哪个引擎（UI 提示用）。 */
    suspend fun activeLabel(): String = withContext(io) {
        val kind = runCatching { prefs.ocrEngine.first() }.getOrDefault(OcrEngineKind.MLKIT)
        when {
            kind != OcrEngineKind.PADDLE -> "ML Kit"
            paddle.isReady() -> "PaddleOCR"
            else -> "ML Kit（PaddleOCR 模型未下载）"
        }
    }
}
