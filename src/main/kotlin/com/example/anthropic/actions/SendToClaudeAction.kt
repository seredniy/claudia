package com.example.anthropic.actions

import com.example.anthropic.settings.AnthropicSettingsState
import com.example.anthropic.terminal.ClaudeTerminal
import com.intellij.ide.projectView.ProjectView
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiDirectory
import com.intellij.psi.PsiFile

class SendToClaudeAction : AnAction() {

    companion object {
        private val LOG = Logger.getInstance(SendToClaudeAction::class.java)
    }

    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        val virtualFiles = getSelectedFiles(e, project)

        if (virtualFiles.isEmpty()) return

        val pathsText = virtualFiles.joinToString(" ") { "@${it.path}" } + " "
        ClaudeTerminal.sendText(project, pathsText)
    }

    private fun getSelectedFiles(e: AnActionEvent, project: Project): List<VirtualFile> {
        val files = mutableListOf<VirtualFile>()

        // From action context
        e.getData(CommonDataKeys.VIRTUAL_FILE_ARRAY)?.let { files.addAll(it) }

        if (files.isEmpty()) {
            e.getData(CommonDataKeys.VIRTUAL_FILE)?.let { files.add(it) }
        }

        // Directly from ProjectView (works even when focus is elsewhere)
        if (files.isEmpty()) {
            try {
                val projectView = ProjectView.getInstance(project)
                val selectedElements = projectView.currentProjectViewPane?.selectedElements ?: emptyArray()

                for (element in selectedElements) {
                    when (element) {
                        is PsiFile -> element.virtualFile?.let { files.add(it) }
                        is PsiDirectory -> element.virtualFile?.let { files.add(it) }
                        is VirtualFile -> files.add(element)
                    }
                }
            } catch (ex: Exception) {
                LOG.warn("Error getting files from ProjectView: ${ex.message}")
            }
        }

        return files
    }

    override fun getActionUpdateThread() = ActionUpdateThread.BGT

    override fun update(e: AnActionEvent) {
        val settings = com.intellij.openapi.components.service<AnthropicSettingsState>()
        e.presentation.isEnabledAndVisible = settings.enableSendToClaude
    }
}