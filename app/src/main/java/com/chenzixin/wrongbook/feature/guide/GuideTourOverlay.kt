package com.chenzixin.wrongbook.feature.guide

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.chenzixin.wrongbook.data.prefs.UiStyle
import com.chenzixin.wrongbook.ui.component.WbPrimaryButton
import com.chenzixin.wrongbook.ui.component.WbSurface
import com.chenzixin.wrongbook.ui.component.WbText
import com.chenzixin.wrongbook.ui.component.WbTextButton
import com.chenzixin.wrongbook.ui.theme.wbColors
import com.chenzixin.wrongbook.ui.theme.wbUiStyle
import com.chenzixin.wrongbook.ui.tutorial.TutorialAnchors
import kotlinx.coroutines.delay

/**
 * 互动教学遮罩。
 *
 * 全屏压暗后，在真实控件的位置挖一个圆角洞；只有点中这个洞（或洞外扩 12dp）
 * 才会调用 [onTargetClick]，所以用户必须跟着提示点页面按钮才能继续。
 * 控件位置由页面上的 `Modifier.tutorialAnchor()` 实时上报，四套皮肤共用。
 */
@Composable
fun GuideTourOverlay(
    stepIndex: Int,
    onStart: () -> Unit,
    onTargetClick: () -> Unit,
    onSkipStep: () -> Unit,
    onSkip: () -> Unit,
    onOpenManual: () -> Unit,
    onFinish: () -> Unit,
) {
    val step = GuideTourSteps.all[stepIndex.coerceIn(0, GuideTourSteps.all.lastIndex)]
    val target = step.targetId?.let { TutorialAnchors.rect(it) }
    val c = wbColors()
    val density = LocalDensity.current
    var cardSize by remember(step.id) { mutableStateOf(IntSize.Zero) }
    var waited by remember(step.id) { mutableStateOf(false) }
    val pulse by rememberInfiniteTransition(label = "guidePulse").animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(durationMillis = 1_200), RepeatMode.Reverse),
        label = "guidePulseAlpha",
    )

    LaunchedEffect(step.id) {
        waited = false
        TutorialAnchors.request(step.targetId)
        delay(2_500)
        waited = true
    }

    DisposableEffect(Unit) {
        onDispose { TutorialAnchors.request(null) }
    }

    // 系统返回键等同「退出教学」，不要在教学途中直接退出 App。
    BackHandler { onSkip() }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val safe = WindowInsets.safeDrawing.asPaddingValues()
        val minY = safe.calculateTopPadding() + 12.dp
        val maxY = maxHeight - safe.calculateBottomPadding() - 12.dp
        val cardWidth = minOf(maxWidth - 32.dp, 360.dp)
        val cardHeight = if (cardSize.height == 0) {
            180.dp
        } else {
            with(density) { cardSize.height.toDp() }
        }
        // 目标可能在折叠线以下；先只认屏幕内的位置。滚入视口后这里会自动变成非空。
        val screenRect = with(density) { Rect(0f, 0f, maxWidth.toPx(), maxHeight.toPx()) }
        val visibleTarget = target?.takeIf { it.overlaps(screenRect) }

        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen),
        ) {
            drawRect(color = c.dialogScrim.copy(alpha = 0.68f))
            visibleTarget?.let { r ->
                val pad = 6.dp.toPx()
                val hole = Rect(
                    left = r.left - pad,
                    top = r.top - pad,
                    right = r.right + pad,
                    bottom = r.bottom + pad,
                )
                val radius = CornerRadius(18.dp.toPx())
                drawRoundRect(
                    color = Color.Transparent,
                    topLeft = Offset(hole.left, hole.top),
                    size = Size(hole.width, hole.height),
                    cornerRadius = radius,
                    blendMode = BlendMode.Clear,
                )
                drawRoundRect(
                    color = c.accent,
                    topLeft = Offset(hole.left, hole.top),
                    size = Size(hole.width, hole.height),
                    cornerRadius = radius,
                    style = Stroke(width = 2.dp.toPx()),
                )
                drawRoundRect(
                    color = c.accent.copy(alpha = 0.12f + 0.22f * (1f - pulse)),
                    topLeft = Offset(hole.left, hole.top),
                    size = Size(hole.width, hole.height),
                    cornerRadius = radius,
                    style = Stroke(width = 6.dp.toPx()),
                )
            }
        }

        // 点击守门员：只认高亮区域，其他位置的点击一律吞掉。
        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(step.id, visibleTarget) {
                    detectTapGestures { offset ->
                        if (step.phase != GuideTourPhase.TARGET) return@detectTapGestures
                        val r = visibleTarget ?: return@detectTapGestures
                        val pad = 12.dp.toPx()
                        val hit = Rect(
                            left = r.left - pad,
                            top = r.top - pad,
                            right = r.right + pad,
                            bottom = r.bottom + pad,
                        )
                        if (hit.contains(offset)) onTargetClick()
                    }
                },
        )

        val centered = step.phase != GuideTourPhase.TARGET || visibleTarget == null
        if (centered) {
            GuideBubble(
                step = step,
                targetFound = visibleTarget != null,
                waited = waited,
                onStart = onStart,
                onSkipStep = onSkipStep,
                onSkip = onSkip,
                onOpenManual = onOpenManual,
                onFinish = onFinish,
                modifier = Modifier
                    .align(Alignment.Center)
                    .width(cardWidth)
                    .onSizeChanged { cardSize = it },
            )
        } else {
            val anchor = visibleTarget
            val anchorTop = with(density) { anchor.top.toDp() }
            val anchorBottom = with(density) { anchor.bottom.toDp() }
            val anchorCenterX = with(density) { anchor.center.x.toDp() }
            val gap = 44.dp
            val spaceAbove = anchorTop - minY
            val spaceBelow = maxY - anchorBottom
            val y = when {
                spaceAbove >= cardHeight + gap -> anchorTop - cardHeight - gap
                spaceBelow >= cardHeight + gap -> anchorBottom + gap
                spaceAbove > spaceBelow -> (anchorTop - cardHeight - gap).coerceAtLeast(minY)
                else -> (anchorBottom + gap).coerceAtMost(maxY - cardHeight)
            }
            val x = (anchorCenterX - cardWidth / 2).coerceIn(
                16.dp,
                (maxWidth - cardWidth - 16.dp).coerceAtLeast(16.dp),
            )
            GuideBubble(
                step = step,
                targetFound = true,
                waited = waited,
                onStart = onStart,
                onSkipStep = onSkipStep,
                onSkip = onSkip,
                onOpenManual = onOpenManual,
                onFinish = onFinish,
                modifier = Modifier
                    .width(cardWidth)
                    .onSizeChanged { cardSize = it }
                    .offset(x = x, y = y),
            )
        }
    }
}

@Composable
private fun GuideBubble(
    step: GuideTourStep,
    targetFound: Boolean,
    waited: Boolean,
    onStart: () -> Unit,
    onSkipStep: () -> Unit,
    onSkip: () -> Unit,
    onOpenManual: () -> Unit,
    onFinish: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = wbColors()
    val md3e = wbUiStyle() == UiStyle.MD3E
    WbSurface(
        modifier = modifier,
        cornerRadius = if (md3e) 28.dp else 20.dp,
        elevation = 24.dp,
        underlay = c.cardBackground,
        contentPadding = PaddingValues(20.dp),
    ) {
        Column {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                WbText(
                    text = when (step.phase) {
                        GuideTourPhase.WELCOME -> "新手引导 · 约 1 分钟"
                        GuideTourPhase.TARGET -> "互动教学"
                        GuideTourPhase.DONE -> "完成"
                    },
                    modifier = Modifier.weight(1f),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 0.6.sp,
                    color = c.accent,
                )
                if (step.phase == GuideTourPhase.TARGET) {
                    WbText(
                        text = "${step.number} / ${GuideTourSteps.TARGET_COUNT}",
                        fontSize = 11.sp,
                        color = c.secondaryLabel,
                    )
                }
            }

            Spacer(Modifier.height(8.dp))

            WbText(
                text = step.title,
                fontSize = if (md3e) 24.sp else 20.sp,
                fontWeight = FontWeight.Bold,
                lineHeight = if (md3e) 30.sp else 27.sp,
                color = c.label,
            )

            Spacer(Modifier.height(6.dp))

            WbText(
                text = step.body,
                fontSize = 14.sp,
                lineHeight = 21.sp,
                color = c.secondaryLabel,
            )

            Spacer(Modifier.height(14.dp))

            when (step.phase) {
                GuideTourPhase.WELCOME -> {
                    WbPrimaryButton(
                        text = "开始教学",
                        onClick = onStart,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(2.dp))
                    WbTextButton(
                        text = "跳过，直接使用",
                        onClick = onSkip,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                GuideTourPhase.TARGET -> {
                    if (!targetFound) {
                        WbText(
                            text = if (waited) {
                                "没有找到要点的按钮，可以跳过这一步。"
                            } else {
                                "正在定位页面按钮…"
                            },
                            fontSize = 12.sp,
                            lineHeight = 18.sp,
                            color = c.secondaryLabel,
                        )
                        if (waited) {
                            WbTextButton(
                                text = "跳过这一步",
                                onClick = onSkipStep,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    } else {
                        WbText(
                            text = "点一下高亮的位置继续",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            color = c.accent,
                        )
                    }
                    Spacer(Modifier.height(2.dp))
                    WbTextButton(
                        text = "退出教学",
                        onClick = onSkip,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                GuideTourPhase.DONE -> {
                    WbPrimaryButton(
                        text = "开始使用",
                        onClick = onFinish,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(2.dp))
                    WbTextButton(
                        text = "打开完整使用手册",
                        onClick = onOpenManual,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }
}
