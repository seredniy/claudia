package com.example.anthropic.statusbar

import com.example.anthropic.api.models.UsageData
import com.example.anthropic.services.AnthropicUsageService
import com.example.anthropic.services.UsageUpdateListener
import com.example.anthropic.settings.AnthropicSettingsConfigurable
import com.example.anthropic.settings.AnthropicSettingsState
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.service
import com.intellij.openapi.options.ShowSettingsUtil
import com.intellij.openapi.project.Project
import com.intellij.openapi.wm.CustomStatusBarWidget
import com.intellij.openapi.wm.StatusBar
import com.intellij.openapi.wm.StatusBarWidget
import com.intellij.ui.Gray
import com.intellij.ui.JBColor
import com.intellij.util.ui.JBUI
import java.awt.*
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.time.Instant
import javax.swing.*

class AnthropicUsageWidget(private val project: Project) : CustomStatusBarWidget, StatusBarWidget.Multiframe {
    private val panel = CustomProgressPanel()
    private val usageService = service<AnthropicUsageService>()
    private val settings = service<AnthropicSettingsState>()
    private var currentData: UsageData? = null

    init {
        setupUI()
        subscribeToUsageUpdates()

        showStatus()
    }

    override fun ID() = "com.sercraft.claudia.statusbar.widget"

    override fun getComponent(): JComponent = panel

    override fun copy(): StatusBarWidget {
        return AnthropicUsageWidget(project)
    }

    private fun setupUI() {
        panel.toolTipText = "Claude Usage - Click for details"

        panel.addMouseListener(object : MouseAdapter() {
            override fun mouseClicked(e: MouseEvent) {
                if (SwingUtilities.isLeftMouseButton(e)) {
                    // Left click - open settings.
                    ShowSettingsUtil.getInstance()
                        .showSettingsDialog(project, AnthropicSettingsConfigurable::class.java)
                } else if (SwingUtilities.isRightMouseButton(e)) {
                    // Right click - show context menu.
                    showContextMenu(e)
                }
            }

            override fun mouseEntered(e: MouseEvent?) {
                panel.cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
            }

            override fun mouseExited(e: MouseEvent?) {
                panel.cursor = Cursor.getDefaultCursor()
            }
        })
    }

    private fun showContextMenu(e: MouseEvent) {
        val popup = JPopupMenu()

        // Display mode options.
        val fiveHourItem = JCheckBoxMenuItem("Show 5-hour limit")
        fiveHourItem.isSelected = settings.displayMode == AnthropicSettingsState.UsageDisplayMode.FIVE_HOUR
        fiveHourItem.addActionListener {
            settings.displayMode = AnthropicSettingsState.UsageDisplayMode.FIVE_HOUR
            currentData?.let { updateUI(it) }
        }

        val sevenDayItem = JCheckBoxMenuItem("Show 7-day limit")
        sevenDayItem.isSelected = settings.displayMode == AnthropicSettingsState.UsageDisplayMode.SEVEN_DAY
        sevenDayItem.addActionListener {
            settings.displayMode = AnthropicSettingsState.UsageDisplayMode.SEVEN_DAY
            currentData?.let { updateUI(it) }
        }

        popup.add(fiveHourItem)
        popup.add(sevenDayItem)
        popup.addSeparator()

        // Refresh action.
        val refreshItem = JMenuItem("Refresh")
        refreshItem.addActionListener {
            usageService.forceRefresh(project)
        }
        popup.add(refreshItem)

        // Settings action.
        val settingsItem = JMenuItem("Settings...")
        settingsItem.addActionListener {
            ShowSettingsUtil.getInstance()
                .showSettingsDialog(project, AnthropicSettingsConfigurable::class.java)
        }
        popup.add(settingsItem)

        popup.show(e.component, e.x, e.y)
    }

    private fun subscribeToUsageUpdates() {
        ApplicationManager.getApplication().messageBus.connect(this)
            .subscribe(AnthropicUsageService.USAGE_TOPIC, UsageUpdateListener {
                ApplicationManager.getApplication().invokeLater({ showStatus() }, project.disposed)
            })
    }

    private fun showStatus() {
        val status = usageService.getStatus(project)
        currentData = status.data
        when {
            status.data != null -> updateUI(status.data)
            status.error != null -> showError(status.error)
            else -> showLoading()
        }
    }

    private fun showLoading() {
        panel.updateUsage(0, "Loading...", JBColor.GREEN)
        panel.toolTipText = "Claude Usage - Click for details"
    }

    private fun updateUI(data: UsageData) {
        // Get percentage based on display mode.
        val (percentage, resetTime, label) = when (settings.displayMode) {
            AnthropicSettingsState.UsageDisplayMode.FIVE_HOUR -> {
                Triple(
                    data.fiveHourUtilization.toInt().coerceIn(0, 100),
                    if (settings.resetTimeDisplayMode == AnthropicSettingsState.ResetTimeDisplayMode.RESET_TIME) {
                        data.formattedFiveHourResetsAt
                    } else {
                        data.fiveHourTimeRemaining
                    },
                    "5h"
                )
            }
            AnthropicSettingsState.UsageDisplayMode.SEVEN_DAY -> {
                Triple(
                    data.sevenDayUtilization.toInt().coerceIn(0, 100),
                    null,  // No reset time for 7-day.
                    "7d"
                )
            }
        }

        // Format: "5h: 35% • 2h 15m" / "5h: 35% • 3:15 PM" / "7d: 12%".
        val text = if (resetTime != null) {
            "$label: $percentage% • $resetTime"
        } else {
            "$label: $percentage%"
        }

        val isFiveHour = settings.displayMode == AnthropicSettingsState.UsageDisplayMode.FIVE_HOUR
        val timeProgress = timeProgress(data, isFiveHour)
        val utilization = if (isFiveHour) data.fiveHourUtilization else data.sevenDayUtilization

        panel.updateUsage(percentage, text, UsageColorLogic.getColor(utilization, timeProgress), timeProgress)
        panel.toolTipText = buildTooltip(data)
        panel.isVisible = true
    }

    /** Null unless coloring by pace is enabled and the reset time is known. */
    private fun timeProgress(data: UsageData, isFiveHour: Boolean): Double? =
        if (settings.timeBasedColoring) data.calculateTimeProgress(Instant.now(), isFiveHour) else null

    private fun htmlColor(color: Color): String = "#%06x".format(color.rgb and 0xFFFFFF)

    private fun showError(error: String) {
        panel.updateUsage(0, "Error", JBColor.RED)
        panel.toolTipText = "Failed to fetch usage data: $error\nClick to open settings"
        panel.isVisible = true
    }

    private fun buildTooltip(data: UsageData): String {
        val isDark = !JBColor.isBright()
        val barBg = if (isDark) "#555555" else "#cccccc"

        fun progressBar(pct: Double, suffix: String? = null, timeProgress: Double? = null): String {
            val clamped = pct.coerceIn(0.0, 100.0)
            val filled = clamped.toInt()
            val color = htmlColor(UsageColorLogic.getColor(clamped, timeProgress))
            val label = String.format("%.1f%%", clamped) + (suffix?.let { " &middot; $it" } ?: "")
            // Swing HTML cannot overlay a line on the bar, so the marker is a narrow cell between its parts.
            val marker = timeProgress?.toInt()?.coerceIn(0, 99)
            val barWidth = 250
            val edges = listOfNotNull(0, filled, marker, 100).distinct().sorted()
            val parts = edges.zipWithNext()
            val labelPart = parts.maxBy { (from, to) -> to - from }
            val cells = parts.joinToString("") { part ->
                val (from, to) = part
                val isFilled = to <= filled
                val textColor = if (isFilled) { if (isDark) "#eeeeee" else "#ffffff" } else { if (isDark) "#dddddd" else "#333333" }
                val content = if (part == labelPart) """<font size="2" color="$textColor">$label</font>""" else ""
                val markerCell = if (from == marker) """<td width="2" bgcolor="${htmlColor(TIME_MARKER_COLOR)}" height="16"></td>""" else ""
                // Pixels, because Swing collapses the marker next to cells with relative widths.
                val cellWidth = (to - from) * barWidth / 100 - if (from == marker) 2 else 0
                """$markerCell<td width="$cellWidth" bgcolor="${if (isFilled) color else barBg}" height="16" align="center">$content</td>"""
            }
            return """<table width="$barWidth" cellpadding="0" cellspacing="0" style="margin:2px 0">
                <tr>$cells</tr>
            </table>"""
        }

        val fiveHourResetInfo = data.formattedFiveHourResetsAt?.let { "Resets $it" } ?: ""
        val sevenDayResetInfo = data.formattedSevenDayResetsAt?.let { "Resets $it" } ?: ""

        val breakdownHtml = if (data.breakdown.isNotEmpty()) {
            "<br/><br/>" + data.breakdown.entries.joinToString("") { (model, usage) ->
                """<b>$model</b>
                ${progressBar(usage.utilization)}"""
            }
        } else {
            ""
        }

        val minutesAgo = java.time.Duration.between(data.lastUpdated, Instant.now()).toMinutes()
        val updatedText = when {
            minutesAgo > 60 -> "Data may be stale"
            minutesAgo < 2 -> "Updated just now"
            else -> "Updated ${minutesAgo}m ago"
        }

        return """
            <html>
            <body>
            <b>Claude Usage</b>
            <br/><br/>
            <b>5-Hour Limit</b>
            ${progressBar(data.fiveHourUtilization, data.fiveHourTimeRemaining, timeProgress(data, isFiveHour = true))}
            ${if (fiveHourResetInfo.isNotEmpty()) "<span style='font-size:small'>$fiveHourResetInfo</span>" else ""}
            <br/>
            <b>7-Day Limit</b>
            ${progressBar(data.sevenDayUtilization, timeProgress = timeProgress(data, isFiveHour = false))}
            ${if (sevenDayResetInfo.isNotEmpty()) "<span style='font-size:small'>$sevenDayResetInfo</span>" else ""}
            $breakdownHtml
            <br/>
            <span style='font-size:small; color:gray'>$updatedText</span>
            </body>
            </html>
        """.trimIndent()
    }

    override fun install(statusBar: StatusBar) {
        // Widget installed in status bar.
    }

    override fun dispose() {
        // The message bus connection is a child disposable and is closed by the platform.
    }

    /**
     * Custom panel with progress bar painting (like Memory Indicator).
     */
    private class CustomProgressPanel : JPanel() {
        private var percentage: Int = 0
        private var text: String = "Loading..."
        private var barColor: Color = JBColor.GREEN
        private var timeProgress: Double? = null

        init {
            preferredSize = Dimension(130, 20)
            border = JBUI.Borders.empty(0, 2)
            isOpaque = false
        }

        fun updateUsage(percentage: Int, text: String, color: Color, timeProgress: Double? = null) {
            this.percentage = percentage
            this.text = text
            this.barColor = color
            this.timeProgress = timeProgress
            repaint()
        }

        override fun paintComponent(g: Graphics) {
            super.paintComponent(g)

            val g2 = g.create() as Graphics2D
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)

            val insets = insets
            val width = getWidth() - insets.left - insets.right
            val height = getHeight() - insets.top - insets.bottom
            val x = insets.left
            val y = insets.top

            // Draw background.
            g2.color = if (!JBColor.isBright()) Gray._85 else Gray._200
            g2.fillRoundRect(x, y, width, height, 3, 3)

            // Draw filled progress.
            if (percentage > 0) {
                val filledWidth = (width * percentage / 100).coerceAtLeast(0)
                g2.color = barColor
                g2.fillRoundRect(x, y, filledWidth, height, 3, 3)
            }

            // Draw border.
            g2.color = if (!JBColor.isBright()) Gray._70 else Gray._180
            g2.drawRoundRect(x, y, width - 1, height - 1, 3, 3)

            // Draw the elapsed part of the limit window.
            timeProgress?.let {
                val lineX = x + (width * it / 100).toInt().coerceIn(0, width - 2)
                g2.color = TIME_MARKER_COLOR
                g2.fillRect(lineX, y, 2, height)
            }

            // Draw text centered.
            g2.color = if (!JBColor.isBright()) Gray._220 else Gray._50
            g2.font = JBUI.Fonts.toolbarSmallComboBoxFont()

            val fontMetrics = g2.fontMetrics
            val textWidth = fontMetrics.stringWidth(text)
            val textHeight = fontMetrics.ascent
            val textX = x + (width - textWidth) / 2
            val textY = y + (height + textHeight) / 2 - 1

            g2.drawString(text, textX, textY)

            g2.dispose()
        }
    }

    private companion object {
        val TIME_MARKER_COLOR = JBColor(Color(128, 0, 128), Color(180, 80, 255))
    }
}
