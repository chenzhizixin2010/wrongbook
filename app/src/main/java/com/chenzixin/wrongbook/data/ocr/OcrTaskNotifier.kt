package com.chenzixin.wrongbook.data.ocr

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.chenzixin.wrongbook.MainActivity
import com.chenzixin.wrongbook.R
import com.chenzixin.wrongbook.data.local.entity.OcrTaskEntity
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 后台识别完成/失败的系统通知（0.15.0，issue #3）。
 *
 * 通知渠道只建「识别任务」一个；用户没给通知权限（Android 13+）时静默跳过，
 * 任务本身照常完成，结果仍可在 App 内「识别任务」页看到。
 * 点击通知会打开 App 并跳到「识别任务」页。
 */
@Singleton
class OcrTaskNotifier @Inject constructor(
    @ApplicationContext private val context: Context,
) {

    fun notifyFinished(task: OcrTaskEntity) {
        val done = task.status == OcrTaskEntity.STATUS_DONE
        if (!done && task.status != OcrTaskEntity.STATUS_FAILED) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        ensureChannel()

        val scan = task.kind == OcrTaskEntity.KIND_SCAN
        val title = when {
            scan && done -> "后台识别完成"
            scan -> "后台识别失败"
            done -> "批量重识别完成"
            else -> "批量重识别失败"
        }
        val text = when {
            scan && done ->
                "已识别并入库 ${task.succeeded} 道题" +
                    if (task.failed > 0) "（另有 ${task.failed} 道保存失败）" else ""
            done ->
                "共 ${task.total} 道，OCR 原文更新 ${task.succeeded} 道" +
                    if (task.failed > 0) "，失败 ${task.failed} 道" else ""
            else -> task.message.ifBlank { "任务失败，可打开「识别任务」重试" }
        }

        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(EXTRA_OPEN_OCR_TASKS, true)
        }
        val pending = PendingIntent.getActivity(
            context,
            REQUEST_BASE + (task.id % REQUEST_MOD).toInt(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(pending)
            .setAutoCancel(true)
            .build()
        runCatching {
            NotificationManagerCompat.from(context).notify(
                NOTIFY_BASE + (task.id % REQUEST_MOD).toInt(),
                notification,
            )
        }
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "识别任务", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "后台识别 / 批量重识别完成后的提醒"
            },
        )
    }

    companion object {
        const val CHANNEL_ID = "ocr_tasks"
        const val EXTRA_OPEN_OCR_TASKS = "open_ocr_tasks"
        private const val NOTIFY_BASE = 2000
        private const val REQUEST_BASE = 1000
        private const val REQUEST_MOD = 100_000
    }
}
