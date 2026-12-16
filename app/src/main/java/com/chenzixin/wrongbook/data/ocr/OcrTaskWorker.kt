package com.chenzixin.wrongbook.data.ocr

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.chenzixin.wrongbook.di.OcrTaskEntryPoint
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.CancellationException

/**
 * WorkManager 入口：只负责拿到 Hilt 管理的 [OcrTaskRunner] 并执行一个任务。
 *
 * 这里不直接注入依赖（Worker 由 WorkManager 反射创建，不走 Hilt），
 * 用 EntryPoint 从 Application 组件里取，避免引入 hilt-work 新依赖。
 */
class OcrTaskWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val taskId = inputData.getLong(KEY_TASK_ID, -1L)
        if (taskId <= 0L) return Result.success()
        val entry = EntryPointAccessors.fromApplication(applicationContext, OcrTaskEntryPoint::class.java)
        val runner = entry.ocrTaskRunner()
        return try {
            runner.run(taskId)
            Result.success()
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (t: Throwable) {
            runner.markFailed(taskId, t.message ?: "未知错误")
            Result.success()
        }
    }

    companion object {
        const val KEY_TASK_ID = "ocr_task_id"
    }
}
