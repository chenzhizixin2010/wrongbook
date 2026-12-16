package com.chenzixin.wrongbook.feature.scan

import android.graphics.Bitmap
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.chenzixin.wrongbook.core.WbResult
import com.chenzixin.wrongbook.data.local.QuestionImageStore
import com.chenzixin.wrongbook.data.local.entity.QuestionEntity
import com.chenzixin.wrongbook.data.local.entity.TagEntity
import com.chenzixin.wrongbook.data.ocr.OcrTaskQueue
import com.chenzixin.wrongbook.data.ocr.RoutingOcrEngine
import com.chenzixin.wrongbook.data.ocr.VisionQuestionSegmenter
import com.chenzixin.wrongbook.data.repository.QuestionRepository
import com.chenzixin.wrongbook.data.repository.SettingsRepository
import com.chenzixin.wrongbook.data.repository.TagRepository
import com.chenzixin.wrongbook.data.scan.ScanPlan
import com.chenzixin.wrongbook.data.scan.ScanPlanProvider
import com.chenzixin.wrongbook.data.scan.ScanQuestionWriter
import com.chenzixin.wrongbook.domain.scan.NormRect
import com.chenzixin.wrongbook.domain.scan.QuestionRegion
import com.chenzixin.wrongbook.domain.scan.QuestionSegmenter
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

@HiltViewModel
class ScanViewModel @Inject constructor(
    private val ocr: RoutingOcrEngine,
    private val orienter: com.chenzixin.wrongbook.data.ocr.OcrOrienter,
    private val vision: VisionQuestionSegmenter,
    private val settings: SettingsRepository,
    private val imageStore: QuestionImageStore,
    private val questionRepo: QuestionRepository,
    private val tagRepo: TagRepository,
    private val writer: ScanQuestionWriter,
    private val taskQueue: OcrTaskQueue,
    planProvider: ScanPlanProvider,
) : ViewModel() {

    /** 当前配置下，下一次扫描会走哪些云端/本地路径（文案与费用确认都读它）。 */
    val plan: StateFlow<ScanPlan> = planProvider.plan.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = ScanPlan(),
    )

    enum class Stage { Idle, Recognizing, Selecting, Saving, Done, Queued }

    data class UiState(
        val stage: Stage = Stage.Idle,
        val bitmap: Bitmap? = null,
        val regions: List<QuestionRegion> = emptyList(),
        val selected: Set<Int> = emptySet(),
        val tags: List<TagEntity> = emptyList(),
        val selectedTagIds: Set<Long> = emptySet(),
        val message: String? = null,
        val savedCount: Int = 0,
        val progress: String? = null,
        /** 本次识别实际用的引擎，如「云端 · AI 识图（deepseek-flash）」「本地 · ML Kit」 */
        val engine: String = "",
        /** 本次识别是否调用过云端（可能产生费用） */
        val cloudUsed: Boolean = false,
        /** OCR 文本分析出的推荐标签 */
        val suggestedTags: List<com.chenzixin.wrongbook.domain.tag.TagRecommender.Suggestion> = emptyList(),
    )

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            runCatching { tagRepo.observeAll().first() }
                .onSuccess { tags -> _state.update { it.copy(tags = tags) } }
        }
    }

    /**
     * @param allowCloud 本次是否允许调用云端（AI 视觉模型 / GLM-OCR）。
     *        用户在拍照前的确认弹窗里选择「仅用本地」时为 false，此时不读 Key、不打云端接口。
     */
    fun onCaptured(bitmap: Bitmap, allowCloud: Boolean = true) {
        if (_state.value.stage == Stage.Recognizing) return
        _state.update { it.copy(stage = Stage.Recognizing, bitmap = bitmap, message = null) }
        viewModelScope.launch {
            try {
                // 横着拍竖版试卷时，先自动转正再识别，否则 OCR 全是竖排碎片
                val upright = autoOrient(bitmap)
                val active = if (allowCloud) settings.resolveActive() else null
                val hasProfile = allowCloud && active == null && runCatching {
                    settings.observeProfiles().first().isNotEmpty()
                }.getOrDefault(false)
                var regions: List<QuestionRegion>? = null
                var engine = "本地识别"
                var cloudUsed = false

                // 第一层：配置了视觉模型就先用它（失败/为空自动降级，但要把原因说出来）
                var visionTried = false
                var visionError: String? = null
                if (active != null && active.profile.visionModel.isNotBlank()) {
                    visionTried = true
                    val outcome = runCatching {
                        vision.segment(active.profile, active.apiKey, upright)
                    }.getOrNull()
                    when (outcome) {
                        is WbResult.Ok -> {
                            val value = outcome.value
                            if (value.any { it.text.isNotBlank() }) {
                                regions = value
                            } else {
                                visionError = "模型返回了题目框但没有文字"
                            }
                        }
                        is WbResult.Err -> visionError = outcome.message
                        null -> visionError = "调用过程抛出异常"
                    }
                    if (!regions.isNullOrEmpty()) {
                        engine = "云端 · AI 识图（${active.profile.visionModel.trim()}）"
                        cloudUsed = true
                    }
                }

                // 第二层：OCR 引擎 + 规则切分；本次选「仅本地」时强制走本地引擎
                var fallbackHint: String? = null
                if (regions.isNullOrEmpty()) {
                    val outcome = if (allowCloud) {
                        ocr.recognizeWithInfo(upright)
                    } else {
                        ocr.recognizeLocalOutcome(upright)
                    }
                    regions = QuestionSegmenter.segment(outcome.result)
                    engine = outcome.label
                    cloudUsed = outcome.cloud
                    // 降级/说明要让用户知道原因，否则只会觉得「识别很烂」或「怎么扣费了」
                    fallbackHint = when {
                        visionTried ->
                            "AI 识图失败：${visionError ?: "模型没返回可解析的题目"}。已改用 ${outcome.label}，文字可在详情页手动改。"
                        // 有配置但读不到 Key：多半是输了 Key 却忘了点保存
                        hasProfile ->
                            "有 API 配置但没读到 Key，AI 识图用不了。去「设置 → 模型与 API」重新贴 Key 并点保存。"
                        else ->
                            "本次识别方式：${outcome.label}。想更准可以在设置里配置支持图片的模型（如 deepseek-flash、豆包）。"
                    }
                    if (outcome.notice != null) {
                        fallbackHint = listOfNotNull(fallbackHint, outcome.notice).joinToString("\n")
                    }
                }

                if (regions.isEmpty()) {
                    _state.update {
                        it.copy(stage = Stage.Idle, message = "没识别到题目，靠近一点、拍清楚再试")
                    }
                    return@launch
                }
                val selectable = regions.indices.filter { !regions[it].isSectionHeader }.toSet()
                // 用全部识别文本推一次标签，纯离线规则，不花钱
                val allText = regions.joinToString("\n") { it.text }
                val suggested = runCatching {
                    com.chenzixin.wrongbook.domain.tag.TagRecommender.suggest(allText)
                }.getOrDefault(emptyList())

                _state.update {
                    it.copy(
                        stage = Stage.Selecting,
                        regions = regions,
                        selected = selectable,
                        engine = engine,
                        cloudUsed = cloudUsed,
                        message = fallbackHint,
                        bitmap = upright,
                        suggestedTags = suggested,
                    )
                }
            } catch (t: Throwable) {
                _state.update {
                    it.copy(stage = Stage.Idle, message = "识别失败：${t.message ?: "未知错误"}")
                }
            }
        }
    }

    /** 自动摆正：横拍先转正（判据见 OcrOrienter）。 */
    private suspend fun autoOrient(bitmap: Bitmap): Bitmap = orienter.upright(bitmap)

    fun toggleRegion(index: Int) = _state.update { s ->
        val next = if (index in s.selected) s.selected - index else s.selected + index
        s.copy(selected = next)
    }

    fun selectAll() = _state.update { s ->
        s.copy(selected = s.regions.indices.filter { !s.regions[it].isSectionHeader }.toSet())
    }

    fun invertSelection() = _state.update { s ->
        val all = s.regions.indices.filter { !s.regions[it].isSectionHeader }.toSet()
        s.copy(selected = all - s.selected)
    }

    fun toggleTag(id: Long) = _state.update { s ->
        s.copy(selectedTagIds = if (id in s.selectedTagIds) s.selectedTagIds - id else s.selectedTagIds + id)
    }

    /** 现场新建标签并自动勾选：标签数量不设上限。 */
    fun createTag(name: String) {
        viewModelScope.launch {
            when (val r = tagRepo.create(name = name)) {
                is WbResult.Ok -> {
                    val latest = runCatching { tagRepo.observeAll().first() }.getOrDefault(emptyList())
                    _state.update {
                        it.copy(tags = latest, selectedTagIds = it.selectedTagIds + r.value)
                    }
                }
                is WbResult.Err -> _state.update { it.copy(message = r.message) }
            }
        }
    }

    fun clearMessage() = _state.update { it.copy(message = null) }

    fun onError(message: String) = _state.update { it.copy(stage = Stage.Idle, message = message) }

    /** 放弃当前照片，回到取景。 */
    fun discard() = _state.update { s ->
        s.copy(stage = Stage.Idle, bitmap = null, regions = emptyList(), selected = emptySet())
    }

    /**
     * 后台识别（issue #3）：页面图暂存后交给 WorkManager，识别完自动入库并通过系统通知提醒。
     * 入队成功后 stage 停在 [Stage.Queued]，由相机页返回扫描 Tab。
     */
    fun startBackgroundScan(bitmap: Bitmap, allowCloud: Boolean = true) {
        if (_state.value.stage == Stage.Saving || _state.value.stage == Stage.Recognizing) return
        _state.update { it.copy(stage = Stage.Queued, bitmap = bitmap, message = null) }
        viewModelScope.launch {
            when (val r = taskQueue.enqueueScan(bitmap, allowCloud = allowCloud)) {
                is WbResult.Ok -> Unit
                is WbResult.Err -> _state.update { it.copy(stage = Stage.Idle, message = r.message) }
            }
        }
    }

    /**
     * 只存图片、不做 OCR（issue #5）。
     *
     * 整页原样入库，source 记为 `SCAN_IMAGE`，并自动挂上「仅图片」标签方便单独查看。
     * 这类题不参与「历史题目批量重识别」。
     */
    fun saveImageOnly(bitmap: Bitmap) {
        if (_state.value.stage == Stage.Saving) return
        _state.update { it.copy(stage = Stage.Saving, bitmap = bitmap, message = null, progress = null) }
        viewModelScope.launch {
            val failure = runCatching {
                val saved = when (val r = imageStore.saveCrop(bitmap, NormRect(0f, 0f, 1f, 1f))) {
                    is WbResult.Ok -> r.value
                    is WbResult.Err -> error(r.message)
                }
                val tagIds = when (val tag = tagRepo.ensureTag("仅图片")) {
                    is WbResult.Ok -> listOf(tag.value)
                    is WbResult.Err -> emptyList()
                }
                val entity = QuestionEntity(
                    imagePath = saved.imagePath,
                    thumbPath = saved.thumbPath,
                    rawOcrText = "",
                    source = "SCAN_IMAGE",
                )
                when (val r = questionRepo.add(entity, tagIds)) {
                    is WbResult.Ok -> Unit
                    is WbResult.Err -> error(r.message)
                }
            }.exceptionOrNull()
            if (failure != null) {
                _state.update { it.copy(stage = Stage.Idle, message = "保存失败：${failure.message ?: "未知错误"}") }
            } else {
                _state.update { it.copy(stage = Stage.Done, savedCount = 1, progress = null) }
            }
        }
    }

    fun save() {
        val s = _state.value
        val bitmap = s.bitmap ?: return
        val chosen = s.regions.filterIndexed { i, r -> i in s.selected && !r.isSectionHeader }
        if (chosen.isEmpty()) {
            _state.update { it.copy(message = "至少选一道题") }
            return
        }
        _state.update { it.copy(stage = Stage.Saving, progress = "0/${chosen.size}") }
        viewModelScope.launch {
            val summary = writer.save(
                page = bitmap,
                regions = chosen,
                tagIds = s.selectedTagIds.toList(),
                source = "SCAN",
                onProgress = { done, total ->
                    _state.update { it.copy(progress = "$done/$total") }
                },
            )
            _state.update {
                it.copy(
                    stage = Stage.Done,
                    savedCount = summary.saved,
                    progress = null,
                    message = if (summary.failed == 0) null else "有 ${summary.failed} 道题保存失败",
                )
            }
        }
    }

    fun reset() {
        _state.update { UiState(tags = it.tags) }
    }

    /** 采纳推荐标签：同名标签存在就直接勾选，不存在则新建后勾选。 */
    fun applySuggestedTag(name: String) {
        viewModelScope.launch {
            val existing = _state.value.tags.firstOrNull { it.name.equals(name, ignoreCase = true) }
            if (existing != null) {
                if (existing.id !in _state.value.selectedTagIds) toggleTag(existing.id)
                return@launch
            }
            when (val r = tagRepo.create(name = name)) {
                is WbResult.Ok -> {
                    val latest = runCatching { tagRepo.observeAll().first() }.getOrDefault(emptyList())
                    _state.update {
                        it.copy(tags = latest, selectedTagIds = it.selectedTagIds + r.value)
                    }
                }
                is WbResult.Err -> _state.update { it.copy(message = r.message) }
            }
        }
    }
}
