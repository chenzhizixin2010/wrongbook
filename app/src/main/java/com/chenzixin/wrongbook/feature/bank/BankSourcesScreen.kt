package com.chenzixin.wrongbook.feature.bank

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.chenzixin.wrongbook.core.WbResult
import com.chenzixin.wrongbook.data.bank.BankImporter
import com.chenzixin.wrongbook.domain.bank.BankSource
import com.chenzixin.wrongbook.domain.bank.BankSources
import com.chenzixin.wrongbook.ui.component.WbBadge
import com.chenzixin.wrongbook.ui.component.WbHintBar
import com.chenzixin.wrongbook.ui.component.WbListRow
import com.chenzixin.wrongbook.ui.component.WbPageHeader
import com.chenzixin.wrongbook.ui.component.WbPrimaryButton
import com.chenzixin.wrongbook.ui.component.WbSection
import com.chenzixin.wrongbook.ui.component.WbText
import com.chenzixin.wrongbook.ui.component.WbTextButton
import com.chenzixin.wrongbook.ui.component.WbTopBar
import com.chenzixin.wrongbook.ui.theme.wbColors
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * 题库来源页。
 *
 * 只做「登记来源 + 导入文件」两件事：这些题库大多是 AGPL / CC-BY-NC，
 * 既不能塞进 APK 一起发，也不允许商用，所以必须由用户自己去来源页下载。
 */
@HiltViewModel
class BankViewModel @Inject constructor(
    private val importer: BankImporter,
) : ViewModel() {

    data class UiState(
        val importing: Boolean = false,
        val progress: String? = null,
        val message: String? = null,
    )

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    fun clearMessage() = _state.update { it.copy(message = null) }

    fun importJson(json: String, sourceId: String) {
        if (_state.value.importing) return
        _state.update { it.copy(importing = true, message = null) }
        viewModelScope.launch {
            when (val r = importer.import(json, sourceId) { done, total ->
                _state.update { it.copy(progress = "$done / $total") }
            }) {
                is WbResult.Ok -> _state.update {
                    it.copy(
                        importing = false,
                        progress = null,
                        message = buildString {
                            append("已导入 ${r.value.imported} 道题")
                            if (r.value.skipped > 0) append("，跳过 ${r.value.skipped} 道（重复或题干为空）")
                            if (r.value.tagsCreated > 0) append("，新建 ${r.value.tagsCreated} 个标签")
                            if (r.value.truncated) append("。文件里还有更多题，一次上限 2000 道，可再导入一次")
                        },
                    )
                }
                is WbResult.Err -> _state.update {
                    it.copy(importing = false, progress = null, message = r.message)
                }
            }
        }
    }
}

@Composable
fun BankSourcesScreen(
    onBack: () -> Unit,
    vm: BankViewModel = hiltViewModel(),
) {
    val state by vm.state.collectAsState()
    val context = LocalContext.current
    val colors = wbColors()
    var selected by remember { mutableStateOf(BankSources.all.first()) }
    var asking by remember { mutableStateOf<BankSource?>(null) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        val text = runCatching {
            context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { reader ->
                // 9.8 万题的数据集可能上百 MB，超过 32MB 直接拒绝，避免 OOM
                val buffer = CharArray(32 * 1024 * 1024)
                var read = 0
                while (read < buffer.size) {
                    val n = reader.read(buffer, read, buffer.size - read)
                    if (n <= 0) break
                    read += n
                }
                String(buffer, 0, read)
            }
        }.getOrNull()
        if (text.isNullOrBlank()) {
            vm.clearMessage()
            return@rememberLauncherForActivityResult
        }
        vm.importJson(text, selected.id)
    }

    // 点来源 = 选中它作为导入目标，同时问一句要不要去项目主页（避免静默跳浏览器）
    asking?.let { source ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { asking = null },
            title = { androidx.compose.material3.Text(source.name) },
            text = {
                androidx.compose.material3.Text(
                    "已选为导入目标。要现在用浏览器打开项目主页吗？\n\n${source.url}",
                )
            },
            confirmButton = {
                androidx.compose.material3.TextButton(onClick = {
                    asking = null
                    runCatching {
                        context.startActivity(
                            android.content.Intent(
                                android.content.Intent.ACTION_VIEW,
                                Uri.parse(source.url),
                            ).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK),
                        )
                    }
                }) { androidx.compose.material3.Text("前往主页") }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(onClick = { asking = null }) {
                    androidx.compose.material3.Text("留在这里")
                }
            },
        )
    }

    Column(modifier = Modifier.fillMaxSize()) {
        WbTopBar(title = "题库来源", onBack = onBack)

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(bottom = 24.dp),
        ) {
            WbPageHeader(
                title = "题库来源",
                kicker = "外部题源",
                subtitle = "先选中来源，再从本地选它的 JSON 文件导入",
            )

            WbSection(
                header = "可选来源",
                footer = "这些项目都是独立作品，App 只负责导入你自己下载的文件，不代你分发题目。",
            ) {
                BankSources.all.forEach { source ->
                    WbListRow(
                        title = source.name,
                        subtitle = "${source.subtitle}\n${source.note}",
                        showDivider = source != BankSources.all.last(),
                        onClick = {
                            selected = source
                            asking = source
                        },
                        trailing = {
                            WbBadge(
                                text = source.license,
                                color = if (source.commercialOk) colors.success else colors.warning,
                            )
                        },
                    )
                }
            }

            WbSection(header = "导入", footer = "只认 JSON：题干、选项、答案、解析、学科、知识点会自动识别；按题干去重。") {
                Column(modifier = Modifier.padding(16.dp)) {
                    WbText(
                        text = "当前来源：${selected.name}",
                        fontSize = 13.sp,
                        color = colors.label,
                    )
                    if (!selected.commercialOk) {
                        Spacer(Modifier.height(6.dp))
                        WbText(
                            text = "该来源为 ${selected.license}，只可个人学习使用，请勿商用或再分发。",
                            fontSize = 11.5.sp,
                            lineHeight = 17.sp,
                            color = colors.warning,
                        )
                    }
                    Spacer(Modifier.height(12.dp))
                    WbPrimaryButton(
                        text = if (state.importing) {
                            "导入中 ${state.progress ?: ""}"
                        } else {
                            "选择 JSON 文件并导入"
                        },
                        onClick = { picker.launch(arrayOf("application/json", "text/plain", "*/*")) },
                        enabled = !state.importing,
                        modifier = Modifier.fillMaxSize(),
                    )
                    Spacer(Modifier.height(8.dp))
                    WbTextButton(
                        text = "清空提示",
                        onClick = vm::clearMessage,
                    )
                }
            }

            state.message?.let { msg ->
                WbHintBar(text = msg, onClick = vm::clearMessage)
            }
        }
    }
}
