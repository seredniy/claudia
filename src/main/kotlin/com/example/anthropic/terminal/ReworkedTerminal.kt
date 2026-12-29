package com.example.anthropic.terminal

import com.intellij.openapi.project.Project
import com.intellij.ui.content.Content
import java.lang.reflect.Method

/**
 * Reworked Terminal API (2025.3+). Called via reflection because the plugin also supports IDEs without it
 * and the API is still experimental. ReworkedTerminalTest checks the names against the SDK.
 */
internal class ReworkedTerminal private constructor(classLoader: ClassLoader) {
    private fun ClassLoader.type(name: String): Class<*> = Class.forName(name, false, this)

    private val manager = classLoader.type("$FRONTEND.toolwindow.TerminalToolWindowTabsManager")
    private val builder = classLoader.type("$FRONTEND.toolwindow.TerminalToolWindowTabBuilder")
    private val tab = classLoader.type("$FRONTEND.toolwindow.TerminalToolWindowTab")
    private val view = classLoader.type("$FRONTEND.view.TerminalView")
    private val textBuilder = classLoader.type("org.jetbrains.plugins.terminal.view.TerminalSendTextBuilder")

    private val getInstance: Method = manager.getMethod("getInstance", Project::class.java)
    private val getTabs: Method = manager.getMethod("getTabs")
    private val createTabBuilder: Method = manager.getMethod("createTabBuilder")
    private val workingDirectory: Method = builder.getMethod("workingDirectory", String::class.java)
    private val tabName: Method = builder.getMethod("tabName", String::class.java)
    private val createTab: Method = builder.getMethod("createTab")
    private val getView: Method = tab.getMethod("getView")
    private val getContent: Method = tab.getMethod("getContent")
    private val sendText: Method = view.getMethod("sendText", String::class.java)
    private val createSendTextBuilder: Method = view.getMethod("createSendTextBuilder")
    private val shouldExecute: Method = textBuilder.getMethod("shouldExecute")
    private val send: Method = textBuilder.getMethod("send", String::class.java)

    fun run(project: Project, command: String, directory: String?, name: String) {
        val newTab = createTabBuilder.invoke(getInstance.invoke(null, project))
        workingDirectory.invoke(newTab, directory)
        tabName.invoke(newTab, name)
        val text = createSendTextBuilder.invoke(getView.invoke(createTab.invoke(newTab)))
        shouldExecute.invoke(text)
        // The text is buffered until the shell starts.
        send.invoke(text, command)
    }

    fun sendToSelected(project: Project, text: String): Boolean =
        sendTo(tabs(project).firstOrNull { (getContent.invoke(it) as Content).isSelected }, text)

    fun sendToAny(project: Project, text: String): Boolean = sendTo(tabs(project).firstOrNull(), text)

    private fun tabs(project: Project): List<*> = getTabs.invoke(getInstance.invoke(null, project)) as List<*>

    private fun sendTo(target: Any?, text: String): Boolean {
        if (target == null) return false
        sendText.invoke(getView.invoke(target), text)
        return true
    }

    companion object {
        private const val FRONTEND = "com.intellij.terminal.frontend"

        /** Null when the IDE does not provide the API. */
        val instance: ReworkedTerminal? by lazy {
            try {
                ReworkedTerminal(ReworkedTerminal::class.java.classLoader)
            } catch (_: ReflectiveOperationException) {
                null
            } catch (_: LinkageError) {
                null
            }
        }
    }
}
