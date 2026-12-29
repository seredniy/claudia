package com.example.anthropic.services

import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class UsageTrackingTest {
    @Test
    fun `notifies once per window`() {
        val tracker = UsageThresholdTracker()
        assertFalse(tracker.crossed(50.0, 90))
        assertTrue(tracker.crossed(91.0, 90))
        assertFalse(tracker.crossed(95.0, 90))
        assertFalse(tracker.crossed(2.0, 90))
        assertTrue(tracker.crossed(90.0, 90))
    }

    @Test
    fun `refresh interval cannot be shorter than the minimum`() {
        assertEquals(600, AnthropicUsageService.refreshDelaySeconds(0))
        assertEquals(1500, AnthropicUsageService.refreshDelaySeconds(25))
    }

    @Test
    fun `retry delay grows up to ten minutes`() {
        assertEquals(listOf(60L, 60L, 120L, 300L, 600L, 600L), (0..5).map(AnthropicUsageService::retryDelaySeconds))
    }
}
