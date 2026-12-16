package com.chenzixin.wrongbook.data.ocr

import com.chenzixin.wrongbook.data.prefs.AppPrefs
import com.chenzixin.wrongbook.data.security.CryptoStore
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/**
 * GLM-OCR（智谱云端）的 API Key 保管处。
 *
 * 它和「模型与 API」里的通用 Profile 是两回事：GLM-OCR 走的是单独的
 * `/paas/v4/layout_parsing` 接口，不复用 OpenAI 兼容的 baseUrl / 模型名。
 * Key 只在 DataStore 里存密文（[CryptoStore] + Android Keystore），
 * 明文只在调用接口的那一刻出现在内存里。
 */
@Singleton
class GlmOcrKeyStore @Inject constructor(
    private val prefs: AppPrefs,
    private val crypto: CryptoStore,
) {

    /** 是否已保存 Key（不判断能否解密，只用于 UI 显示「已配置」）。 */
    val configured: Flow<Boolean> = prefs.glmOcrKeyEnc.map { it.isNotBlank() }

    /** 保存明文 Key（先加密再落盘）；传空串表示清除。 */
    suspend fun save(plain: String) {
        val trimmed = plain.trim()
        prefs.setGlmOcrKeyEnc(if (trimmed.isEmpty()) "" else crypto.encrypt(trimmed))
    }

    suspend fun clear() = prefs.setGlmOcrKeyEnc("")

    /** 取明文 Key；未配置或解密失败（换机/密钥被清除）返回 null。 */
    suspend fun key(): String? {
        val enc = prefs.glmOcrKeyEnc.first()
        if (enc.isBlank()) return null
        return crypto.decrypt(enc)?.trim()?.takeIf { it.isNotEmpty() }
    }
}
