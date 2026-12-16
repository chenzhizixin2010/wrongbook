package com.chenzixin.wrongbook.domain.ocr

import com.chenzixin.wrongbook.domain.scan.OcrLine
import com.chenzixin.wrongbook.domain.scan.OcrLineCleaner
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * GLM-OCR（智谱 `layout_parsing`）响应解析：纯函数，JVM 可测。
 *
 * 接口返回 `layout_details: [[LayoutDetail...], ...]`（按页分组），每个元素带
 * `label`（text / formula / table / image）、`bbox_2d`（归一化 0..1）和 `content`。
 * 这里把它们转成我们的 [OcrLine]（像素坐标），交给现有 `QuestionSegmenter` 切题：
 * - `text`：块内按行再拆开，题号锚点才能被识别出来；
 * - `formula`：LaTeX 包成 `$$...$$`，后续 Markdown 渲染直接可用；
 * - `table`：HTML 转成纯文本；
 * - `image`：跳过。
 *
 * 如果服务端只给了 `md_results` 没给 `layout_details`，退化成「按行等分整页」，
 * 至少题号锚点还能切题。
 */
object GlmOcrParser {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    fun parse(body: String, imageWidth: Int, imageHeight: Int): List<OcrLine> {
        if (imageWidth <= 0 || imageHeight <= 0) return emptyList()
        val root = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull()
            ?: return emptyList()
        val layout = fromLayout(root, imageWidth, imageHeight)
        if (layout.isNotEmpty()) return OcrLineCleaner.clean(layout)
        return OcrLineCleaner.clean(fromMarkdown(root, imageWidth, imageHeight))
    }

    /** 从错误响应里取 `error.message`（取不到返回 null，由调用方拼 HTTP 状态码）。 */
    fun errorMessage(body: String): String? {
        val root = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull() ?: return null
        val nested = root["error"]?.let { runCatching { it.jsonObject }.getOrNull() }
        val nestedMessage = nested?.get("message")?.let { runCatching { it.jsonPrimitive.contentOrNull }.getOrNull() }
        if (!nestedMessage.isNullOrBlank()) return nestedMessage
        return root["message"]?.let { runCatching { it.jsonPrimitive.contentOrNull }.getOrNull() }
            ?.takeIf { it.isNotBlank() }
    }

    private fun fromLayout(root: JsonObject, w: Int, h: Int): List<OcrLine> {
        val pages = root["layout_details"]?.let { runCatching { it.jsonArray }.getOrNull() } ?: return emptyList()
        val page = pages.firstOrNull()?.let { runCatching { it.jsonArray }.getOrNull() } ?: return emptyList()
        val out = mutableListOf<OcrLine>()
        page.forEach { element ->
            val obj = runCatching { element.jsonObject }.getOrNull() ?: return@forEach
            val label = obj["label"].stringOrNull().orEmpty()
            if (label == "image") return@forEach
            val content = obj["content"].stringOrNull()?.trim().orEmpty()
            if (content.isEmpty()) return@forEach
            val box = obj["bbox_2d"].floatBox() ?: return@forEach
            val left = box[0].coerceIn(0f, 1f) * w
            val top = box[1].coerceIn(0f, 1f) * h
            val right = box[2].coerceIn(0f, 1f) * w
            val bottom = box[3].coerceIn(0f, 1f) * h
            if (right - left < 1f || bottom - top < 1f) return@forEach

            when (label) {
                "formula" -> out += OcrLine(
                    text = normalizeFormula(content),
                    left = left, top = top, right = right, bottom = bottom, confidence = 0.9f,
                )
                "table" -> out += OcrLine(
                    text = htmlToText(content),
                    left = left, top = top, right = right, bottom = bottom, confidence = 0.85f,
                )
                else -> {
                    // text 块按行拆：块里可能包含好几道带题号的题
                    val parts = content.lines().map { it.trim() }.filter { it.isNotEmpty() }
                    if (parts.size <= 1) {
                        out += OcrLine(
                            text = content,
                            left = left, top = top, right = right, bottom = bottom, confidence = 0.9f,
                        )
                    } else {
                        val lineHeight = (bottom - top) / parts.size
                        parts.forEachIndexed { index, line ->
                            val lineTop = top + lineHeight * index
                            out += OcrLine(
                                text = line,
                                left = left,
                                top = lineTop,
                                right = right,
                                bottom = lineTop + lineHeight,
                                confidence = 0.9f,
                            )
                        }
                    }
                }
            }
        }
        return out.sortedWith(compareBy({ it.top }, { it.left }))
    }

    private fun fromMarkdown(root: JsonObject, w: Int, h: Int): List<OcrLine> {
        val md = root["md_results"].stringOrNull()?.trim().orEmpty()
        if (md.isEmpty()) return emptyList()
        val parts = md.lines().map { it.trim() }.filter { it.isNotEmpty() }
        if (parts.isEmpty()) return emptyList()
        val lineHeight = h.toFloat() / parts.size
        return parts.mapIndexed { index, line ->
            OcrLine(
                text = line,
                left = 0f,
                top = lineHeight * index,
                right = w.toFloat(),
                bottom = lineHeight * (index + 1),
                confidence = 0.6f,
            )
        }
    }

    private fun normalizeFormula(raw: String): String {
        val s = raw.trim()
        if (s.startsWith("$$") || s.startsWith("$") || s.startsWith("\\(") || s.startsWith("\\[")) return s
        return "\$\$$s\$\$"
    }

    private fun htmlToText(html: String): String = html
        .replace(Regex("(?i)<br\\s*/?>"), "\n")
        .replace(Regex("(?i)</(p|div|tr|li|h[1-6])>"), "\n")
        .replace(Regex("(?i)</t[dh]>"), "\t")
        .replace(Regex("<[^>]+>"), "")
        .replace("&nbsp;", " ")
        .replace("&amp;", "&")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace(Regex("[ \\t]+"), " ")
        .replace(Regex("\\n{3,}"), "\n\n")
        .trim()

    private fun JsonElement?.stringOrNull(): String? =
        this?.let { runCatching { it.jsonPrimitive.contentOrNull }.getOrNull() }

    private fun JsonElement?.floatBox(): FloatArray? {
        val arr = this?.let { runCatching { it.jsonArray }.getOrNull() } ?: return null
        if (arr.size < 4) return null
        val values = FloatArray(4)
        for (i in 0 until 4) {
            values[i] = arr[i].let { runCatching { it.jsonPrimitive.doubleOrNull }.getOrNull() }?.toFloat()
                ?: return null
        }
        return values
    }
}
