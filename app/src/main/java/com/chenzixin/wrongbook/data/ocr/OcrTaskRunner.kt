package com.chenzixin.wrongbook.data.ocr

import com.chenzixin.wrongbook.core.WbResult
import com.chenzixin.wrongbook.data.local.QuestionImageStore
import com.chenzixin.wrongbook.data.local.dao.OcrTaskDao
import com.chenzixin.wrongbook.data.local.dao.QuestionDao
import com.chenzixin.wrongbook.data.local.entity.OcrTaskEntity
import com.chenzixin.wrongbook.data.repository.SettingsRepository
import com.chenzixin.wrongbook.data.repository.TagRepository
import com.chenzixin.wrongbook.data.scan.ScanQuestionWriter
import com.chenzixin.wrongbook.di.IoDispatcher
import com.chenzixin.wrongbook.domain.scan.QuestionRegion
import com.chenzixin.wrongbook.domain.scan.QuestionSegmenter
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

/**
 * 后台 OCR 任务的实际执行者。由 [OcrTaskWorker] 通过 Hilt EntryPoint 拿到。
 *
 * 两条任务：
 * - SCAN_BG：整页 OCR + 切题，识别出的题**全部**自动入库（source=SCAN_BG，自动挂「后台识别」标签）；
 * - REOCR：对历史题目逐张重跑 OCR，只更新 rawOcrText；AI 整理过的 refinedText 不动。
 *
 * 识别用用户当前选择的引擎（ML Kit / PaddleOCR / GLM-OCR）与回退规则，
 * 但因为这是异步任务，用户离开界面后没法再逐个确认费用 —— 入队前 UI 已经确认过。
 */
@Singleton
class OcrTaskRunner @Inject constructor(
    private val dao: OcrTaskDao,
    private val questionDao: QuestionDao,
    private val imageStore: QuestionImageStore,
    private val ocr: RoutingOcrEngine,
    private val vision: VisionQuestionSegmenter,
    private val settings: SettingsRepository,
    private val writer: ScanQuestionWriter,
    private val tagRepo: TagRepository,
    private val queue: OcrTaskQueue,
    private val notifier: OcrTaskNotifier,
    @IoDispatcher private val io: CoroutineDispatcher,
) {

    suspend fun run(taskId: Long) = withContext(io) {
        val task = dao.findById(taskId) ?: return@withContext
        if (task.status in OcrTaskEntity.FINISHED_STATUSES) return@withContext
        val running = task.copy(status = OcrTaskEntity.STATUS_RUNNING, message = "")
        dao.update(running)
        try {
            when (running.kind) {
                OcrTaskEntity.KIND_SCAN -> runScan(running)
                OcrTaskEntity.KIND_REOCR -> runReocr(running)
                else -> fail(running, "未知任务类型：${running.kind}")
            }
        } catch (cancel: CancellationException) {
            // 被系统停止（切后台 / 执行配额）：保留进度并回到待处理，重新调度后接着做
            dao.findById(taskId)?.let {
                dao.update(it.copy(status = OcrTaskEntity.STATUS_PENDING, message = "已暂停，等待继续"))
            }
            throw cancel
        } catch (t: Throwable) {
            fail(dao.findById(taskId) ?: running, t.message ?: "未知错误")
        }
    }

    suspend fun markFailed(taskId: Long, message: String) {
        val task = dao.findById(taskId) ?: return
        fail(task, message)
    }

    private suspend fun fail(task: OcrTaskEntity, message: String) {
        val failed = task.copy(
            status = OcrTaskEntity.STATUS_FAILED,
            message = message,
            finishedAt = System.currentTimeMillis(),
        )
        dao.update(failed)
        notifier.notifyFinished(failed)
    }

    private suspend fun runScan(task: OcrTaskEntity) {
        val page = imageStore.loadBitmap(task.imagePath)
        if (page == null) {
            fail(task, "页面图片不见了，无法后台识别；可以回扫描页重拍")
            return
        }
        try {
            val forceLocal = task.payload == OcrTaskEntity.PAYLOAD_LOCAL_ONLY
            var regions: List<QuestionRegion>? = null
            var label = "本地识别"
            var cloudUsed = false
            var notice: String? = null

            // 与前台扫描同一条管线：配了视觉模型先试它，失败/为空再走 OCR 引擎
            val active = if (forceLocal) null else runCatching { settings.resolveActive() }.getOrNull()
            if (active != null && active.profile.visionModel.isNotBlank()) {
                val model = active.profile.visionModel.trim()
                val attempt = runCatching { vision.segment(active.profile, active.apiKey, page) }.getOrNull()
                when (attempt) {
                    is WbResult.Ok -> {
                        if (attempt.value.any { it.text.isNotBlank() }) {
                            regions = attempt.value
                            label = "云端 · AI 识图（$model）"
                            cloudUsed = true
                        } else {
                            notice = "AI 识图没有返回文字，已改用 OCR 引擎"
                        }
                    }
                    is WbResult.Err -> notice = "AI 识图失败：${attempt.message}，已改用 OCR 引擎"
                    null -> notice = "AI 识图调用异常，已改用 OCR 引擎"
                }
            }
            if (regions.isNullOrEmpty()) {
                val outcome = if (forceLocal) ocr.recognizeLocalOutcome(page) else ocr.recognizeWithInfo(page)
                regions = QuestionSegmenter.segment(outcome.result)
                label = outcome.label
                cloudUsed = outcome.cloud
                if (!outcome.notice.isNullOrBlank()) {
                    notice = listOfNotNull(notice, outcome.notice).joinToString("\n")
                }
            }
            val chosen = regions.filter { !it.isSectionHeader }
            if (chosen.isEmpty()) {
                fail(task.copy(total = 0), "没有识别到题目（$label）")
                return
            }
            dao.update(
                task.copy(
                    status = OcrTaskEntity.STATUS_RUNNING,
                    total = chosen.size,
                    message = "识别方式：$label",
                ),
            )
            val tagIds = when (val tag = tagRepo.ensureTag("后台识别")) {
                is WbResult.Ok -> listOf(tag.value)
                is WbResult.Err -> emptyList()
            }
            val summary = writer.save(page, chosen, tagIds, source = "SCAN_BG") { done, total ->
                dao.update(
                    task.copy(
                        status = OcrTaskEntity.STATUS_RUNNING,
                        total = total,
                        done = done,
                    ),
                )
            }
            val message = buildString {
                append("识别方式：$label")
                if (cloudUsed) append("（云端，可能产生费用）")
                if (!notice.isNullOrBlank()) append("\n").append(notice)
            }
            val finished = task.copy(
                status = OcrTaskEntity.STATUS_DONE,
                total = chosen.size,
                done = chosen.size,
                succeeded = summary.saved,
                failed = summary.failed,
                message = message,
                finishedAt = System.currentTimeMillis(),
            )
            dao.update(finished)
            notifier.notifyFinished(finished)
            // 页面图只是中间产物，入库后就删掉
            imageStore.delete(listOf(task.imagePath))
        } finally {
            if (!page.isRecycled) page.recycle()
        }
    }

    private suspend fun runReocr(task: OcrTaskEntity) {
        val ids = task.payload.split(',').mapNotNull { it.trim().toLongOrNull() }
        if (ids.isEmpty()) {
            fail(task, "没有可重识别的题目")
            return
        }
        val total = ids.size
        var done = task.done.coerceIn(0, total)
        var succeeded = task.succeeded
        var failed = task.failed
        val end = minOf(total, done + CHUNK)
        var latest = task

        while (done < end) {
            val question = questionDao.getById(ids[done])
            if (question == null) {
                failed++
            } else {
                val bitmap = imageStore.loadBitmap(question.imagePath)
                if (bitmap == null) {
                    failed++
                } else {
                    val text = try {
                        ocr.recognizeWithInfo(bitmap).result.lines.joinToString("\n") { it.text }.trim()
                    } catch (cancel: CancellationException) {
                        throw cancel
                    } catch (t: Throwable) {
                        ""
                    } finally {
                        if (!bitmap.isRecycled) bitmap.recycle()
                    }
                    if (text.isBlank()) {
                        failed++
                    } else if (text != question.rawOcrText) {
                        questionDao.update(question.copy(rawOcrText = text, updatedAt = System.currentTimeMillis()))
                        succeeded++
                    }
                }
            }
            done++
            latest = task.copy(
                status = OcrTaskEntity.STATUS_RUNNING,
                total = total,
                done = done,
                succeeded = succeeded,
                failed = failed,
            )
            dao.update(latest)
        }

        if (done < total) {
            // 还有下一批：回到待处理并续排，避免单个后台任务超过系统执行上限
            dao.update(latest.copy(status = OcrTaskEntity.STATUS_PENDING, message = "进行中 $done/$total"))
            queue.schedule(task.id)
        } else {
            val finished = latest.copy(
                status = OcrTaskEntity.STATUS_DONE,
                done = total,
                message = buildString {
                    append("共 $total 道，OCR 原文更新 $succeeded 道")
                    if (failed > 0) append("，失败 $failed 道")
                },
                finishedAt = System.currentTimeMillis(),
            )
            dao.update(finished)
            notifier.notifyFinished(finished)
        }
    }

    private companion object {
        /** 单次后台任务最多处理这么多道：GLM-OCR 慢，整批一起跑容易超过 WorkManager 单次执行上限 */
        const val CHUNK = 20
    }
}
