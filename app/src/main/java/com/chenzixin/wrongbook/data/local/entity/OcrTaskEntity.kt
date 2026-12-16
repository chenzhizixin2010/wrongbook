package com.chenzixin.wrongbook.data.local.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * 后台 OCR 任务（0.15.0，issue #3 / #4）。
 *
 * - `SCAN_BG`：扫描页整页在后台识别，完成后自动把识别出的题全部入库；
 * - `REOCR`：历史题目批量重识别，只更新 `rawOcrText`，不碰 AI 整理后的 `refinedText`。
 *
 * 任务进度存在数据库里，WorkManager 重新调度、进程被杀后重来都能接着显示。
 */
@Entity(
    tableName = "ocr_tasks",
    indices = [Index("status"), Index("createdAt")],
)
data class OcrTaskEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    /** [KIND_SCAN] 或 [KIND_REOCR] */
    val kind: String,
    /** [STATUS_PENDING] / [STATUS_RUNNING] / [STATUS_DONE] / [STATUS_FAILED] */
    val status: String = STATUS_PENDING,
    val title: String,
    /** 扫描任务：整页图片的相对路径（识别完成后删除） */
    val imagePath: String = "",
    /** 批量重识别：题目 id，逗号分隔 */
    val payload: String = "",
    val total: Int = 0,
    val done: Int = 0,
    /** 成功数：扫描 = 入库题数；重识别 = OCR 原文有变化的题数 */
    val succeeded: Int = 0,
    val failed: Int = 0,
    val message: String = "",
    val createdAt: Long = System.currentTimeMillis(),
    val finishedAt: Long? = null,
) {
    companion object {
        const val KIND_SCAN = "SCAN_BG"
        const val KIND_REOCR = "REOCR"

        const val STATUS_PENDING = "PENDING"
        const val STATUS_RUNNING = "RUNNING"
        const val STATUS_DONE = "DONE"
        const val STATUS_FAILED = "FAILED"

        val FINISHED_STATUSES = setOf(STATUS_DONE, STATUS_FAILED)

        /** SCAN 任务的 payload 取这个值：用户在拍照前选了「仅用本地」，后台也不许调用云端。 */
        const val PAYLOAD_LOCAL_ONLY = "local"
    }
}
