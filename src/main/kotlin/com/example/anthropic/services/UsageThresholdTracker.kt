package com.example.anthropic.services

/**
 * Reports each crossing of the notification threshold once, and again after the limit has been reset.
 */
internal class UsageThresholdTracker {
    private var above = false

    fun crossed(percentage: Double, threshold: Int): Boolean {
        val wasAbove = above
        above = percentage >= threshold
        return above && !wasAbove
    }
}
