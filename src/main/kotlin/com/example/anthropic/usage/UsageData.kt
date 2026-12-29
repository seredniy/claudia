package com.example.anthropic.usage

import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/**
 * One limit of the plan.
 *
 * @param utilization used part in percent (0-100)
 */
data class UsageWindow(val utilization: Double, val resetsAt: Instant?, val length: Duration) {
    /** "3:15 PM" for short windows, "Fri 3:15 PM" for long ones. */
    val formattedResetsAt: String?
        get() = resetsAt?.let {
            val zone = ZoneId.systemDefault()
            val time = DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withZone(zone).format(it)
            if (length > Duration.ofDays(1)) "${DateTimeFormatter.ofPattern("EEE").withZone(zone).format(it)} $time" else time
        }

    /** Compact time remaining: "2h 15m", "45m" or "<1m". */
    val timeRemaining: String?
        get() = resetsAt?.let {
            val left = Duration.between(Instant.now(), it)
            when {
                left.isNegative -> "resetting..."
                left.toHours() > 0 -> "${left.toHours()}h ${left.toMinutes() % 60}m"
                left.toMinutes() > 0 -> "${left.toMinutes()}m"
                else -> "<1m"
            }
        }

    /** Elapsed part of the window in percent (0-100), or null when the reset time is unknown. */
    fun timeProgress(now: Instant): Double? {
        val start = (resetsAt ?: return null).minus(length)
        return (Duration.between(start, now).toMillis() * 100.0 / length.toMillis()).coerceIn(0.0, 100.0)
    }
}

/**
 * Plan limits of a Claude account. A plan does not have to have every window.
 *
 * @param sevenDay common weekly limit, or the tightest one of [models] when the plan has no common limit
 * @param sevenDayModel model that [sevenDay] belongs to, null for the common limit
 * @param models weekly limits of single models by model name
 */
data class UsageData(
    val fiveHour: UsageWindow?,
    val sevenDay: UsageWindow?,
    val sevenDayModel: String?,
    val models: Map<String, UsageWindow>,
    val lastUpdated: Instant
)
