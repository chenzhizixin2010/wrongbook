package com.chenzixin.wrongbook.domain.bank

/**
 * 题库来源目录（纯数据 + 纯解析，可单测）。
 *
 * 这里只登记「去哪儿拿」和「能不能商用」，不内置任何题库内容：
 * - 这些项目大多是 AGPL / CC-BY-NC，**不能**随 APK 分发，也不能商用；
 * - 体积也放不下（EduData 9.8 万题、phy-10k 数万题）。
 *
 * 所以 App 的定位是：你去来源页把 JSON 下载下来，用「从文件导入」喂给它。
 */
data class BankSource(
    val id: String,
    val name: String,
    val subtitle: String,
    /** 许可证，原样展示 */
    val license: String,
    /** 是否允许商用（false 时界面会显式提示「仅个人学习」） */
    val commercialOk: Boolean,
    val url: String,
    val note: String,
)

object BankSources {

    val all: List<BankSource> = listOf(
        BankSource(
            id = "mathbank",
            name = "MathBank 专项题库（数学）",
            subtitle = "JudgePeach/math-question-bank · 本地化组卷工作台",
            license = "AGPL-3.0",
            commercialOk = false,
            url = "https://github.com/JudgePeach/math-question-bank",
            note = "高中数学题库与组卷工具，支持 LaTeX 与 A4 排版，附带 AI 解析与公式 OCR。" +
                "AGPL 有传染性：二次分发（含 SaaS）需开源，商用务必先确认。",
        ),
        BankSource(
            id = "classstar",
            name = "高中六科学习大礼包",
            subtitle = "ClassTechStar · 纯前端页面，内置约 1198 道题",
            license = "以项目页声明为准",
            commercialOk = false,
            url = "https://github.com/ClassTechStar",
            note = "语数英物化生六科，可按学科/章节/难度筛选，含错题本与模拟考。" +
                "题量有限且偏向广东考情，适合作为补充题源。",
        ),
        BankSource(
            id = "livek12bench",
            name = "LiveK12Bench",
            subtitle = "Shawn-wxh/livek12bench · 中英双语高中理科基准",
            license = "CC-BY-NC-4.0",
            commercialOk = false,
            url = "https://github.com/Shawn-wxh/livek12bench",
            note = "题目源自真实高考卷，含答案、分步解析、知识点与配图，字段最规范。" +
                "NC 明确禁止商业使用。",
        ),
        BankSource(
            id = "edudata",
            name = "EduData",
            subtitle = "guoyx18/EduData · 9.8 万道中文单选题",
            license = "CC-BY-NC-4.0",
            commercialOk = false,
            url = "https://github.com/guoyx18/EduData",
            note = "数理化生史地政七科，格式适合教育模型指令微调；导入前建议先切分成小文件" +
                "（一次导入上限 2000 道）。",
        ),
        BankSource(
            id = "phy10k",
            name = "phy-10k",
            subtitle = "IEEE DataPort · 高中物理选择题/填空题",
            license = "以数据集页声明为准",
            commercialOk = false,
            url = "https://ieee-dataport.org/",
            note = "每道题含文本描述与配图说明，JSON 结构清晰；需要在该站点注册后下载。",
        ),
    )

    fun byId(id: String): BankSource? = all.firstOrNull { it.id == id }
}

/** 归一化后的题目。 */
data class BankQuestion(
    val stem: String,
    val options: String = "",
    val answer: String = "",
    val analysis: String = "",
    val subject: String = "",
    val point: String = "",
) {
    /** 题干 + 选项，写进 refinedText。 */
    val fullStem: String get() = if (options.isBlank()) stem else "$stem\n$options"
}

/**
 * 题库 JSON 解析。
 *
 * 这些数据集的字段命名并不统一（`question` / `stem` / `题目`，`answer` / `答案` …），
 * 所以按「候选键名 + 中英文都认」来读，能认多少算多少，认不出题干的条目直接跳过。
 */
object BankJsonParser {

    private val STEM_KEYS = listOf("question", "stem", "content", "text", "problem", "题目", "题干", "题面")
    private val OPTION_KEYS = listOf("options", "option", "choices", "选项")
    private val ANSWER_KEYS = listOf("answer", "correct_answer", "label", "答案", "参考答案")
    private val ANALYSIS_KEYS = listOf("analysis", "explanation", "solution", "解析", "解答", "详解")
    private val SUBJECT_KEYS = listOf("subject", "subject_name", "学科", "科目")
    private val POINT_KEYS = listOf("knowledge", "knowledge_point", "point", "topic", "知识点", "考点")

    fun parse(json: String): List<BankQuestion> {
        val root = runCatching {
            kotlinx.serialization.json.Json { isLenient = true; ignoreUnknownKeys = true }
                .parseToJsonElement(json)
        }.getOrNull() ?: return emptyList()

        val array = arrayOf(root)
            .mapNotNull { element ->
                when (element) {
                    is kotlinx.serialization.json.JsonArray -> element
                    is kotlinx.serialization.json.JsonObject -> firstArray(element)
                    else -> null
                }
            }
            .firstOrNull() ?: return emptyList()

        return array.mapNotNull { element ->
            val obj = element as? kotlinx.serialization.json.JsonObject ?: return@mapNotNull null
            val stem = text(obj, STEM_KEYS).trim()
            if (stem.isEmpty()) return@mapNotNull null
            BankQuestion(
                stem = stem,
                options = optionsText(obj).trim(),
                answer = text(obj, ANSWER_KEYS).trim(),
                analysis = text(obj, ANALYSIS_KEYS).trim(),
                subject = text(obj, SUBJECT_KEYS).trim(),
                point = text(obj, POINT_KEYS).trim(),
            )
        }
    }

    private fun firstArray(obj: kotlinx.serialization.json.JsonObject): kotlinx.serialization.json.JsonArray? =
        listOf("questions", "data", "items", "list", "题目").firstNotNullOfOrNull { key ->
            runCatching {
                val element = obj[key]
                when (element) {
                    is kotlinx.serialization.json.JsonArray -> element
                    is kotlinx.serialization.json.JsonObject ->
                        firstArray(element) // 有的数据集是 {"data": {"questions": [...]}}
                    else -> null
                }
            }.getOrNull()
        }

    private fun text(obj: kotlinx.serialization.json.JsonObject, keys: List<String>): String {
        keys.forEach { key ->
            val value = obj[key] ?: return@forEach
            when (value) {
                is kotlinx.serialization.json.JsonPrimitive ->
                    value.contentOrNullSafe()?.takeIf { it.isNotBlank() }?.let { return it }
                else -> Unit
            }
        }
        return ""
    }

    /** 选项可能是数组（["A. 1", ...]）或字符串。 */
    private fun optionsText(obj: kotlinx.serialization.json.JsonObject): String {
        OPTION_KEYS.forEach { key ->
            val value = obj[key] ?: return@forEach
            val array = value as? kotlinx.serialization.json.JsonArray
            if (array != null) {
                val letters = "ABCDEFGH"
                return array.mapIndexedNotNull { index, element ->
                    val body = (element as? kotlinx.serialization.json.JsonPrimitive)
                        ?.contentOrNullSafe()?.trim().orEmpty()
                    if (body.isEmpty()) null else "${letters.getOrElse(index) { '?' }}. $body"
                }.joinToString("\n")
            }
            val single = (value as? kotlinx.serialization.json.JsonPrimitive)?.contentOrNullSafe()
            if (!single.isNullOrBlank()) return single
        }
        return ""
    }

    private fun kotlinx.serialization.json.JsonPrimitive.contentOrNullSafe(): String? =
        runCatching { content }.getOrNull()?.takeIf { it != "null" }
}
