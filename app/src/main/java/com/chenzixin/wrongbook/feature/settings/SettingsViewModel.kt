package com.chenzixin.wrongbook.feature.settings

import androidx.lifecycle.ViewModel
import com.chenzixin.wrongbook.core.WbResult
import com.chenzixin.wrongbook.data.maintenance.ImageMaintenance
import androidx.lifecycle.viewModelScope
import com.chenzixin.wrongbook.data.local.entity.ApiProfileEntity
import com.chenzixin.wrongbook.data.prefs.ThemeMode
import com.chenzixin.wrongbook.data.prefs.ThemePrefs
import com.chenzixin.wrongbook.data.prefs.UiStyle
import com.chenzixin.wrongbook.data.ocr.OcrTaskQueue
import com.chenzixin.wrongbook.data.repository.QuestionRepository
import com.chenzixin.wrongbook.data.repository.SettingsRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

@HiltViewModel
class SettingsViewModel @Inject constructor(
    repo: SettingsRepository,
    private val themePrefs: ThemePrefs,
    private val maintenance: ImageMaintenance,
    private val appPrefs: com.chenzixin.wrongbook.data.prefs.AppPrefs,
    private val superResolutionEngine: com.chenzixin.wrongbook.data.ml.SuperResolutionEngine,
    private val ppModels: com.chenzixin.wrongbook.data.ocr.PpOcrModelStore,
    private val glmKey: com.chenzixin.wrongbook.data.ocr.GlmOcrKeyStore,
    private val glmOcr: com.chenzixin.wrongbook.data.ocr.GlmOcrEngine,
    private val taskQueue: OcrTaskQueue,
    private val questionRepo: QuestionRepository,
) : ViewModel() {

    val splashEnabled: StateFlow<Boolean> = appPrefs.splashEnabled.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = true,
    )

    val updateChannel: StateFlow<com.chenzixin.wrongbook.domain.update.UpdateChannel> =
        appPrefs.updateChannel.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = com.chenzixin.wrongbook.domain.update.UpdateChannel.DEFAULT,
        )

    fun setSplashEnabled(value: Boolean) {
        viewModelScope.launch { appPrefs.setSplashEnabled(value) }
    }

    fun setUpdateChannel(channel: com.chenzixin.wrongbook.domain.update.UpdateChannel) {
        viewModelScope.launch { appPrefs.setUpdateChannel(channel) }
    }

    // ---------------------------------------------------------------- OCR 引擎

    val ocrEngine: StateFlow<com.chenzixin.wrongbook.data.prefs.OcrEngineKind> =
        appPrefs.ocrEngine.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = com.chenzixin.wrongbook.data.prefs.OcrEngineKind.MLKIT,
        )

    private val _ppStatus = MutableStateFlow("检查中…")
    val ppStatus: StateFlow<String> = _ppStatus.asStateFlow()

    private val _ppBusy = MutableStateFlow(false)
    val ppBusy: StateFlow<Boolean> = _ppBusy.asStateFlow()

    init {
        refreshPpStatus()
    }

    fun setOcrEngine(kind: com.chenzixin.wrongbook.data.prefs.OcrEngineKind) {
        viewModelScope.launch {
            appPrefs.setOcrEngine(kind)
            if (kind == com.chenzixin.wrongbook.data.prefs.OcrEngineKind.PADDLE) refreshPpStatus()
        }
    }

    fun refreshPpStatus() {
        viewModelScope.launch {
            val status = runCatching { ppModels.status() }.getOrNull()
            _ppStatus.value = when {
                status == null -> "状态未知"
                status.ready -> "已就绪 · ${status.bytes / 1024 / 1024} MB"
                else -> "未下载：${status.missing.joinToString("、")}"
            }
        }
    }

    fun downloadPpModels() {
        if (_ppBusy.value) return
        _ppBusy.value = true
        viewModelScope.launch {
            when (val r = ppModels.download { done, total, label ->
                _ppStatus.value = "$label（$done/$total）"
            }) {
                is WbResult.Ok -> refreshPpStatus()
                is WbResult.Err -> _ppStatus.value = r.message
            }
            _ppBusy.value = false
        }
    }

    fun deletePpModels() {
        viewModelScope.launch {
            runCatching { ppModels.deleteAll() }
            refreshPpStatus()
        }
    }

    // ---------------------------------------------------------------- GLM-OCR（云端）

    val glmKeyConfigured: StateFlow<Boolean> = glmKey.configured.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = false,
    )

    private val _glmTest = MutableStateFlow<String?>(null)
    val glmTest: StateFlow<String?> = _glmTest.asStateFlow()

    fun saveGlmKey(plain: String) {
        viewModelScope.launch {
            runCatching { glmKey.save(plain) }
            _glmTest.value = null
        }
    }

    fun clearGlmKey() {
        viewModelScope.launch {
            runCatching { glmKey.clear() }
            _glmTest.value = null
        }
    }

    /** 真调一次 GLM-OCR（会上传一张小图，可能产生极少量费用）。 */
    fun testGlmOcr() {
        _glmTest.value = "测试中…（会上传一张小图，可能产生少量费用）"
        viewModelScope.launch {
            _glmTest.value = when (val r = glmOcr.selfTest()) {
                is WbResult.Ok -> r.value
                is WbResult.Err -> r.message
            }
        }
    }

    // ---------------------------------------------------------------- 后台识别任务

    /** 进行中的后台任务数。 */
    val activeTasks: StateFlow<Int> = taskQueue.observeActiveCount().stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = 0,
    )

    /** 批量重识别会处理多少道题：有图片、且不是「仅图片」题。 */
    val reocrTargetCount: StateFlow<Int> = questionRepo.observeAll()
        .map { list ->
            list.count { it.question.imagePath.isNotBlank() && it.question.source != "SCAN_IMAGE" }
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = 0,
        )

    private val _taskMessage = MutableStateFlow<String?>(null)
    val taskMessage: StateFlow<String?> = _taskMessage.asStateFlow()

    fun clearTaskMessage() {
        _taskMessage.value = null
    }

    /** 把历史题目加入后台批量重识别队列（OCR 引擎用当前设置）。 */
    fun startReocr() {
        viewModelScope.launch {
            when (val r = taskQueue.enqueueReocr()) {
                is WbResult.Ok ->
                    _taskMessage.value = "已加入后台任务：批量重识别，完成后会通知你（可在「识别任务」查看进度）"
                is WbResult.Err -> _taskMessage.value = r.message
            }
        }
    }

    // ---------------------------------------------------------------- 超分模型

    val superResolution: StateFlow<Boolean> = appPrefs.superResolution.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = true,
    )

    /** 模型一句话描述：进设置页后才在后台算，不在构造期碰磁盘/模型。 */
    private val _srInfo = MutableStateFlow("EDSR ×4 · 内置模型")
    val srInfo: StateFlow<String> = _srInfo.asStateFlow()

    init {
        viewModelScope.launch {
            _srInfo.value = runCatching { superResolutionEngine.describe() }
                .getOrDefault("EDSR ×4 · 内置模型")
        }
    }

    private val _srTest = MutableStateFlow<String?>(null)
    val srTest: StateFlow<String?> = _srTest.asStateFlow()

    fun setSuperResolution(value: Boolean) {
        viewModelScope.launch { appPrefs.setSuperResolution(value) }
    }

    /** 在这台机器上真跑一次模型，把耗时/失败原因告诉用户。 */
    fun runSrSelfTest() {
        _srTest.value = "自检中…（最多几秒）"
        viewModelScope.launch {
            _srTest.value = when (val r = superResolutionEngine.selfTest()) {
                is WbResult.Ok -> "模型可用：${r.value.tiles} 块共 ${r.value.totalMillis} ms" +
                    "（平均 ${r.value.perTileMillis} ms/块）"
                is WbResult.Err -> r.message
            }
        }
    }

    /** 图片重处理进度；null 表示没在跑。 */
    private val _reprocess = MutableStateFlow<ImageMaintenance.Progress?>(null)
    val reprocess: StateFlow<ImageMaintenance.Progress?> = _reprocess.asStateFlow()

    private val _reprocessMessage = MutableStateFlow<String?>(null)
    val reprocessMessage: StateFlow<String?> = _reprocessMessage.asStateFlow()

    fun clearReprocessMessage() {
        _reprocessMessage.value = null
    }

    /** 把历史题目图统一「摆正 + 白底黑字」。 */
    fun reprocessImages() {
        if (_reprocess.value?.running == true) return
        viewModelScope.launch {
            _reprocessMessage.value = null
            when (val r = maintenance.reprocessAll { p -> _reprocess.value = p }) {
                is WbResult.Ok -> {
                    val p = r.value
                    _reprocess.value = null
                    _reprocessMessage.value = "处理完成：成功 ${p.done - p.failed} 张" +
                        if (p.failed > 0) "，失败 ${p.failed} 张" else ""
                }
                is WbResult.Err -> {
                    _reprocess.value = null
                    _reprocessMessage.value = r.message
                }
            }
        }
    }

    val profiles: StateFlow<List<ApiProfileEntity>> =
        repo.observeProfiles().stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = emptyList(),
        )

    val themeMode: StateFlow<ThemeMode> = themePrefs.mode.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = ThemeMode.SYSTEM,
    )

    val uiStyle: StateFlow<UiStyle> = themePrefs.uiStyle.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = UiStyle.MIUIX,
    )

    fun setThemeMode(mode: ThemeMode) {
        viewModelScope.launch { themePrefs.setMode(mode) }
    }

    fun setUiStyle(style: UiStyle) {
        viewModelScope.launch { themePrefs.setUiStyle(style) }
    }
}
