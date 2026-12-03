package com.chenzixin.wrongbook.ui.tutorial

import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned

/**
 * 互动教学锚点：页面上的真实控件把「当前在屏幕上的位置」登记到这里，
 * 教学遮罩据此挖洞高亮并把点击转成同一个动作。
 *
 * 位置用 `boundsInRoot()`，与 AppNavHost 里的全屏遮罩处在同一个坐标系。
 * 当前教学步骤会设置 [requestedId]；对应控件收到后调用 `bringIntoView()`，
 * 所以折叠线以下的按钮（例如「生成练习卷」）也会自动滚进视口。
 */
object TutorialAnchors {

    private val rects = mutableStateMapOf<String, Rect>()

    var requestedId: String? by mutableStateOf(null)
        private set

    fun rect(id: String): Rect? = rects[id]

    fun request(id: String?) {
        requestedId = id
    }

    internal fun update(id: String, rect: Rect) {
        // 布局阶段会反复回调；位置没变就不要写快照状态，避免无意义重组。
        if (rects[id] != rect) rects[id] = rect
    }
}

/** 给真实控件登记一个教学锚点，并在被当前步骤请求时滚入视口。 */
@Composable
fun Modifier.tutorialAnchor(id: String): Modifier {
    val requester = remember { BringIntoViewRequester() }
    val requested = TutorialAnchors.requestedId
    LaunchedEffect(requested) {
        if (requested == id) {
            // 等这一帧布局完成，否则滚动容器还没拿到目标位置。
            withFrameNanos { }
            requester.bringIntoView()
        }
    }
    return this
        .bringIntoViewRequester(requester)
        .onGloballyPositioned { coordinates ->
            TutorialAnchors.update(id, coordinates.boundsInRoot())
        }
}
