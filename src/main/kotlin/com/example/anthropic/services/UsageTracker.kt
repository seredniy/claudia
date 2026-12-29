package com.example.anthropic.services

import com.example.anthropic.ClaudeProfile
import com.example.anthropic.cli.ClaudeCli
import com.example.anthropic.cli.ClaudeCliException
import com.example.anthropic.settings.AnthropicSettingsState
import com.example.anthropic.usage.UsageData
import com.example.anthropic.usage.UsageOutputParser
import com.intellij.openapi.diagnostic.logger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.nio.file.Path
import java.time.Duration
import java.time.Instant

/** Last known usage of a profile. Both fields are null until the first answer. */
data class UsageStatus(val data: UsageData? = null, val error: String? = null)

/**
 * Asks Claude Code for the plan limits. The plugin itself never touches the account credentials.
 */
internal object UsageReader {
    private const val NO_LIMITS =
        "Claude Code reported no plan limits. They are available when it is signed in with a Claude subscription."

    // Safe mode skips hooks, plugins and MCP servers of the user.
    private val arguments = listOf("-p", "/usage", "--safe-mode", "--no-session-persistence", "--output-format", "json")

    fun read(cli: ClaudeCli, profile: ClaudeProfile, directory: Path): UsageData {
        val output = try {
            cli.run(profile, arguments, directory)
        } catch (e: ClaudeCliException) {
            if ("unknown option" !in e.message.orEmpty()) throw e
            cli.run(profile, arguments - "--safe-mode" + "--strict-mcp-config", directory)
        }
        return UsageOutputParser.parse(output, Instant.now()) ?: throw ClaudeCliException(NO_LIMITS)
    }
}

/**
 * Periodically reads the usage of one profile.
 */
internal class UsageTracker(
    private val profile: ClaudeProfile,
    private val scope: CoroutineScope,
    private val settings: AnthropicSettingsState,
    private val onChange: () -> Unit,
    private val onThreshold: (UsageData) -> Unit,
    private val read: () -> UsageData = { UsageReader.read(ClaudeCli.instance, profile, ClaudeCli.scratchDirectory) }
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
        job?.cancel()
    }

    fun refresh() {
        scope.launch { fetch() }
    }

    internal suspend fun fetch() = fetchLock.withLock {
        try {
            val data = read()
            consecutiveErrors = 0
            log.info("Usage of ${profile.configDir}: 5h=${data.fiveHour?.utilization}% 7d=${data.sevenDay?.utilization}%")
            update(UsageStatus(data = data))
            val session = data.fiveHour?.utilization ?: 0.0
            if (thresholdTracker.crossed(session, settings.notifyAtPercentage) && settings.showNotifications) {
                onThreshold(data)
            }
        } catch (e: ClaudeCliException) {
            consecutiveErrors++
            log.info("No usage of ${profile.configDir}, next try in ${retryDelaySeconds(consecutiveErrors)}s: ${e.message}")
            // A short failure should not hide the last known usage, the tooltip shows its age.
            val last = status.data?.takeIf { Duration.between(it.lastUpdated, Instant.now()) < MAX_AGE }
            update(if (last != null) UsageStatus(data = last) else UsageStatus(error = e.message))
        }
    }

    private fun update(newStatus: UsageStatus) {
        status = newStatus
        onChange()
    }

    companion object {
        private val MAX_AGE = Duration.ofHours(1)

        // Retry intervals in seconds: 1m, 2m, 5m, 10m (then stays at 10m).
        private val RETRY_INTERVALS = listOf(60L, 120L, 300L, 600L)

        // The limits are rate limited on the server, more frequent requests are rejected.
        const val MIN_REFRESH_INTERVAL_MINUTES = 10

        fun retryDelaySeconds(consecutiveErrors: Int): Long =
            RETRY_INTERVALS[(consecutiveErrors - 1).coerceIn(0, RETRY_INTERVALS.lastIndex)]

        fun refreshDelaySeconds(intervalMinutes: Int): Long =
            intervalMinutes.coerceAtLeast(MIN_REFRESH_INTERVAL_MINUTES) * 60L
    }
}
