package com.chenzixin.wrongbook.data.ocr

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import com.chenzixin.wrongbook.core.ImageUtils.toBase64Jpeg
import com.chenzixin.wrongbook.core.WbResult
import com.chenzixin.wrongbook.di.IoDispatcher
import com.chenzixin.wrongbook.domain.ocr.GlmOcrParser
import com.chenzixin.wrongbook.domain.scan.OcrResult
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response

/**
 * 智谱 GLM-OCR（云端文档解析）。
 *
 * 接口：`POST https://open.bigmodel.cn/api/paas/v4/layout_parsing`
 * body：`{ "model": "glm-ocr", "file": "data:image/jpeg;base64,..." }`
 * 返回：`layout_details`（文本/公式/表格块 + 归一化 bbox）与 `md_results`。
 *
 * 注意：
 * - 这是付费接口，**只由用户显式选择 GLM-OCR 后才会调用**；
 *   方向探测、重新处理图片等后台维护一律走本地引擎，不会偷偷花钱。
 * - 识别失败抛异常，由 [RoutingOcrEngine] 统一回退本地 ML Kit 并把原因告诉用户。
 * - Key 只从 [GlmOcrKeyStore] 取，不进日志、不进异常文案。
 */
@Singleton
class GlmOcrEngine @Inject constructor(
    private val client: OkHttpClient,
    private val keyStore: GlmOcrKeyStore,
    @IoDispatcher private val io: CoroutineDispatcher,
) : OcrEngine {

    private val slowClient: OkHttpClient by lazy {
        client.newBuilder()
            .readTimeout(240, TimeUnit.SECONDS)
            .writeTimeout(120, TimeUnit.SECONDS)
            .build()
    }

    /** 是否已经保存了可用的 Key。 */
    suspend fun isReady(): Boolean = runCatching { keyStore.key() != null }.getOrDefault(false)

    override suspend fun recognize(bitmap: Bitmap): OcrResult = withContext(io) {
        val key = keyStore.key()
            ?: throw IllegalStateException("未配置 GLM-OCR API Key（设置 → OCR 引擎）")
        if (bitmap.width <= 0 || bitmap.height <= 0) {
            throw IllegalStateException("图片为空，无法识别")
        }
        val dataUri = "data:image/jpeg;base64," + bitmap.toBase64Jpeg(maxSide = 1600, quality = 88)
        val payload = buildJsonObject {
            put("model", MODEL)
            put("file", dataUri)
        }.toString()
        val body = payload.toRequestBody(JSON_MEDIA)

        // 智谱的示例里 Authorization 直接放 Key；部分网关只认 Bearer。
        // 先按示例发，鉴权失败再换 Bearer 重试一次。
        var response = execute(key, body)
        var text = response.use { it.body?.string().orEmpty() }
        if (response.code == 401 || response.code == 403 || (response.code == 400 && looksLikeAuthError(text))) {
            response = execute("Bearer $key", body)
            text = response.use { it.body?.string().orEmpty() }
        }
        val code = response.code
        if (code !in 200..299) {
            val detail = GlmOcrParser.errorMessage(text)
            throw IllegalStateException(
                when {
                    code == 401 || code == 403 -> "API Key 无效或没有权限（HTTP $code）"
                    detail != null -> "$detail（HTTP $code）"
                    else -> "HTTP $code"
                },
            )
        }
        val lines = GlmOcrParser.parse(text, bitmap.width, bitmap.height)
        if (lines.isEmpty()) throw IllegalStateException("模型没有返回识别结果")
        OcrResult(imageWidth = bitmap.width, imageHeight = bitmap.height, lines = lines)
    }

    /**
     * 连通性自检：画一张只有「测试 123」的小图，真调一次接口。
     *
     * 会消耗一次调用（金额极小），所以按钮文案里写清楚会上传一张小图。
     */
    suspend fun selfTest(): WbResult<String> {
        if (!isReady()) return WbResult.Err("还没有填写 GLM-OCR API Key")
        return runCatching {
            val bitmap = Bitmap.createBitmap(320, 120, Bitmap.Config.ARGB_8888)
            try {
                val canvas = Canvas(bitmap)
                canvas.drawColor(Color.WHITE)
                val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.BLACK
                    textSize = 48f
                }
                canvas.drawText("测试 123", 28f, 78f, paint)
                val result = recognize(bitmap)
                val text = result.lines.joinToString(" ") { it.text }.trim()
                if (text.isEmpty()) WbResult.Err("接口调用成功，但没有识别到文字")
                else WbResult.Ok("可用，识别结果：${text.take(24)}")
            } finally {
                bitmap.recycle()
            }
        }.getOrElse { WbResult.Err(it.message ?: "测试失败") }
    }

    private fun execute(authorization: String, body: RequestBody): Response {
        val request = Request.Builder()
            .url(ENDPOINT)
            .header("Authorization", authorization)
            .header("Content-Type", "application/json")
            .post(body)
            .build()
        return slowClient.newCall(request).execute()
    }

    private fun looksLikeAuthError(body: String): Boolean {
        val text = body.lowercase()
        return "authorization" in text || "api key" in text || "api_key" in text || "token" in text
    }

    private companion object {
        const val ENDPOINT = "https://open.bigmodel.cn/api/paas/v4/layout_parsing"
        const val MODEL = "glm-ocr"
        val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
    }
}
