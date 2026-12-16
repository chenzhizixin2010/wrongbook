package com.chenzixin.wrongbook.data.scan

import com.chenzixin.wrongbook.data.ocr.GlmOcrKeyStore
import com.chenzixin.wrongbook.data.prefs.AppPrefs
import com.chenzixin.wrongbook.data.prefs.OcrEngineKind
import com.chenzixin.wrongbook.data.repository.SettingsRepository
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map

/**
 * 「下一次扫描到底会走哪些路径」的单一事实来源。
 *
 * 扫描页的文案、相机页的确认弹窗、识别完成后的来源标签都读这一个对象，
 * 避免出现「界面写本地、实际调了云端」这种表述与实际不符的情况。
 */
data class ScanPlan(
    /** 会优先使用的云端视觉模型；null = 不调用 */
    val visionModel: String? = null,
    /** 视觉模型所属的配置名（只用于提示） */
    val visionProvider: String? = null,
    /** 视觉失败后 OCR 是否走 GLM-OCR 云端 */
    val glmOcr: Boolean = false,
    /** 用户选择的 OCR 引擎 */
    val ocrEngine: OcrEngineKind = OcrEngineKind.MLKIT,
    /** GLM-OCR 是否已配置 Key */
    val glmKeyConfigured: Boolean = false,
) {
    /** 本次扫描是否会调用任何云端服务（可能产生费用）。 */
    val usesCloud: Boolean get() = visionModel != null || glmOcr

    /** 会走云端的环节，用于提示文案。 */
    val cloudDetail: String
        get() = buildList {
            if (visionModel != null) add("AI 视觉模型「$visionModel」")
            if (glmOcr) {
                if (visionModel != null) add("失败后的 GLM-OCR") else add("GLM-OCR")
            }
        }.joinToString("；")

    /** 本地 OCR 引擎名（用于文案）。 */
    val localOcrName: String
        get() = when {
            ocrEngine == OcrEngineKind.PADDLE -> "PaddleOCR"
            else -> "ML Kit"
        }
}

@Singleton
class ScanPlanProvider @Inject constructor(
    private val settings: SettingsRepository,
    private val appPrefs: AppPrefs,
    private val glmKey: GlmOcrKeyStore,
) {

    val plan: Flow<ScanPlan> = combine(
        // resolveActive 会真的解密 Key；解不出来就说明视觉模型这次用不了，不能写进「会调用云端」的提示里
        settings.observeProfiles().map { runCatching { settings.resolveActive() }.getOrNull() },
        appPrefs.ocrEngine,
        glmKey.configured,
    ) { active, engine, glmReady ->
        val vision = active?.profile?.visionModel?.trim()?.takeIf { it.isNotEmpty() }
        ScanPlan(
            visionModel = vision,
            visionProvider = if (vision != null) active.profile.name else null,
            glmOcr = engine == OcrEngineKind.GLM && glmReady,
            ocrEngine = engine,
            glmKeyConfigured = glmReady,
        )
    }
}
