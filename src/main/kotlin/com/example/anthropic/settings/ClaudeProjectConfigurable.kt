package com.example.anthropic.settings

import com.example.anthropic.ClaudeProfile
import com.example.anthropic.memory.MemoryService
import com.example.anthropic.services.AnthropicUsageService
import com.example.anthropic.sessions.SessionService
import com.example.anthropic.sessions.live.LiveSessionService
import com.intellij.openapi.components.service
import com.intellij.openapi.fileChooser.FileChooser
import com.intellij.openapi.fileChooser.FileChooserDescriptorFactory
import com.intellij.openapi.options.Configurable
import com.intellij.openapi.options.ConfigurationException
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.TextFieldWithBrowseButton
import com.intellij.ui.components.JBLabel
import com.intellij.util.ui.FormBuilder
import java.nio.file.Files
import java.nio.file.InvalidPathException
import javax.swing.JComponent
import javax.swing.JPanel

/**
 * Settings → Tools → Claudia Settings → Project Account.
 */
class ClaudeProjectConfigurable(private val project: Project) : Configurable {
    private val settings = ClaudeProjectSettings.getInstance(project)
    private val directoryField = TextFieldWithBrowseButton()

    override fun getDisplayName() = "Project Account"

    override fun createComponent(): JComponent {
        directoryField.addActionListener {
            val descriptor = FileChooserDescriptorFactory.createSingleFolderDescriptor().withShowHiddenFiles(true)
            FileChooser.chooseFile(descriptor, project, null) { directoryField.text = it.path }
        }

        return FormBuilder.createFormBuilder()
            .addLabeledComponent("Claude config directory:", directoryField)
            .addComponentToRightColumn(
                JBLabel(
                    "<html>Used for sessions, memory, usage and new terminals. Empty: ${ClaudeProfile.default.configDir}<br>" +
                        "To add an account, choose a new directory, start a session from Claude Sessions and sign in.</html>"
                )
            )
            .addComponentFillVertically(JPanel(), 0)
            .panel
    }

    override fun isModified(): Boolean =
        directoryField.text.trim() != settings.configDirectory

    override fun apply() {
        val directory = directoryField.text.trim()
        val profile = try {
            ClaudeProfile.fromSetting(directory)
        } catch (_: InvalidPathException) {
            throw ConfigurationException("Invalid directory: $directory")
        }
        if (profile != null && !Files.isDirectory(profile.configDir)) {
            throw ConfigurationException("Directory does not exist: ${profile.configDir}")
        }

        val directoryChanged = directory != settings.configDirectory
        settings.configDirectory = directory

        if (directoryChanged) {
            SessionService.getInstance(project).reload()
            MemoryService.getInstance(project).reload()
        }
        service<AnthropicUsageService>().sync()
        service<LiveSessionService>().refresh()
        updateUsageWidget(project)
    }

    override fun reset() {
        directoryField.text = settings.configDirectory
    }
}
