package com.chenzixin.wrongbook.feature.guide

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 互动教学脚本的静态约束：顺序、编号、锚点唯一，避免改文案时把流程改坏。 */
class GuideTourStepsTest {

    private val steps = GuideTourSteps.all
    private val targets = steps.filter { it.phase == GuideTourPhase.TARGET }

    @Test
    fun `tour starts with welcome and ends with done`() {
        assertEquals(GuideTourPhase.WELCOME, steps.first().phase)
        assertEquals(GuideTourPhase.DONE, steps.last().phase)
        assertEquals(1, steps.count { it.phase == GuideTourPhase.WELCOME })
        assertEquals(1, steps.count { it.phase == GuideTourPhase.DONE })
    }

    @Test
    fun `target steps are numbered consecutively`() {
        assertEquals(GuideTourSteps.TARGET_COUNT, targets.size)
        assertEquals((1..GuideTourSteps.TARGET_COUNT).toList(), targets.map { it.number })
        assertEquals(1, targets.first().number)
        assertEquals(GuideTourSteps.TARGET_COUNT, targets.last().number)
    }

    @Test
    fun `every target step has a unique anchor and a prepared screen`() {
        assertEquals(targets.size, targets.mapNotNull { it.targetId }.distinct().size)
        assertTrue(targets.all { !it.targetId.isNullOrBlank() })
        assertTrue(targets.all { it.prepareRoute != null })
        assertEquals(steps.size, steps.map { it.id }.distinct().size)
    }

    @Test
    fun `only tab steps change the current tab`() {
        val tabSteps = targets.filter { it.openRoute != null }
        assertEquals(4, tabSteps.size)
        assertEquals(
            listOf(
                GuideTourRoute.SCAN,
                GuideTourRoute.CHAT,
                GuideTourRoute.GENERATE,
                GuideTourRoute.SETTINGS,
            ),
            tabSteps.map { it.openRoute },
        )
        assertNull(steps.first().targetId)
        assertNull(steps.last().targetId)
    }

    @Test
    fun `every step has readable copy`() {
        steps.forEach { step ->
            assertTrue("步骤 id 为空", step.id.isNotBlank())
            assertTrue("${step.id} 标题为空", step.title.isNotBlank())
            assertTrue("${step.id} 正文为空", step.body.isNotBlank())
        }
    }
}
