package com.example.anthropic.tasks

import com.example.anthropic.cli.ClaudeCli
import com.example.anthropic.cli.ClaudeCliException
import com.example.anthropic.sessions.SessionService
import com.example.anthropic.sessions.live.LiveSessionService
import com.example.anthropic.settings.ClaudeProjectSettings
import com.intellij.notification.NotificationAction
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.service
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.text.StringUtil
import java.nio.file.Path

/** Who confirms edits and commands of a background task. */
enum class TaskPermissionMode(val label: String, val value: String?) {
    DEFAULT("As configured in Claude Code", null),
    ACCEPT_EDITS("Accept edits, ask for the rest", "acceptEdits"),
    PLAN("Only make a plan", "plan");

    override fun toString() = label
}

data class BackgroundTask(val prompt: String, val useWorktree: Boolean, val permissionMode: TaskPermissionMode) {
    val arguments: List<String>
        get() = buildList {
            if (useWorktree) add("--worktree")
            add("--bg")
            permissionMode.value?.let { addAll(listOf("--permission-mode", it)) }
            // The prompt may start with a dash.
            add("--")
            add(prompt)
        }

    fun start(project: Project) {
        val directory = Path.of(project.basePath ?: return)
        ApplicationManager.getApplication().executeOnPooledThread {
            try {
                val output = ClaudeCli.instance.run(ClaudeProjectSettings.getInstance(project).profile, arguments, directory)
                service<LiveSessionService>().refresh()
                notifyStarted(project, startedId(output))
            } catch (e: ClaudeCliException) {
                notifyFailed(project, e.message.orEmpty())
            }
        }
    }

    private fun notifyStarted(project: Project, id: String?) {
        val notification = group().createNotification(
            "Task started in background", StringUtil.escapeXmlEntities(prompt.lineSequence().first().take(100)),
            NotificationType.INFORMATION
        )
        if (id != null) {
            notification.addAction(NotificationAction.createSimpleExpiring("Open in terminal") {
                SessionService.getInstance(project).attach(id)
            })
        }
        notification.notify(project)
    }

    private fun notifyFailed(project: Project, message: String) {
        val notTrusted = "not trusted" in message
        val text = if (notTrusted) {
            "Claude Code does not trust this project yet. Open it once, accept the prompt and try again."
        } else {
            message
        }
        val notification = group().createNotification(
            "Task was not started", StringUtil.escapeXmlEntities(text), NotificationType.ERROR
        )
        if (notTrusted) {
            notification.addAction(NotificationAction.createSimpleExpiring("Open Claude Code") {
                SessionService.getInstance(project).newSession()
            })
        }
        notification.notify(project)
    }

    private fun group() = NotificationGroupManager.getInstance().getNotificationGroup("Claude Sessions")

    companion object {
        /** Reads the id from "backgrounded · c9b054b8 · name". */
        internal fun startedId(output: String): String? = Regex("""backgrounded\W+([0-9a-f]{6,})\b""").find(output)?.groupValues?.get(1)

        /**
         * First draft of the prompt for the code the user points at.
         *
         * @param lines first and last selected line, 1-based
         * @param line text of the current line when nothing is selected
         */
        internal fun draft(relativePath: String, lines: IntRange?, line: String?): String {
            val reference = when {
                lines == null -> "@$relativePath"
                lines.first == lines.last -> "@$relativePath#L${lines.first}"
                else -> "@$relativePath#L${lines.first}-${lines.last}"
            }
            val todo = line?.let { Regex("""\b(?:TODO|FIXME)\b.*""").find(it) }?.value
                ?.removeSuffix("*/")?.removeSuffix("-->")?.trim()
            return if (todo != null) "$todo\n\n$reference" else "\n\n$reference"
        }
    }
}
