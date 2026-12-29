package com.example.anthropic.statusbar

import com.intellij.ui.JBColor
import java.awt.Color

object UsageColorLogic {
    val GREEN = JBColor(Color(50, 150, 50), Color(80, 170, 80))
    val YELLOW = JBColor(Color(255, 165, 0), Color(200, 130, 0))
    val RED = JBColor(Color(200, 50, 50), Color(180, 40, 40))

    /**
     * @param timeProgress elapsed part of the limit window in percent; null colors by utilization alone.
     */
    fun getColor(utilization: Double, timeProgress: Double?): JBColor = when {
        utilization >= (timeProgress?.plus(5.0) ?: 90.0) -> RED
        utilization >= (timeProgress ?: 75.0) -> YELLOW
        else -> GREEN
    }
}
