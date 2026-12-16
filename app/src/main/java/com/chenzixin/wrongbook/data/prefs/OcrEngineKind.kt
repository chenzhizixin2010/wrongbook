package com.chenzixin.wrongbook.data.prefs

/**
 * OCR 引擎选择。
 *
 * - [MLKIT]：捆绑版 ML Kit 中文识别，随 APK 安装、离线可用（默认）
 * - [PADDLE]：PaddleOCR PP-OCRv4（ONNX），模型首次使用时下载；对手写和竖排更稳，
 *   但多了一层模型管理，属于「可选增强」
 * - [GLM]：智谱 GLM-OCR 云端文档解析，需要单独的 API Key、按量计费；
 *   手写/公式/表格更准，但速度取决于网络，失败会自动回退本地 ML Kit
 */
enum class OcrEngineKind(
    val label: String,
    val summary: String,
) {
    MLKIT(
        label = "ML Kit 中文",
        summary = "随 APK 安装，离线可用，速度快",
    ),
    PADDLE(
        label = "PaddleOCR（PP-OCRv4）",
        summary = "需要下载 15MB 模型；手写、竖排更稳，速度慢一些",
    ),
    GLM(
        label = "GLM-OCR（智谱云端）",
        summary = "需填写智谱 API Key；图片会上传、按量计费，手写/公式/表格更准，较慢",
    ),
    ;

    companion object {
        fun fromKey(key: String?): OcrEngineKind =
            entries.firstOrNull { it.name == key } ?: MLKIT
    }
}
