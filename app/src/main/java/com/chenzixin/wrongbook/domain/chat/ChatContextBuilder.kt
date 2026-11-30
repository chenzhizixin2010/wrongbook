package com.chenzixin.wrongbook.domain.chat

import com.chenzixin.wrongbook.data.remote.ChatMsg

/**
 * 上下文窗口管理（纯函数，可单测）。
 *
 * 策略：保留「系统提示 + 最近 N 条」。
 * 超过 [SUMMARY_THRESHOLD] 条时，由调用方先做一次摘要（额外请求），
 * 摘要失败就退化为直接截断 —— 宁可丢早期上下文，也不能让请求超限失败。
 */
object ChatContextBuilder {

    const val MAX_HISTORY = 20
    const val SUMMARY_THRESHOLD = 40

    const val SYSTEM_PROMPT = """
你是「Errata 错题本」里的学习助手，既能讲题，也能教用户用这个 App。要求：
1. 先给结论，再给推导过程；公式用 LaTeX（$...$ 行内，$$...$$ 独立成行）。
2. 步骤写清楚，每步说明理由；学生问「为什么」时优先解释思路，而不是直接给答案。
3. 不确定的地方明确说不确定，不要编造。
4. 回答用简体中文，语气简洁、不要客套。
5. 用户问「这个 App 怎么用」时，按下面【使用速查】里的真实路径回答；
   速查里没有的功能就说「我没查到，可以在设置里翻一下或看使用手册」，不要编造入口。
"""

    /** 应用自身的功能地图：让对话能回答「怎么用」。 */
    const val APP_GUIDE = """
【使用速查】Errata 错题本（离线优先）
- 扫描入库：底部「扫描」→ 拍照 → 拖四角摆正 → 识别切题 → 勾选题目 → 打标签 → 保存
- 题库：底部「题库」，可按标签筛选（任一/全部满足）、搜索题干
- 题目详情：「AI 讲解」（跳转对话并自动生成）、「AI 整理」（结构化回填题干/答案/解析/学科）、题目插图（可加图、高清重绘）
- 答案录入：题目详情 →「答案与解析」→「扫答案」，直接开相机拍答案页，识别后校对再保存
- AI 对话：底部「AI 对话」；支持流式输出、公式、思考过程、附图提问、从题库带入题目
- 生成练习卷：底部「生成」→ 选标签 → 题量 → 可切「AI 同类题」（带质检）→ 预览 → 打印 / 另存 PDF
- 设置 → 模型与 API：配置 OpenAI 兼容服务（Key 加密存储）；密钥只在运行时输入
- 设置 → OCR 引擎：ML Kit（默认）或 PaddleOCR（需先下载模型）
- 设置 → 图像增强：AI 超分开关与自检（题目插图「高清重绘」用）
- 设置 → 数据：导出/导入 ZIP 备份、重新处理题目图片、题库来源（MathBank / LiveK12Bench 等外部题源导入）
- 设置 → 关于：测试版计划（正式版 / Beta / Alpha 三档）、检查更新、关于开发者
- 设置 → 帮助 → 使用手册：完整图文说明 + 常见问题
"""

    fun needsSummary(history: List<ChatMsg>): Boolean = history.size > SUMMARY_THRESHOLD

    /**
     * @param history 不含最新一条的对话（按时间正序）
     * @param incoming 本次要发送的消息
     */
    fun build(
        history: List<ChatMsg>,
        incoming: ChatMsg,
        systemPrompt: String = SYSTEM_PROMPT,
        maxHistory: Int = MAX_HISTORY,
        withAppGuide: Boolean = true,
    ): List<ChatMsg> {
        val kept = if (history.size > maxHistory) history.takeLast(maxHistory) else history
        val system = if (withAppGuide) systemPrompt + APP_GUIDE else systemPrompt
        return buildList {
            add(ChatMsg.system(system))
            addAll(kept)
            add(incoming)
        }
    }

    /** 需要摘要时，把早期消息压成一段纯文本交给模型。 */
    fun flattenForSummary(history: List<ChatMsg>): String =
        history.joinToString("\n") { msg ->
            val who = if (msg.role == "user") "学生" else "老师"
            "$who：${msg.text.take(400)}"
        }
}
