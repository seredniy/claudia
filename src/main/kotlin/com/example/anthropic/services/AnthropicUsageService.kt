package com.example.anthropic.services

import com.example.anthropic.ClaudeProfile
import com.example.anthropic.sessions.live.LiveSessionService
import com.example.anthropic.settings.AnthropicSettingsState
import com.example.anthropic.settings.ClaudeProjectSettings
import com.example.anthropic.usage.UsageData
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.Disposable
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.options.ShowSettingsUtil
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.ProjectCloseListener
import com.intellij.openapi.project.ProjectManager
import com.intellij.openapi.startup.ProjectActivity
import com.intellij.util.messages.Topic
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ConcurrentHashMap

/**
 * Tracks usage of every Claude profile used by the open projects.
 */
@Service(Service.Level.APP)
class AnthropicUsageService : Disposable {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val settings = service<AnthropicSettingsState>()
    private val syncLock = Mutex()
    private val trackers = ConcurrentHashMap<ClaudeProfile, UsageTracker>()
    private val profiles = ConcurrentHashMap<String, ClaudeProfile>()

    /**
     * Start and stop trackers to match the open projects and current settings.
     * Trackers of unchanged profiles keep running without extra requests.
     */
    fun sync() {
        // Tests must not run the real Claude Code.
        if (ApplicationManager.getApplication().isUnitTestMode) return
        scope.launch {
            syncLock.withLock {
                val current = if (settings.enableUsageBar) {
                    ProjectManager.getInstance().openProjects.filter { !it.isDisposed }.associate {
                        it.locationHash to ClaudeProjectSettings.getInstance(it).profile
                    }
                } else {
                    emptyMap()
                }

                profiles.keys.retainAll(current.keys)
                profiles.putAll(current)

                val used = current.values.toSet()
                (trackers.keys - used).forEach { trackers.remove(it)?.stop() }
                (used - trackers.keys).forEach { profile ->
                    val tracker = UsageTracker(profile, scope, settings, ::publishChange, ::showUsageWarning)
                    trackers[profile] = tracker
                    tracker.start()
                }
            }
            publishChange()
        }
    }

    fun getStatus(project: Project): UsageStatus = trackerOf(project)?.status ?: UsageStatus()

    fun forceRefresh(project: Project) {
        trackerOf(project)?.refresh()
    }

    private fun trackerOf(project: Project): UsageTracker? = profiles[project.locationHash]?.let { trackers[it] }

    private fun publishChange() {
        ApplicationManager.getApplication().messageBus.syncPublisher(USAGE_TOPIC).onUsageChanged()
    }

    private fun showUsageWarning(data: UsageData) {
        ApplicationManager.getApplication().invokeLater {
            val notification = NotificationGroupManager.getInstance()
                .getNotificationGroup("Anthropic Usage Alerts")
                .createNotification(
                    "Claude Usage Warning",
                    "5-hour limit: ${data.fiveHour?.utilization?.toInt() ?: 0}%",
                    NotificationType.WARNING
                )

            notification.addAction(object : AnAction("View Settings") {
                override fun actionPerformed(e: AnActionEvent) {
                    ShowSettingsUtil.getInstance()
                        .showSettingsDialog(e.project, "Claudia Settings")
                    notification.expire()
                }
            })

            notification.notify(null)
        }
    }

    override fun dispose() {
        scope.cancel()
    }

    class StartupActivity : ProjectActivity {
        override suspend fun execute(project: Project) {
            service<AnthropicSettingsState>().removeLegacyToken()
            service<AnthropicUsageService>().sync()
            service<LiveSessionService>().start()
        }
    }

    class CloseListener : ProjectCloseListener {
        override fun projectClosed(project: Project) {
            service<AnthropicUsageService>().sync()
        }
    }

    companion object {
        val USAGE_TOPIC: Topic<UsageUpdateListener> = Topic.create(
            "Anthropic Usage Updates",
            UsageUpdateListener::class.java
        )
    }
}

/** Something may have changed for any project, read the status with [AnthropicUsageService.getStatus]. */
fun interface UsageUpdateListener {
    fun onUsageChanged()
}
