package com.chenzixin.wrongbook.feature.guide

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.chenzixin.wrongbook.data.prefs.AppPrefs
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * 互动教学的状态。
 *
 * [guideSeen] 用 `null` 表示 DataStore 还没读完，此时不弹教学、也不查更新。
 * [showTour] 同时看三件事：是否首次使用、是否从手册里主动重播、本轮是否已经结束；
 * 这样 `markGuideSeen()` 落盘前也不会闪一下欢迎页。
 */
@HiltViewModel
class GuideViewModel @Inject constructor(
    private val appPrefs: AppPrefs,
) : ViewModel() {

    val guideSeen: StateFlow<Boolean?> = appPrefs.guideSeen
        .map<Boolean, Boolean?> { it }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = null,
        )

    private val _tourRunning = MutableStateFlow(false)
    private val _sessionCompleted = MutableStateFlow(false)
    private val _stepIndex = MutableStateFlow(0)

    val stepIndex: StateFlow<Int> = _stepIndex.asStateFlow()

    val showTour: StateFlow<Boolean> = combine(
        appPrefs.guideSeen,
        _tourRunning,
        _sessionCompleted,
    ) { seen, running, completed ->
        !completed && (seen == false || running)
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = false,
    )

    /** 从使用手册里「开始引导式教学」：回到第 0 步并显示教学。 */
    fun startTour() {
        _stepIndex.value = 0
        _sessionCompleted.value = false
        _tourRunning.value = true
    }

    /** 用户点中了高亮按钮：进入下一步；到最后一步就结束。 */
    fun nextStep() {
        if (_stepIndex.value >= GuideTourSteps.all.lastIndex) {
            finishTour()
        } else {
            _stepIndex.value += 1
        }
    }

    /** 完成或跳过教学：本轮不再显示，并记住已看过。 */
    fun finishTour() {
        _tourRunning.value = false
        _sessionCompleted.value = true
        _stepIndex.value = 0
        viewModelScope.launch { appPrefs.markGuideSeen() }
    }
}
