package com.chenzixin.wrongbook.feature.tasks

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.chenzixin.wrongbook.data.local.entity.OcrTaskEntity
import com.chenzixin.wrongbook.data.ocr.OcrTaskQueue
import com.chenzixin.wrongbook.ui.component.WbListRow
import com.chenzixin.wrongbook.ui.component.WbSection
import com.chenzixin.wrongbook.ui.component.WbTextButton
import com.chenzixin.wrongbook.ui.component.WbTopBar
import dagger.hilt.android.lifecycle.HiltViewModel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.inject.Inject
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * 「识别任务」页：后台识别 / 批量重识别的队列、进度与结果（0.15.0，issue #3/#4）。
 */
@HiltViewModel
class OcrTasksViewModel @Inject constructor(
    private val queue: OcrTaskQueue,
) : ViewModel() {

    val tasks: StateFlow<List<OcrTaskEntity>> = queue.observeTasks().stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = emptyList(),
    )

    fun retry(id: Long) {
        viewModelScope.launch { queue.retry(id) }
    }

    fun clearFinished() {
        viewModelScope.launch { queue.clearFinished() }
    }
}

@Composable
fun OcrTasksScreen(
    onBack: () -> Unit,
    vm: OcrTasksViewModel = hiltViewModel(),
) {
    val tasks by vm.tasks.collectAsState()
    val hasFinished = tasks.any { it.status in OcrTaskEntity.FINISHED_STATUSES }

    Column(modifier = Modifier.fillMaxSize()) {
        WbTopBar(
            title = "识别任务",
            onBack = onBack,
            actions = {
                if (hasFinished) {
                    WbTextButton(text = "清空已完成", onClick = vm::clearFinished)
                }
            },
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(bottom = 28.dp),
        ) {
            WbSection(
                header = if (tasks.isEmpty()) "识别任务" else "队列（${tasks.size}）",
                footer = "「后台识别」会把识别出的题全部入库并自动打「后台识别」标签；" +
                    "「批量重识别」只更新 OCR 原文，不覆盖 AI 整理后的题干。" +
                    "任务在后台完成/失败时会发系统通知（需允许通知权限）。",
            ) {
                if (tasks.isEmpty()) {
                    WbListRow(
                        title = "暂无任务",
                        subtitle = "在扫描页拍照后点「后台识别」，或在设置里点「批量重新识别历史题目」",
                        showDivider = false,
                    )
                } else {
                    tasks.forEachIndexed { index, task ->
                        WbListRow(
                            title = task.title,
                            subtitle = statusText(task),
                            showDivider = index != tasks.lastIndex,
                            trailing = {
                                if (task.status == OcrTaskEntity.STATUS_FAILED) {
                                    WbTextButton(text = "重试", onClick = { vm.retry(task.id) })
                                }
                            },
                        )
                    }
                }
            }
        }
    }
}

private fun statusText(task: OcrTaskEntity): String {
    val progress = when (task.status) {
        OcrTaskEntity.STATUS_PENDING ->
            if (task.done > 0 && task.total > 0) "排队中 · 已处理 ${task.done}/${task.total}" else "排队中"
        OcrTaskEntity.STATUS_RUNNING ->
            if (task.total > 0) "识别中 ${task.done}/${task.total}" else "识别中…"
        OcrTaskEntity.STATUS_DONE -> if (task.kind == OcrTaskEntity.KIND_SCAN) {
            "完成 · 入库 ${task.succeeded} 道" + if (task.failed > 0) "（${task.failed} 道保存失败）" else ""
        } else {
            "完成 · 共 ${task.total} 道，OCR 原文更新 ${task.succeeded} 道" +
                if (task.failed > 0) "（失败 ${task.failed} 道）" else ""
        }
        OcrTaskEntity.STATUS_FAILED -> "失败 · ${task.message.ifBlank { "未知错误" }}"
        else -> task.status
    }
    // 扫描任务的 message 第一行是「识别方式：…」，值得展示；批量重识别的 message 与上面的进度重复，不再拼一遍
    val detail = if (
        task.status == OcrTaskEntity.STATUS_DONE &&
        task.kind == OcrTaskEntity.KIND_SCAN &&
        task.message.isNotBlank()
    ) {
        task.message.lines().firstOrNull()?.takeIf { it.isNotBlank() }?.let { " · $it" } ?: ""
    } else {
        ""
    }
    val time = SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(task.createdAt))
    return "$progress$detail\n$time"
}
