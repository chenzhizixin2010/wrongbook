package com.chenzixin.wrongbook.data.prefs

/**
 * OCR 引擎选择。
 *
 * - [MLKIT]：捆绑版 ML Kit 中文识别，随 APK 安装、离线可用（默认）
 * - [PADDLE]：PaddleOCR PP-OCRv4（ONNX），模型首次使用时下载；对手写和竖排更稳，
 *   但多了一层模型管理，属于「可选增强」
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
    ;

    companion object {
        fun fromKey(key: String?): OcrEngineKind =
            entries.firstOrNull { it.name == key } ?: MLKIT
    }
}
