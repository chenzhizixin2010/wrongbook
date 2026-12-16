package com.chenzixin.wrongbook.data.scan

import android.graphics.Bitmap
import com.chenzixin.wrongbook.core.WbResult
import com.chenzixin.wrongbook.data.local.QuestionImageStore
import com.chenzixin.wrongbook.data.local.entity.QuestionEntity
import com.chenzixin.wrongbook.data.repository.QuestionRepository
import com.chenzixin.wrongbook.domain.scan.QuestionRegion
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 把框选出的题目区域逐题裁剪入库。
 *
 * 前台「框选入库」和后台扫描任务共用同一份落盘逻辑，避免两条路径行为不一致。
 */
@Singleton
class ScanQuestionWriter @Inject constructor(
    private val imageStore: QuestionImageStore,
    private val questionRepo: QuestionRepository,
) {

    data class Summary(val saved: Int, val failed: Int)

    /**
     * @param source 写入 `questions.source`：前台扫描用 `SCAN`，后台识别用 `SCAN_BG`
     * @param onProgress 每处理一道题回调一次（done 从 1 开始）
     */
    suspend fun save(
        page: Bitmap,
        regions: List<QuestionRegion>,
        tagIds: List<Long>,
        source: String,
        onProgress: suspend (done: Int, total: Int) -> Unit = { _, _ -> },
    ): Summary {
        var saved = 0
        var failed = 0
        regions.forEachIndexed { index, region ->
            onProgress(index + 1, regions.size)
            when (val image = imageStore.saveCrop(page, region.rect)) {
                is WbResult.Ok -> {
                    val entity = QuestionEntity(
                        imagePath = image.value.imagePath,
                        thumbPath = image.value.thumbPath,
                        rawOcrText = region.text,
                        source = source,
                    )
                    when (questionRepo.add(entity, tagIds)) {
                        is WbResult.Ok -> saved++
                        is WbResult.Err -> failed++
                    }
                }
                is WbResult.Err -> failed++
            }
        }
        return Summary(saved = saved, failed = failed)
    }
}
