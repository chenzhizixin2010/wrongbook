package com.chenzixin.wrongbook.feature.scan

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import com.chenzixin.wrongbook.ui.component.WbIcon
import com.chenzixin.wrongbook.ui.component.WbListRow
import com.chenzixin.wrongbook.ui.component.WbPageHeader
import com.chenzixin.wrongbook.ui.component.WbPrimaryButton
import com.chenzixin.wrongbook.ui.component.WbSection
import com.chenzixin.wrongbook.ui.component.WbText
import com.chenzixin.wrongbook.ui.component.WbTextButton
import com.chenzixin.wrongbook.data.prefs.OcrEngineKind
import com.chenzixin.wrongbook.data.prefs.UiStyle
import com.chenzixin.wrongbook.ui.theme.wbColors
import com.chenzixin.wrongbook.ui.theme.wbUiStyle
import com.chenzixin.wrongbook.ui.tutorial.tutorialAnchor
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Notes
import top.yukonga.miuix.kmp.icon.extended.Ok
import top.yukonga.miuix.kmp.icon.extended.Scan
import top.yukonga.miuix.kmp.icon.extended.Search

/**
 * 扫描 Tab：HyperOS 极简入口。
 *
 * 去掉取景框插画、渐变圆钮和玻璃卡；只保留「图标 + 说明 + 一个主按钮 + 内嵌列表」。
 * 真正的拍照页是 [CameraCaptureScreen]。
 *
 * 重要（0.15.0，issue #1）：页面上的「本地 / 云端」文案必须跟着真实配置走 ——
 * 配了视觉模型或选了 GLM-OCR 时，这里会明确写出会上传图片、可能产生 API 费用。
 */
@Composable
fun ScanTabScreen(
    onStartCapture: () -> Unit,
    onStartImageOnly: () -> Unit = {},
    onOpenTasks: () -> Unit = {},
    vm: ScanTabViewModel = hiltViewModel(),
) {
    val c = wbColors()
    val plan by vm.plan.collectAsState()

    val ocrTitle = when {
        plan.ocrEngine == OcrEngineKind.GLM && plan.glmKeyConfigured -> "云端 OCR · GLM-OCR"
        plan.ocrEngine == OcrEngineKind.PADDLE -> "本地 OCR · PaddleOCR"
        else -> "本地 OCR · ML Kit"
    }
    val ocrSubtitle = when {
        plan.ocrEngine == OcrEngineKind.GLM && plan.glmKeyConfigured ->
            "智谱云端；按量计费，失败自动回退本地 ML Kit"
        plan.ocrEngine == OcrEngineKind.GLM ->
            "已选 GLM-OCR 但还没填 API Key，实际使用本地 ML Kit"
        plan.ocrEngine == OcrEngineKind.PADDLE ->
            "本地运行，模型需先在设置里下载（约 15MB）；缺失时回退 ML Kit"
        else -> "ML Kit 中文模型内置，断网可用"
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(bottom = 12.dp),
    ) {
        WbPageHeader(
            title = "扫描",
            kicker = if (plan.usesCloud) "拍照识字 · 云端识别（可能产生费用）" else "拍照识字 · 本地完成",
            subtitle = "一整页拍下来，自动切成一道道题",
        )

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 32.dp, vertical = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (wbUiStyle() == UiStyle.MD3E) {
                Box(
                    modifier = Modifier
                        .size(104.dp)
                        .clip(RoundedCornerShape(34.dp))
                        .background(c.tintSoft),
                    contentAlignment = Alignment.Center,
                ) {
                    WbIcon(
                        imageVector = MiuixIcons.Scan,
                        contentDescription = null,
                        modifier = Modifier.size(48.dp),
                        tint = c.accent,
                    )
                }
            } else {
                WbIcon(
                    imageVector = MiuixIcons.Scan,
                    contentDescription = null,
                    modifier = Modifier.size(64.dp),
                    tint = c.accent,
                )
            }
            Spacer(Modifier.height(16.dp))
            WbText(
                text = "把整页错题拍下来",
                fontSize = 18.sp,
                fontWeight = FontWeight.Medium,
                color = c.label,
            )
            Spacer(Modifier.height(6.dp))
            WbText(
                text = "自动识别题号并框出每一道题，选中的才会入库",
                fontSize = 14.sp,
                lineHeight = 20.sp,
                color = c.secondaryLabel,
            )
            Spacer(Modifier.height(18.dp))
            WbPrimaryButton(
                text = "立即扫描",
                onClick = onStartCapture,
                modifier = Modifier.tutorialAnchor("scan.start"),
                icon = MiuixIcons.Scan,
            )
            Spacer(Modifier.height(6.dp))
            WbTextButton(
                text = "只存图片（不识别 · 加「仅图片」标签）",
                onClick = onStartImageOnly,
            )
            Spacer(Modifier.height(6.dp))
            WbText(
                text = if (plan.usesCloud) {
                    "本次会调用 ${plan.cloudDetail}；图片会上传，可能产生 API 费用。拍照前会先让你确认。"
                } else {
                    "识别在手机上完成 · 图片不上传"
                },
                fontSize = 11.sp,
                lineHeight = 16.sp,
                color = c.secondaryLabel,
            )
        }

        WbSection(header = "能力") {
            WbListRow(
                title = ocrTitle,
                subtitle = ocrSubtitle,
                icon = MiuixIcons.Notes,
            )
            plan.visionModel?.let { model ->
                WbListRow(
                    title = "云端 AI 识图 · $model",
                    subtitle = "优先使用；图片会上传并按服务商计费，失败自动回退 OCR",
                    icon = MiuixIcons.Search,
                )
            }
            WbListRow(
                title = "智能切题",
                subtitle = "按题号切分，透视自动矫正",
                icon = MiuixIcons.Search,
            )
            WbListRow(
                title = "框选入库",
                subtitle = "题号自动编号，可多选、可打标签",
                icon = MiuixIcons.Ok,
                showDivider = false,
            )
        }

        WbSection(header = "后台") {
            WbListRow(
                title = "识别任务",
                subtitle = "后台识别、历史题目批量重识别的进度与结果",
                showDivider = false,
                onClick = onOpenTasks,
            )
        }

        WbSection(header = "流程") {
            WbListRow(
                title = "1. 对准整页",
                subtitle = "尽量铺平、光线均匀，四角都在画面内",
            )
            WbListRow(
                title = "2. 点按快门",
                subtitle = "自动矫正透视并识别题目区域",
            )
            WbListRow(
                title = "3. 框选入库",
                subtitle = "选中的题才会保存到题库",
                showDivider = false,
            )
        }

        WbText(
            text = if (plan.usesCloud) {
                "按当前设置，识别会把图片发送给「${plan.cloudDetail}」，按服务商价格计费；每次拍照前都会先确认。" +
                    "在确认弹窗里选「仅用本地」则只在本机识别、不上传。"
            } else {
                "识别在本机完成，图片不会上传。只有你主动使用 AI 对话 / AI 整理 / AI 出题，或把 OCR 引擎切到 GLM-OCR 时才会联网。"
            },
            modifier = Modifier.padding(horizontal = 28.dp, vertical = 10.dp),
            fontSize = 11.sp,
            lineHeight = 16.sp,
            color = c.secondaryLabel,
        )
    }
}
