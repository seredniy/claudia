package com.example.anthropic.settings

import com.example.anthropic.ClaudeProfile
import com.example.anthropic.cli.ClaudeCli
import com.example.anthropic.cli.ClaudeCliException
import com.example.anthropic.services.UsageReader
import com.example.anthropic.services.UsageTracker
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ModalityState
import com.intellij.ui.JBColor
import com.intellij.ui.components.JBCheckBox
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBRadioButton
import com.intellij.ui.components.JBTextField
import com.intellij.util.ui.FormBuilder
import com.intellij.util.ui.JBUI
import java.awt.BorderLayout
import javax.swing.ButtonGroup
import javax.swing.JButton
import javax.swing.JComponent
import javax.swing.JPanel

class AnthropicSettingsComponent {
    val panel: JPanel

    // Feature toggles.
    private val enableSessionBrowserCheckbox = JBCheckBox("Session Browser")
    private val enableUsageBarCheckbox = JBCheckBox("Usage Bar")
    private val enableSendToClaudeCheckbox = JBCheckBox("Send to Claude and Delegate to Claude")
    private val enableMemoryViewerCheckbox = JBCheckBox("Memory and Configuration Viewer")

    // Sessions.
    private val notifySessionsCheckbox = JBCheckBox("Notify when a session needs input or a background task ends")

    // Usage Bar.
    private val refreshIntervalField = JBTextField()
    private val showNotificationsCheckbox = JBCheckBox("Show usage notifications")
    private val notifyAtPercentageField = JBTextField()
    private val timeBasedColoringCheckbox =
        JBCheckBox("Color by pace: compare usage with the elapsed part of the limit window")
    private val showTimeRemainingRadio = JBRadioButton("Show time remaining (e.g. 2h 15m)")
    private val showResetTimeRadio = JBRadioButton("Show reset time (e.g. 3:15 PM)")
    private val checkButton = JButton("Check Claude Code")
    private val statusLabel = JBLabel()

    private val usageBarControls: List<JComponent> = listOf(
        refreshIntervalField, showNotificationsCheckbox, notifyAtPercentageField,
        timeBasedColoringCheckbox, showTimeRemainingRadio, showResetTimeRadio
    )

    init {
        ButtonGroup().apply {
            add(showTimeRemainingRadio)
            add(showResetTimeRadio)
        }
        enableUsageBarCheckbox.addActionListener { updateUsageBarControls() }
        checkButton.addActionListener { checkClaudeCode() }

        val checkPanel = JPanel(BorderLayout(JBUI.scale(10), 0)).apply {
            add(checkButton, BorderLayout.WEST)
            add(statusLabel, BorderLayout.CENTER)
        }

        panel = FormBuilder.createFormBuilder()
            .addComponent(sectionLabel("Features"))
            .addComponent(enableSessionBrowserCheckbox)
            .addComponent(enableUsageBarCheckbox)
            .addComponent(enableSendToClaudeCheckbox)
            .addComponent(enableMemoryViewerCheckbox)
            .addVerticalGap(15)
            .addComponent(sectionLabel("Sessions"))
            .addComponent(notifySessionsCheckbox)
            .addVerticalGap(15)
            .addComponent(sectionLabel("Usage Bar"))
            .addLabeledComponent(
                "Refresh interval (minutes, at least ${UsageTracker.MIN_REFRESH_INTERVAL_MINUTES}):", refreshIntervalField
            )
            .addComponent(showNotificationsCheckbox)
            .addLabeledComponent("Notify at percentage:", notifyAtPercentageField)
            .addComponent(timeBasedColoringCheckbox)
            .addComponent(showTimeRemainingRadio)
            .addComponent(showResetTimeRadio)
            .addVerticalGap(15)
            .addComponent(checkPanel)
            .addComponent(hint("Limits come from the installed Claude Code (/usage), which costs no tokens."))
            .addComponent(hint("The plugin does not read or store your credentials."))
            .addComponent(hint("To use another account in one project, see Project Account."))
            .addComponentFillVertically(JPanel(), 0)
            .panel
    }

    private fun sectionLabel(text: String) = JBLabel("<html><b>$text</b></html>")

    private fun hint(text: String) = JBLabel(text).apply { foreground = JBColor.GRAY }

    private fun updateUsageBarControls() {
        usageBarControls.forEach { it.isEnabled = enableUsageBarCheckbox.isSelected }
    }

    private fun checkClaudeCode() {
        checkButton.isEnabled = false
        showStatus("Asking Claude Code...", JBColor.GRAY)
        ApplicationManager.getApplication().executeOnPooledThread {
            val profile = ClaudeProfile.default
            val (message, color) = try {
                val data = UsageReader.read(ClaudeCli.instance, profile, ClaudeCli.scratchDirectory)
                val limits = listOfNotNull(
                    data.fiveHour?.let { "5h: ${it.utilization.toInt()}%" },
                    data.sevenDay?.let { "${listOfNotNull("7d", data.sevenDayModel).joinToString(" ")}: ${it.utilization.toInt()}%" }
                )
                "✓ ${profile.configDir}: ${limits.joinToString(", ")}" to JBColor(0x008000, 0x50AA50)
            } catch (e: ClaudeCliException) {
                "✗ ${e.message}" to JBColor.RED
            }
            ApplicationManager.getApplication().invokeLater({
                checkButton.isEnabled = true
                showStatus(message, color)
            }, ModalityState.any())
        }
    }

    private fun showStatus(message: String, color: JBColor) {
        statusLabel.text = message
        statusLabel.foreground = color
    }

    var enableSessionBrowser: Boolean by enableSessionBrowserCheckbox::selected
    var enableSendToClaude: Boolean by enableSendToClaudeCheckbox::selected
    var enableMemoryViewer: Boolean by enableMemoryViewerCheckbox::selected
    var notifySessions: Boolean by notifySessionsCheckbox::selected
    var showNotifications: Boolean by showNotificationsCheckbox::selected
    var timeBasedColoring: Boolean by timeBasedColoringCheckbox::selected

    var enableUsageBar: Boolean
        get() = enableUsageBarCheckbox.isSelected
        set(value) {
            enableUsageBarCheckbox.isSelected = value
            updateUsageBarControls()
        }

    var refreshInterval: Int
        get() = refreshIntervalField.text.trim().toIntOrNull() ?: UsageTracker.MIN_REFRESH_INTERVAL_MINUTES
        set(value) {
            refreshIntervalField.text = value.toString()
        }

    var notifyAtPercentage: Int
        get() = notifyAtPercentageField.text.trim().toIntOrNull() ?: 90
        set(value) {
            notifyAtPercentageField.text = value.toString()
        }

    var resetTimeDisplayMode: AnthropicSettingsState.ResetTimeDisplayMode
        get() = if (showResetTimeRadio.isSelected) {
            AnthropicSettingsState.ResetTimeDisplayMode.RESET_TIME
        } else {
            AnthropicSettingsState.ResetTimeDisplayMode.TIME_REMAINING
        }
        set(value) {
            showResetTimeRadio.isSelected = value == AnthropicSettingsState.ResetTimeDisplayMode.RESET_TIME
            showTimeRemainingRadio.isSelected = !showResetTimeRadio.isSelected
        }
}

private var JBCheckBox.selected: Boolean
    get() = isSelected
    set(value) {
        isSelected = value
    }
