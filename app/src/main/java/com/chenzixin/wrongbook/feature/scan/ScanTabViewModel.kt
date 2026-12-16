package com.chenzixin.wrongbook.feature.scan

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.chenzixin.wrongbook.data.scan.ScanPlan
import com.chenzixin.wrongbook.data.scan.ScanPlanProvider
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn

/** 扫描 Tab 只需要「当前扫描计划」，不持有相机/识别状态。 */
@HiltViewModel
class ScanTabViewModel @Inject constructor(
    provider: ScanPlanProvider,
) : ViewModel() {

    val plan: StateFlow<ScanPlan> = provider.plan.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = ScanPlan(),
    )
}
