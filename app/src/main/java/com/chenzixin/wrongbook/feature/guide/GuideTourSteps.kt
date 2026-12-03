package com.chenzixin.wrongbook.feature.guide

/** 互动教学当前处在哪个阶段。 */
enum class GuideTourPhase {
    WELCOME,
    TARGET,
    DONE,
}

/** 教学步骤需要落到的顶层页面。 */
enum class GuideTourRoute {
    HOME,
    SCAN,
    CHAT,
    GENERATE,
    SETTINGS,
}

/**
 * 一步互动教学。
 *
 * [targetId] 对应页面上 `Modifier.tutorialAnchor(targetId)` 注册的真实控件；
 * 用户点中高亮区域后才会进入下一步。`openRoute` 用于底部 Tab 步骤（点了真的切 Tab），
 * 其余步骤只演示、不执行真实操作（不拍照、不建会话、不生成）。
 */
data class GuideTourStep(
    val id: String,
    val phase: GuideTourPhase,
    val number: Int,
    val title: String,
    val body: String,
    val targetId: String? = null,
    val prepareRoute: GuideTourRoute? = null,
    val openRoute: GuideTourRoute? = null,
)

/**
 * 首次使用的互动教学脚本：欢迎 → 8 个真实按钮 → 完成。
 *
 * 顺序按「题库 → 扫描 → AI 对话 → 生成 → 设置」排；每个 Target 步骤进入前
 * 会把页面准备到 `prepareRoute`，保证高亮控件一定在屏幕上。
 */
object GuideTourSteps {

    const val TARGET_COUNT = 8

    val all: List<GuideTourStep> = listOf(
        GuideTourStep(
            id = "welcome",
            phase = GuideTourPhase.WELCOME,
            number = 0,
            title = "用 1 分钟认识 Errata",
            body = "接下来会依次高亮真实按钮。每一步都需要你点一下高亮的位置，才会继续。" +
                "拍照、保存、生成这类动作在演练中只演示，不会真的执行。",
        ),
        GuideTourStep(
            id = "home.new",
            phase = GuideTourPhase.TARGET,
            number = 1,
            title = "右上角「+」：手动建题",
            body = "没拍到也不怕：这里可以用纯文字建题。点一下高亮的「+」，我们继续。",
            targetId = "home.new",
            prepareRoute = GuideTourRoute.HOME,
        ),
        GuideTourStep(
            id = "tab.scan",
            phase = GuideTourPhase.TARGET,
            number = 2,
            title = "第一步：从「扫描」开始",
            body = "点底部高亮的「扫描」，把一整页错题拍下来。",
            targetId = "tab.scan",
            prepareRoute = GuideTourRoute.HOME,
            openRoute = GuideTourRoute.SCAN,
        ),
        GuideTourStep(
            id = "scan.start",
            phase = GuideTourPhase.TARGET,
            number = 3,
            title = "拍照按钮：立即扫描",
            body = "真正使用时点它拍照；识别后可框选题目、打标签再入库。这一步只演示，不会打开相机。",
            targetId = "scan.start",
            prepareRoute = GuideTourRoute.SCAN,
        ),
        GuideTourStep(
            id = "tab.chat",
            phase = GuideTourPhase.TARGET,
            number = 4,
            title = "第二步：「AI 对话」",
            body = "点底部「AI 对话」；配好模型后可以讲题、整理错题、出同类题。",
            targetId = "tab.chat",
            prepareRoute = GuideTourRoute.SCAN,
            openRoute = GuideTourRoute.CHAT,
        ),
        GuideTourStep(
            id = "chat.new",
            phase = GuideTourPhase.TARGET,
            number = 5,
            title = "新建对话在右上角",
            body = "点右上角「+」开一个新会话；也可以从题库带题进来问。这一步不会真的创建会话。",
            targetId = "chat.new",
            prepareRoute = GuideTourRoute.CHAT,
        ),
        GuideTourStep(
            id = "tab.generate",
            phase = GuideTourPhase.TARGET,
            number = 6,
            title = "第三步：「生成」练习卷",
            body = "点底部「生成」，按标签把错题整理成可打印练习卷。",
            targetId = "tab.generate",
            prepareRoute = GuideTourRoute.CHAT,
            openRoute = GuideTourRoute.GENERATE,
        ),
        GuideTourStep(
            id = "generate.start",
            phase = GuideTourPhase.TARGET,
            number = 7,
            title = "生成按钮在页面底部",
            body = "选好标签、题量、答案后点它生成；预览后可打印或存 PDF。这一步不会真的生成。",
            targetId = "generate.start",
            prepareRoute = GuideTourRoute.GENERATE,
        ),
        GuideTourStep(
            id = "tab.settings",
            phase = GuideTourPhase.TARGET,
            number = 8,
            title = "最后：所有设置都在这里",
            body = "点底部「设置」：API、标签、外观、备份、使用手册都在这里。",
            targetId = "tab.settings",
            prepareRoute = GuideTourRoute.GENERATE,
            openRoute = GuideTourRoute.SETTINGS,
        ),
        GuideTourStep(
            id = "done",
            phase = GuideTourPhase.DONE,
            number = 0,
            title = "教学完成，开始用吧",
            body = "你已经认识了主要入口。不配 AI 也能用本地 OCR、题库和练习卷；题目、图片和对话只存在本机。",
        ),
    )
}
