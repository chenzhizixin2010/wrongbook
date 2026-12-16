package com.chenzixin.wrongbook.data.ocr

import android.content.Context
import android.graphics.Bitmap
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.chenzixin.wrongbook.core.WbResult
import com.chenzixin.wrongbook.core.runCatchingWb
import com.chenzixin.wrongbook.data.local.QuestionImageStore
import com.chenzixin.wrongbook.data.local.dao.OcrTaskDao
import com.chenzixin.wrongbook.data.local.dao.QuestionDao
import com.chenzixin.wrongbook.data.local.entity.OcrTaskEntity
import com.chenzixin.wrongbook.di.IoDispatcher
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext

/**
 * 后台 OCR 任务队列（0.15.0）。
 *
 * 用 WorkManager 串行执行（同一个 unique work 链），任务状态落在 `ocr_tasks` 表里：
 * - 扫描页「后台识别」→ [enqueueScan]，完成后自动入库；
 * - 设置里「批量重新识别历史题目」→ [enqueueReocr]，只更新 rawOcrText；
 * - 通知点击用「识别任务」页查看进度/结果。
 */
@Singleton
class OcrTaskQueue @Inject constructor(
    @ApplicationContext private val context: Context,
    private val dao: OcrTaskDao,
    private val questionDao: QuestionDao,
    private val imageStore: QuestionImageStore,
    @IoDispatcher private val io: CoroutineDispatcher,
) {

    fun observeTasks(): Flow<List<OcrTaskEntity>> = dao.observeAll()

    /** 进行中（排队 + 识别中）的任务数，设置页/扫描页用来显示「后台有任务」。 */
    fun observeActiveCount(): Flow<Int> = dao.observeActiveCount()

    /**
     * 扫描整页：先把页面图暂存下来，再排队后台识别（自动入库，全部题都入）。
     *
     * @param allowCloud 本次是否允许调用云端（视觉模型 / GLM-OCR）；
     *        用户在确认弹窗里选了「仅用本地」时传 false，后台任务也不会偷偷打云端。
     */
    suspend fun enqueueScan(page: Bitmap, allowCloud: Boolean = true): WbResult<Long> = withContext(io) {
        runCatchingWb("加入后台识别失败") {
            val path = when (val saved = imageStore.saveTaskPage(page)) {
                is WbResult.Ok -> saved.value
                is WbResult.Err -> error(saved.message)
            }
            val id = dao.insert(
                OcrTaskEntity(
                    kind = OcrTaskEntity.KIND_SCAN,
                    title = "扫描 · 后台识别",
                    imagePath = path,
                    payload = if (allowCloud) "" else OcrTaskEntity.PAYLOAD_LOCAL_ONLY,
                ),
            )
            schedule(id)
            id
        }
    }

    /** 历史题目批量重识别：先给候选 id 拍快照，后台分小批慢慢跑。 */
    suspend fun enqueueReocr(): WbResult<Long> = withContext(io) {
        runCatchingWb("加入批量重识别失败") {
            val ids = questionDao.getEligibleForReocr()
            if (ids.isEmpty()) error("没有可重识别的题目（需要带图片，且不是「仅图片」题）")
            val id = dao.insert(
                OcrTaskEntity(
                    kind = OcrTaskEntity.KIND_REOCR,
                    title = "批量重识别历史题目",
                    payload = ids.joinToString(","),
                    total = ids.size,
                ),
            )
            schedule(id)
            id
        }
    }

    /** 失败任务重试：保留已完成的进度（批量重识别会从断点继续）。 */
    suspend fun retry(taskId: Long): Boolean = withContext(io) {
        val task = dao.findById(taskId) ?: return@withContext false
        if (task.status != OcrTaskEntity.STATUS_FAILED) return@withContext false
        dao.update(task.copy(status = OcrTaskEntity.STATUS_PENDING, message = "", finishedAt = null))
        schedule(taskId)
        true
    }

    /** 删除已结束的任务及其暂存页面图。运行中的任务不允许删。 */
    suspend fun delete(taskId: Long): Boolean = withContext(io) {
        val task = dao.findById(taskId) ?: return@withContext false
        if (task.status !in OcrTaskEntity.FINISHED_STATUSES) return@withContext false
        if (task.imagePath.isNotBlank()) imageStore.delete(listOf(task.imagePath))
        dao.deleteById(taskId)
        true
    }

    /** 清空所有已结束的任务（成功 / 失败），运行中的保留。 */
    suspend fun clearFinished() = withContext(io) {
        val finished = dao.getAllOnce().filter { it.status in OcrTaskEntity.FINISHED_STATUSES }
        finished.forEach { task ->
            if (task.imagePath.isNotBlank()) imageStore.delete(listOf(task.imagePath))
        }
        dao.deleteFinished()
    }

    /**
     * 把某个任务排进 WorkManager（同一条 unique work 链，串行执行）。
     * Runner 处理批量任务时也会用它续排下一小批。
     */
    fun schedule(taskId: Long) {
        val request = OneTimeWorkRequestBuilder<OcrTaskWorker>()
            .setInputData(workDataOf(OcrTaskWorker.KEY_TASK_ID to taskId))
            .addTag(TAG)
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(
            UNIQUE_WORK,
            ExistingWorkPolicy.APPEND_OR_REPLACE,
            request,
        )
    }

    private companion object {
        const val UNIQUE_WORK = "wb-ocr-queue"
        const val TAG = "wb-ocr-task"
    }
}
