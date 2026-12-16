package com.chenzixin.wrongbook.data.local

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.chenzixin.wrongbook.core.ImageUtils.cropToNormalized
import com.chenzixin.wrongbook.core.ImageUtils.toPaperClean
import com.chenzixin.wrongbook.core.ImageUtils.scaledToMaxSide
import com.chenzixin.wrongbook.core.ImageUtils.toWebp
import com.chenzixin.wrongbook.core.WbResult
import com.chenzixin.wrongbook.core.runCatchingWb
import com.chenzixin.wrongbook.di.IoDispatcher
import com.chenzixin.wrongbook.domain.scan.NormRect
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

/**
 * 题目图片落盘：
 * - 原题图：长边 ≤1600px、WebP 质量 82
 * - 缩略图：长边 200px
 * - 数据库只存相对 filesDir 的路径（换目录/换机迁移简单）
 */
@Singleton
class QuestionImageStore @Inject constructor(
    @ApplicationContext private val context: Context,
    @IoDispatcher private val io: CoroutineDispatcher,
) {

    data class SavedImage(val imagePath: String, val thumbPath: String)

    private val dir: File
        get() = File(context.filesDir, DIR_QUESTIONS).apply { if (!exists()) mkdirs() }

    suspend fun saveCrop(source: Bitmap, rect: NormRect): WbResult<SavedImage> = withContext(io) {
        runCatchingWb("图片保存失败") {
            val name = UUID.randomUUID().toString()
            val cropped = source.cropToNormalized(rect.left, rect.top, rect.right, rect.bottom)

            // 入库前提亮纸面：颜色保留，只把背景推到接近纯白
            val enhanced = cropped.toPaperClean()

            val full = enhanced.scaledToMaxSide(MAX_SIDE)
            val fullFile = File(dir, "$name.webp")
            fullFile.writeBytes(full.toWebp())

            val thumb = enhanced.scaledToMaxSide(THUMB_SIDE)
            val thumbFile = File(dir, "${name}_thumb.webp")
            thumbFile.writeBytes(thumb.toWebp(quality = 70))

            if (full !== enhanced) full.recycle()
            if (thumb !== enhanced) thumb.recycle()
            if (enhanced !== cropped) enhanced.recycle()
            cropped.recycle()

            SavedImage(
                imagePath = "$DIR_QUESTIONS/${fullFile.name}",
                thumbPath = "$DIR_QUESTIONS/${thumbFile.name}",
            )
        }
    }


    /**
     * 保存一张插图（几何图、实验图等）。
     *
     * 和题面图不同：插图多为线条图，不做过强处理，只限制尺寸并生成缩略图。
     */
    suspend fun saveFigure(source: Bitmap, folder: String = DIR_FIGURES): WbResult<SavedImage> =
        withContext(io) {
            runCatchingWb("插图保存失败") {
                val name = UUID.randomUUID().toString()
                val dir = File(context.filesDir, folder).apply { if (!exists()) mkdirs() }

                val full = source.scaledToMaxSide(FIGURE_MAX_SIDE)
                val fullFile = File(dir, "$name.webp")
                fullFile.writeBytes(full.toWebp(quality = 88))

                val thumb = source.scaledToMaxSide(THUMB_SIDE)
                val thumbFile = File(dir, "${name}_thumb.webp")
                thumbFile.writeBytes(thumb.toWebp(quality = 72))

                if (full !== source) full.recycle()
                if (thumb !== source) thumb.recycle()

                SavedImage(
                    imagePath = "$folder/${fullFile.name}",
                    thumbPath = "$folder/${thumbFile.name}",
                )
            }
        }

    /**
     * 后台识别：把整页图暂存到 `filesDir/tasks/`，返回相对路径。
     * 识别完成后由任务队列删除；失败时保留，方便「重试」。
     */
    suspend fun saveTaskPage(source: Bitmap): WbResult<String> = withContext(io) {
        runCatchingWb("页面图片保存失败") {
            val name = UUID.randomUUID().toString()
            val dir = File(context.filesDir, DIR_TASKS).apply { if (!exists()) mkdirs() }
            val full = source.scaledToMaxSide(TASK_MAX_SIDE)
            val file = File(dir, "$name.webp")
            file.writeBytes(full.toWebp(quality = 88))
            if (full !== source) full.recycle()
            "$DIR_TASKS/${file.name}"
        }
    }

    /** 读取本机图片为 Bitmap（后台 OCR / 批量重识别用）；文件不存在或解不出来返回 null。 */
    suspend fun loadBitmap(relativePath: String, maxSide: Int = 2400): Bitmap? = withContext(io) {
        runCatching {
            val file = File(context.filesDir, relativePath)
            if (!file.exists() || file.length() == 0L) {
                null
            } else {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(file.absolutePath, bounds)
                if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
                    null
                } else {
                    val longest = maxOf(bounds.outWidth, bounds.outHeight)
                    var sample = 1
                    while (longest / sample > maxSide * 2) sample *= 2
                    BitmapFactory.decodeFile(
                        file.absolutePath,
                        BitmapFactory.Options().apply { inSampleSize = sample },
                    )
                }
            }
        }.getOrNull()
    }

    /** 删题时清理图片；失败不抛（文件被占用不值得阻塞主流程）。 */
    suspend fun delete(paths: List<String>): Unit = withContext(io) {
        paths.filter { it.isNotBlank() }.forEach { relative ->
            runCatching { File(context.filesDir, relative).delete() }
        }
    }

    /** 读取原图用于详情页大图展示。 */
    suspend fun absoluteFile(relativePath: String): File = withContext(io) {
        File(context.filesDir, relativePath)
    }

    private companion object {
        const val DIR_QUESTIONS = "questions"
        const val DIR_FIGURES = "figures"
        const val DIR_TASKS = "tasks"
        const val FIGURE_MAX_SIDE = 2000
        const val MAX_SIDE = 1600
        const val TASK_MAX_SIDE = 1600
        const val THUMB_SIDE = 200
    }
}
