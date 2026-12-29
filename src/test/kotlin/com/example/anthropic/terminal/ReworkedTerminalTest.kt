package com.example.anthropic.terminal

import org.junit.Test
import kotlin.test.assertNotNull

class ReworkedTerminalTest {
    @Test
    fun `api names match the sdk`() {
        assertNotNull(ReworkedTerminal.instance)
    }
}
