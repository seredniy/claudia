package com.example.anthropic.services

import com.example.anthropic.api.AnthropicApiService
import com.example.anthropic.api.ClaudeApiException
import com.example.anthropic.api.models.UsageData
import com.example.anthropic.settings.AnthropicSettingsState
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.Disposable
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.options.ShowSettingsUtil
import com.intellij.openapi.project.Project
import com.intellij.openapi.startup.ProjectActivity
import com.intellij.util.messages.Topic
import kotlinx.coroutines.*
import java.io.IOException

@Service(Service.Level.APP)
class AnthropicUsageService : Disposable {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var refreshJob: Job? = null
    private val settings = service<AnthropicSettingsState>()
    private val apiService = AnthropicApiService()
    private val cache = UsageDataCache()
    private val log = logger<AnthropicUsageService>()

    private val thresholdTracker = UsageThresholdTracker()
    private var isInErrorState = false
    private var consecutiveErrors = 0

    companion object {
        val USAGE_TOPIC = Topic.create(
            "Anthropic Usage Updates",
            UsageUpdateListener::class.java
        )

        // Retry intervals in seconds: 1m, 2m, 5m, 10m (then stays at 10m).
        private val RETRY_INTERVALS = listOf(60L, 120L, 300L, 600L)

        // The usage endpoint is rate limited, more frequent requests end up with 429.
        const val MIN_REFRESH_INTERVAL_MINUTES = 10

        internal fun retryDelaySeconds(consecutiveErrors: Int): Long =
            RETRY_INTERVALS[(consecutiveErrors - 1).coerceIn(0, RETRY_INTERVALS.lastIndex)]

        internal fun refreshDelaySeconds(intervalMinutes: Int): Long =
            intervalMinutes.coerceAtLeast(MIN_REFRESH_INTERVAL_MINUTES) * 60L
    }

    init {
        log.info("AnthropicUsageService initialized")
    }

    /**
     * Start periodic refresh. Does nothing if it is already running, e.g. when one more project is opened.
     */
    @Synchronized
    fun startTracking() {
        if (refreshJob?.isActive == true) return
        log.info("Starting usage tracking")

        refreshJob = scope.launch {
            while (isActive) {
                fetchAndPublishUsage()
                val delaySeconds = if (isInErrorState) {
                    retryDelaySeconds(consecutiveErrors)
                } else {
                    refreshDelaySeconds(settings.refreshIntervalMinutes)
                }
                delay(delaySeconds * 1000L)
            }
        }
    }

    /**
     * Initialize the API service.
     * Returns true if successfully initialized.
     */
    private fun initializeApiService(): Boolean {
        return if (settings.useManualToken) {
            val accessToken = settings.getSecureAccessToken()
            if (accessToken.isNullOrBlank()) {
                log.info("No manual access token configured")
                publishError("No access token configured.")
                return false
            }
            apiService.initializeWithToken(accessToken)
            true
        } else {
            val success = apiService.initializeWithAutoDiscovery()
            if (!success) {
                log.info("OAuth auto-discovery failed, no credentials found")
                publishError("No Claude Code credentials found. Please install Claude Code and sign in.")
            }
            success
        }
    }

    @Synchronized
    fun stopTracking() {
        log.info("Stopping usage tracking")
        refreshJob?.cancel()
        refreshJob = null
    }

    fun restartTracking() {
        log.info("Restarting usage tracking")
        stopTracking()
        startTracking()
    }

    private suspend fun fetchAndPublishUsage() {
        log.info("Fetching usage data")

        try {
            // Claude Code rotates the token, so read it again before every request.
            if (!initializeApiService()) {
                isInErrorState = true
                consecutiveErrors++
                return
            }

            val result = apiService.fetchCurrentUsage()

            result.onSuccess { usageData ->
                log.info("Successfully fetched usage data: 5h=${usageData.fiveHourUtilization}% 7d=${usageData.sevenDayUtilization}%")

                // Clear error state on success.
                if (isInErrorState) {
                    log.info("Recovered from error state")
                    isInErrorState = false
                    consecutiveErrors = 0
                }

                cache.update(usageData)
                publishUpdate(usageData)

                // Check if notification needed.
                if (thresholdTracker.crossed(usageData.fiveHourUtilization, settings.notifyAtPercentage) &&
                    settings.showNotifications) {
                    showUsageWarning(usageData)
                }
            }

            result.onFailure { error ->
                handleFetchError(error)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFetchError(e)
        }
    }

    private fun handleFetchError(error: Throwable) {
        val errorMessage = when (error) {
            is ClaudeApiException -> error.getUserMessage()
            else -> error.message ?: "Unknown error"
        }
        log.warn("Failed to fetch usage data: $errorMessage", error)

        // Track error state for retry logic. Rate limits go straight to the longest pause.
        val rateLimited = error is ClaudeApiException && error.isRateLimited
        isInErrorState = true
        consecutiveErrors = if (rateLimited) RETRY_INTERVALS.size else consecutiveErrors + 1
        log.info("Error state: will retry in ${retryDelaySeconds(consecutiveErrors)}s (attempt $consecutiveErrors)")

        // Temporary failures should not hide the last known usage, the tooltip shows its age.
        val temporary = rateLimited || error is IOException || (error is ClaudeApiException && error.isServerError)
        val cachedData = cache.get()
        if (temporary && cachedData != null) {
            log.info("Showing cached data from ${cachedData.formattedLastUpdate}")
            publishUpdate(cachedData)
        } else {
            publishError(errorMessage)
        }
    }

    private fun publishUpdate(data: UsageData) {
        ApplicationManager.getApplication().messageBus
            .syncPublisher(USAGE_TOPIC)
            .onUsageUpdated(data)
    }

    private fun publishError(error: String) {
        ApplicationManager.getApplication().messageBus
            .syncPublisher(USAGE_TOPIC)
            .onError(error)
    }

    private fun showUsageWarning(data: UsageData) {
        ApplicationManager.getApplication().invokeLater {
            val notification = NotificationGroupManager.getInstance()
                .getNotificationGroup("Anthropic Usage Alerts")
                .createNotification(
                    "Claude Usage Warning",
                    "5-hour limit: ${String.format("%.1f", data.fiveHourUtilization)}%",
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

    fun getCurrentUsage(): UsageData? = cache.get()

    fun forceRefresh() {
        scope.launch {
            fetchAndPublishUsage()
        }
    }

    /**
     * Check if OAuth credentials can be auto-discovered.
     */
    fun canAutoDiscoverCredentials(): Boolean {
        return apiService.canAutoDiscoverCredentials()
    }

    override fun dispose() {
        log.info("Disposing AnthropicUsageService")
        scope.cancel()
        apiService.dispose()
    }

    /**
     * Starts tracking when the first project opens.
     */
    class StartupActivity : ProjectActivity {
        override suspend fun execute(project: Project) {
            if (service<AnthropicSettingsState>().enableUsageBar) {
                service<AnthropicUsageService>().startTracking()
            }
        }
    }
}

interface UsageUpdateListener {
    fun onUsageUpdated(data: UsageData)
    fun onError(error: String)
}
