package com.example.anthropic.services

import com.example.anthropic.api.AnthropicApiService
import com.example.anthropic.api.ClaudeApiException
import com.example.anthropic.api.models.UsageData
import com.example.anthropic.settings.AnthropicSettingsState
import com.intellij.openapi.diagnostic.logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.IOException

/** Last known usage of an account. Both fields are null until the first response. */
data class UsageStatus(val data: UsageData? = null, val error: String? = null)

/**
 * Periodically fetches the usage of one account.
 */
internal class UsageTracker(
    private val account: ClaudeAccount,
    private val scope: CoroutineScope,
    private val settings: AnthropicSettingsState,
    private val onChange: () -> Unit,
    private val onThreshold: (UsageData) -> Unit,
    private val apiService: AnthropicApiService = AnthropicApiService()
) {
    private val log = logger<UsageTracker>()
    private val thresholdTracker = UsageThresholdTracker()
    private val fetchLock = Mutex()
    private var consecutiveErrors = 0
    private var job: Job? = null

    @Volatile
    var status = UsageStatus()
        private set

    fun start() {
        log.info("Starting usage tracking for $account")
        job = scope.launch {
            while (isActive) {
                fetch()
                val delaySeconds = if (consecutiveErrors > 0) {
                    retryDelaySeconds(consecutiveErrors)
                } else {
                    refreshDelaySeconds(settings.refreshIntervalMinutes)
                }
                delay(delaySeconds * 1000L)
            }
        }
    }

    fun stop() {
        log.info("Stopping usage tracking for $account")
        job?.cancel()
        apiService.dispose()
    }

    fun refresh() {
        scope.launch { fetch() }
    }

    internal suspend fun fetch() = fetchLock.withLock {
        try {
            val problem = account.authorize(apiService)
            if (problem != null) {
                log.info(problem)
                consecutiveErrors++
                update(UsageStatus(error = problem))
                return@withLock
            }
            apiService.fetchCurrentUsage().fold(::handleSuccess, ::handleError)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleError(e)
        }
    }

    private fun handleSuccess(data: UsageData) {
        log.info("Usage of $account: 5h=${data.fiveHourUtilization}% 7d=${data.sevenDayUtilization}%")
        consecutiveErrors = 0
        update(UsageStatus(data = data))

        if (thresholdTracker.crossed(data.fiveHourUtilization, settings.notifyAtPercentage) &&
            settings.showNotifications
        ) {
            onThreshold(data)
        }
    }

    private fun handleError(error: Throwable) {
        if (error is CancellationException) throw error
        val message = (error as? ClaudeApiException)?.getUserMessage() ?: error.message ?: "Unknown error"

        // Rate limits go straight to the longest pause.
        val rateLimited = error is ClaudeApiException && error.isRateLimited
        consecutiveErrors = if (rateLimited) RETRY_INTERVALS.size else consecutiveErrors + 1
        log.warn("Failed to fetch usage of $account, next try in ${retryDelaySeconds(consecutiveErrors)}s: $message", error)

        // Temporary failures should not hide the last known usage, the tooltip shows its age.
        val temporary = rateLimited || error is IOException || (error is ClaudeApiException && error.isServerError)
        val lastData = status.data
        update(if (temporary && lastData != null) UsageStatus(data = lastData) else UsageStatus(error = message))
    }

    private fun update(newStatus: UsageStatus) {
        status = newStatus
        onChange()
    }

    companion object {
        // Retry intervals in seconds: 1m, 2m, 5m, 10m (then stays at 10m).
        private val RETRY_INTERVALS = listOf(60L, 120L, 300L, 600L)

        // The usage endpoint is rate limited, more frequent requests end up with 429.
        const val MIN_REFRESH_INTERVAL_MINUTES = 10

        fun retryDelaySeconds(consecutiveErrors: Int): Long =
            RETRY_INTERVALS[(consecutiveErrors - 1).coerceIn(0, RETRY_INTERVALS.lastIndex)]

        fun refreshDelaySeconds(intervalMinutes: Int): Long =
            intervalMinutes.coerceAtLeast(MIN_REFRESH_INTERVAL_MINUTES) * 60L
    }
}
