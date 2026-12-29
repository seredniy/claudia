package com.example.anthropic.statusbar

import org.junit.Test
import kotlin.test.assertEquals

class UsageColorLogicTest {
    @Test
    fun `should use fixed thresholds without time progress`() {
        assertEquals(UsageColorLogic.GREEN, UsageColorLogic.getColor(74.9, null))
        assertEquals(UsageColorLogic.YELLOW, UsageColorLogic.getColor(75.0, null))
        assertEquals(UsageColorLogic.YELLOW, UsageColorLogic.getColor(89.9, null))
        assertEquals(UsageColorLogic.RED, UsageColorLogic.getColor(90.0, null))
    }

    @Test
    fun `should compare usage with time progress`() {
        assertEquals(UsageColorLogic.GREEN, UsageColorLogic.getColor(49.9, 50.0))
        assertEquals(UsageColorLogic.YELLOW, UsageColorLogic.getColor(50.0, 50.0))
        assertEquals(UsageColorLogic.YELLOW, UsageColorLogic.getColor(54.9, 50.0))
        assertEquals(UsageColorLogic.RED, UsageColorLogic.getColor(55.0, 50.0))
    }
}
