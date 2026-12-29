package com.example.anthropic.sessions.live

import com.example.anthropic.ClaudeProfile
import com.example.anthropic.cli.ClaudeCli
import com.example.anthropic.cli.ClaudeCliException
import com.example.anthropic.sessions.SessionService
import com.example.anthropic.settings.AnthropicSettingsState
import com.example.anthropic.settings.ClaudeProjectSettings
import com.google.gson.JsonParseException
import com.intellij.notification.NotificationAction
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.ProjectManager
import com.intellij.openapi.util.text.StringUtil
import com.intellij.openapi.wm.ToolWindowManager
import com.intellij.util.messages.Topic
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap

/**
 * Watches running Claude Code sessions with `claude agents --json`, the documented way to read their state.
 */
@Service(Service.Level.APP)
class LiveSessionService : Disposable {
    private val log = logger<LiveSessionService>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val settings = service<AnthropicSettingsState>()
    private val sessions = ConcurrentHashMap<ClaudeProfile, List<LiveSession>>()
    private val changes = HashMap<ClaudeProfile, LiveSessionChanges>()
    private val wakeUp = Channel<Unit>(Channel.CONFLATED)
    private var job: Job? = null

    @Synchronized
    fun start() {
        // Tests must not run the real Claude Code.
        if (job != null || ApplicationManager.getApplication().isUnitTestMode) return
        job = scope.launch {
            while (isActive) {
                val delayMs = if (settings.enableSessionBrowser) poll() else IDLE_INTERVAL_MS
                withTimeoutOrNull(delayMs) { wakeUp.receive() }
            }
        }
    }

    /** Check now, e.g. after a session was started or stopped. */
    fun refresh() {
        wakeUp.trySend(Unit)
    }

    fun getSessions(project: Project): List<LiveSession> {
        val path = project.basePath ?: return emptyList()
        return sessions[ClaudeProjectSettings.getInstance(project).profile].orEmpty().filter { it.belongsTo(path) }
    }

    /** Returns the pause before the next check. */
    private fun poll(): Long {
        val projects = ProjectManager.getInstance().openProjects
            .filter { !it.isDisposed && it.basePath != null }
            .groupBy { ClaudeProjectSettings.getInstance(it).profile }
        sessions.keys.retainAll(projects.keys)
        changes.keys.retainAll(projects.keys)

        var failed = false
        for ((profile, profileProjects) in projects) {
            val current = try {
                LiveSession.parse(ClaudeCli.instance.run(profile, ARGUMENTS, ClaudeCli.scratchDirectory))
                    .filterNot { it.belongsTo(ClaudeCli.scratchDirectory.toString()) }
            } catch (e: ClaudeCliException) {
                log.info("Cannot list sessions of ${profile.configDir}: ${e.message}")
                failed = true
                continue
            } catch (e: JsonParseException) {
                log.info("Unexpected list of sessions of ${profile.configDir}: ${e.message}")
                failed = true
                continue
            }

            val changed = changes.getOrPut(profile) { LiveSessionChanges() }.update(current)
            if (sessions.put(profile, current) != current) publishChange()
            if (settings.notifySessions) {
                for (session in changed) {
                    profileProjects.firstOrNull { session.belongsTo(it.basePath!!) }?.let { notify(it, session) }
                }
            }
        }
        return when {
            failed -> FAILURE_INTERVAL_MS
            sessions.values.any { list -> list.any { it.isActive } } -> ACTIVE_INTERVAL_MS
            else -> IDLE_INTERVAL_MS
        }
    }

    private fun publishChange() {
        ApplicationManager.getApplication().messageBus.syncPublisher(TOPIC).onLiveSessionsChanged()
    }

    private fun notify(project: Project, session: LiveSession) {
        ApplicationManager.getApplication().invokeLater({
            // The user is probably looking at the question already.
            val isTerminalFocused = ToolWindowManager.getInstance(project).activeToolWindowId == "Terminal" &&
                ApplicationManager.getApplication().isActive
            if (session.backgroundId == null && isTerminalFocused) return@invokeLater

            val name = StringUtil.escapeXmlEntities(session.name ?: "Claude session")
            val (text, type) = when (session.status) {
                LiveStatus.WAITING -> "Needs your input" to NotificationType.WARNING
                LiveStatus.FAILED -> "Failed" to NotificationType.ERROR
                else -> "Finished" to NotificationType.INFORMATION
            }
            val details = session.waitingFor?.let { ": ${StringUtil.escapeXmlEntities(it)}" }.orEmpty()
            val notification = NotificationGroupManager.getInstance().getNotificationGroup("Claude Sessions")
                .createNotification(name, text + details, type)
            val backgroundId = session.backgroundId
            notification.addAction(
                if (backgroundId != null) {
                    NotificationAction.createSimpleExpiring("Open in terminal") {
                        SessionService.getInstance(project).attach(backgroundId)
                    }
                } else {
                    NotificationAction.createSimpleExpiring("Show sessions") {
                        ToolWindowManager.getInstance(project).getToolWindow("Claude Sessions")?.activate(null)
                    }
                }
            )
            notification.notify(project)
        }, project.disposed)
    }

    override fun dispose() {
        scope.cancel()
    }

    companion object {
        private val ARGUMENTS = listOf("agents", "--json", "--all")
        private const val ACTIVE_INTERVAL_MS = 5_000L
        private const val IDLE_INTERVAL_MS = 15_000L
        private const val FAILURE_INTERVAL_MS = 300_000L

        val TOPIC: Topic<LiveSessionListener> = Topic.create("Claude Live Sessions", LiveSessionListener::class.java)
    }
}

fun interface LiveSessionListener {
    fun onLiveSessionsChanged()
}
