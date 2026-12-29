package com.example.anthropic.terminal

import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.ide.CopyPasteManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.wm.ToolWindow
import com.intellij.openapi.wm.ToolWindowManager
import com.intellij.terminal.ui.TerminalWidget
import org.jetbrains.plugins.terminal.TerminalToolWindowFactory
import org.jetbrains.plugins.terminal.TerminalToolWindowManager
import java.awt.datatransfer.StringSelection
import javax.swing.SwingUtilities

/**
 * Runs commands and types text in the IDE terminal, whichever implementation the IDE provides:
 * the Reworked Terminal API (2025.3+) or the legacy widgets (before 2025.3, and Classic tabs in newer IDEs).
 */
object ClaudeTerminal {
    private val log = logger<ClaudeTerminal>()

    /** Open a new terminal tab and execute the command in it. Must be called on EDT. */
    fun run(project: Project, command: String, workingDirectory: String?, tabName: String) {
        try {
            val reworked = ReworkedTerminal.instance
            if (reworked != null) {
                reworked.run(project, command, workingDirectory, tabName)
            } else {
                @Suppress("DEPRECATION")
                TerminalToolWindowManager.getInstance(project)
                    .createShellWidget(workingDirectory, tabName, true, true)
                    .sendCommandToExecute(command)
            }
            toolWindow(project)?.activate(null)
        } catch (e: Exception) {
            log.warn("Failed to run command in terminal", e)
        }
    }

    /** Type the text into the open terminal, preferring the selected tab. Must be called on EDT. */
    fun sendText(project: Project, text: String) {
        val window = toolWindow(project) ?: return
        window.activate({
            SwingUtilities.invokeLater {
                if (project.isDisposed) return@invokeLater
                val sent = try {
                    trySend(project, window, text)
                } catch (e: Exception) {
                    log.warn("Failed to send text to terminal", e)
                    false
                }
                if (!sent) copyToClipboard(project, text)
            }
        }, true, true)
    }

    private fun trySend(project: Project, window: ToolWindow, text: String): Boolean {
        val reworked = ReworkedTerminal.instance
        if (reworked?.sendToSelected(project, text) == true) return true

        val selected = window.contentManager.selectedContent
            ?.let { TerminalToolWindowManager.findWidgetByContent(it) }
        if (selected != null && sendToWidget(selected, text)) return true

        if (reworked?.sendToAny(project, text) == true) return true
        return TerminalToolWindowManager.getInstance(project).terminalWidgets.any { sendToWidget(it, text) }
    }

    private fun sendToWidget(widget: TerminalWidget, text: String): Boolean {
        val connector = widget.ttyConnector ?: return false
        connector.write(text)
        return true
    }

    private fun copyToClipboard(project: Project, text: String) {
        CopyPasteManager.getInstance().setContents(StringSelection(text))
        NotificationGroupManager.getInstance()
            .getNotificationGroup("Anthropic Usage Alerts")
            .createNotification(
                "Send to Claude",
                "No terminal is ready. The path was copied to the clipboard, paste it into Claude Code.",
                NotificationType.INFORMATION
            )
            .notify(project)
    }

    private fun toolWindow(project: Project): ToolWindow? =
        ToolWindowManager.getInstance(project).getToolWindow(TerminalToolWindowFactory.TOOL_WINDOW_ID)
}
