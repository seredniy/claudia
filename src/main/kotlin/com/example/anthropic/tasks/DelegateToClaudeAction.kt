package com.example.anthropic.tasks

import com.example.anthropic.settings.AnthropicSettingsState
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.components.service
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.ComboBox
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.openapi.ui.ValidationInfo
import com.intellij.openapi.util.TextRange
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.ui.components.JBCheckBox
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.JBTextArea
import com.intellij.util.ui.FormBuilder
import com.intellij.util.ui.JBUI
import java.nio.file.Files
import java.nio.file.Path
import javax.swing.DefaultComboBoxModel
import javax.swing.JComponent

/**
 * Starts a background Claude Code session with a task about the selected code or files.
 */
class DelegateToClaudeAction : DumbAwareAction() {
    override fun getActionUpdateThread() = ActionUpdateThread.BGT

    override fun update(e: AnActionEvent) {
        e.presentation.isEnabledAndVisible =
            e.project?.basePath != null && service<AnthropicSettingsState>().enableSendToClaude
    }

    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        open(project, draft(e, project.basePath ?: return))
    }

    private fun draft(e: AnActionEvent, basePath: String): String {
        val editor = e.getData(CommonDataKeys.EDITOR)
        val file = e.getData(CommonDataKeys.VIRTUAL_FILE)
        if (editor == null || file == null) {
            val files = e.getData(CommonDataKeys.VIRTUAL_FILE_ARRAY).orEmpty()
            return if (files.isEmpty()) "" else "\n\n" + files.joinToString(" ") { "@${relativePath(it, basePath)}" }
        }

        // Claude Code reads the file from disk.
        FileDocumentManager.getInstance().saveDocument(editor.document)
        val document = editor.document
        val selection = editor.selectionModel
        val lines = if (selection.hasSelection()) {
            // A selection of whole lines ends at the start of the next one.
            val end = (selection.selectionEnd - 1).coerceAtLeast(selection.selectionStart)
            document.getLineNumber(selection.selectionStart) + 1..document.getLineNumber(end) + 1
        } else {
            val line = editor.caretModel.logicalPosition.line
            if (line < document.lineCount) line + 1..line + 1 else null
        }
        val currentLine = lines?.takeIf { !selection.hasSelection() }?.let {
            document.getText(TextRange(document.getLineStartOffset(it.first - 1), document.getLineEndOffset(it.first - 1)))
        }
        return BackgroundTask.draft(relativePath(file, basePath), lines, currentLine)
    }

    private fun relativePath(file: VirtualFile, basePath: String) = file.path.removePrefix("$basePath/")

    companion object {
        fun open(project: Project, draft: String) {
            val dialog = DelegateToClaudeDialog(project, draft)
            if (dialog.showAndGet()) dialog.task.start(project)
        }
    }
}

private class DelegateToClaudeDialog(project: Project, draft: String) : DialogWrapper(project) {
    private val promptArea = JBTextArea(draft, 8, 60).apply {
        lineWrap = true
        wrapStyleWord = true
        border = JBUI.Borders.empty(4)
        caretPosition = 0
    }
    private val isGitRepository = Files.exists(Path.of(project.basePath!!, ".git"))
    private val worktreeCheckbox = JBCheckBox("Work in a separate git worktree").apply {
        isEnabled = isGitRepository
        toolTipText = "Claude works in its own copy of the last commit, your files stay untouched"
    }
    private val permissionBox = ComboBox(DefaultComboBoxModel(TaskPermissionMode.entries.toTypedArray()))

    init {
        title = "Delegate to Claude"
        setOKButtonText("Start in Background")
        init()
    }

    val task: BackgroundTask
        get() = BackgroundTask(
            promptArea.text.trim(), worktreeCheckbox.isSelected, permissionBox.selectedItem as TaskPermissionMode
        )

    override fun createCenterPanel(): JComponent = FormBuilder.createFormBuilder()
        .addLabeledComponentFillVertically("Task:", JBScrollPane(promptArea))
        .addLabeledComponent("Permissions:", permissionBox)
        .addComponent(worktreeCheckbox)
        .panel

    override fun getPreferredFocusedComponent(): JComponent = promptArea

    override fun doValidate(): ValidationInfo? =
        // Only a reference to the code is not a task.
        if (promptArea.text.lines().all { it.isBlank() || it.trim().split(' ').all { word -> word.startsWith("@") } }) {
            ValidationInfo("Describe what Claude should do", promptArea)
        } else {
            null
        }
}
