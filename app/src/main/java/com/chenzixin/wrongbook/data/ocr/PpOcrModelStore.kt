package com.chenzixin.wrongbook.data.ocr

import android.content.Context
import com.chenzixin.wrongbook.core.WbResult
import com.chenzixin.wrongbook.di.IoDispatcher
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * PaddleOCR（PP-OCRv4）模型文件管理：按需下载、校验、删除。
 *
 * 为什么下载而不是内置：det 4.5MB + rec 10.4MB + 字表 66KB，内置会让 APK 再涨 15MB，
 * 而这个引擎是**可选项**（默认还是 ML Kit）。
 *
 * 为什么用 hf-mirror：官方 huggingface.co 在国内基本连不上，hf-mirror.com 是它的公开只读镜像；
 * 连不上时再退回官方域名（海外用户走这条）。
 * 模型来源：`SWHL/RapidOCR`（PP-OCRv4 ONNX 导出）与 `deepghs/paddleocr`（字表），均为 PaddleOCR 官方权重的再分发。
 */
@Singleton
class PpOcrModelStore @Inject constructor(
    @ApplicationContext private val context: Context,
    private val client: OkHttpClient,
    @IoDispatcher private val io: CoroutineDispatcher,
) {

    enum class Asset(
        val fileName: String,
        val label: String,
        val path: String,
        val minBytes: Long,
    ) {
        DET(
            fileName = "ch_PP-OCRv4_det.onnx",
            label = "检测模型 4.5MB",
            path = "SWHL/RapidOCR/resolve/main/PP-OCRv4/ch_PP-OCRv4_det_infer.onnx",
            minBytes = 1_000_000,
        ),
        REC(
            fileName = "ch_PP-OCRv4_rec.onnx",
            label = "识别模型 10.4MB",
            path = "SWHL/RapidOCR/resolve/main/PP-OCRv4/ch_PP-OCRv4_rec_infer.onnx",
            minBytes = 3_000_000,
        ),
        DICT(
            fileName = "ppocr_keys_v1.txt",
            label = "字表 66KB",
            path = "deepghs/paddleocr/resolve/main/rec/ch_PP-OCRv4_rec/dict.txt",
            minBytes = 20_000,
        ),
    }

    data class Status(
        val ready: Boolean,
        val bytes: Long,
        val missing: List<String>,
    )

    fun status(): Status {
        val dir = dir()
        val missing = Asset.entries.filter { !isValid(File(dir, it.fileName), it) }.map { it.label }
        val bytes = Asset.entries.sumOf { File(dir, it.fileName).length() }
        return Status(ready = missing.isEmpty(), bytes = bytes, missing = missing)
    }

    fun fileOf(asset: Asset): File = File(dir(), asset.fileName)

    /** 字表：一行一个字。 */
    fun loadDict(): List<String>? {
        val file = fileOf(Asset.DICT)
        if (!file.exists()) return null
        return runCatching {
            file.readLines(Charsets.UTF_8)
                .map { it.trimEnd('\r', '\n') }
                .filter { it.isNotEmpty() }
        }.getOrNull()?.takeIf { it.size > 100 }
    }

    fun deleteAll(): Boolean = runCatching {
        dir().listFiles()?.forEach { it.delete() }
        true
    }.getOrDefault(false)

    /**
     * 下载缺失的文件。任何一个失败就返回 Err，并把已下载的部分留着（下次只补缺的）。
     */
    suspend fun download(
        onProgress: (done: Int, total: Int, label: String) -> Unit = { _, _, _ -> },
    ): WbResult<Unit> = withContext(io) {
        val pending = Asset.entries.filter { !isValid(fileOf(it), it) }
        if (pending.isEmpty()) return@withContext WbResult.Ok(Unit)
        val total = pending.size

        pending.forEachIndexed { index, asset ->
            onProgress(index, total, "下载${asset.label}…")
            if (!fetch(asset)) {
                return@withContext WbResult.Err(
                    "下载${asset.label}失败：网络不通或被镜像站限流，稍后重试（已下载的会保留）",
                )
            }
        }
        onProgress(total, total, "完成")
        WbResult.Ok(Unit)
    }

    private fun fetch(asset: Asset): Boolean {
        val target = fileOf(asset)
        val part = File(target.parentFile, "${target.name}.part")
        val bases = listOf("https://hf-mirror.com/", "https://huggingface.co/")

        for (base in bases) {
            val ok = runCatching {
                val request = Request.Builder()
                    .url(base + asset.path)
                    .header("User-Agent", "Errata-Android")
                    .build()
                client.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) return@use false
                    response.body.byteStream().use { input ->
                        part.outputStream().use { out -> input.copyTo(out, 64 * 1024) }
                    }
                    true
                }
            }.getOrDefault(false)

            if (!ok || !isValid(part, asset)) {
                runCatching { part.delete() }
                continue
            }
            target.delete()
            if (part.renameTo(target)) return true
            val copied = runCatching {
                part.copyTo(target, overwrite = true)
                true
            }.getOrDefault(false)
            runCatching { part.delete() }
            if (copied) return true
        }
        return false
    }

    private fun isValid(file: File, asset: Asset): Boolean =
        file.isFile && file.length() >= asset.minBytes

    private fun dir(): File = File(context.filesDir, "ocr/ppocr").apply { if (!exists()) mkdirs() }
}
