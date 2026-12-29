package com.example.anthropic.services

import com.example.anthropic.ClaudeProfile
import com.example.anthropic.cli.ClaudeCli
import com.example.anthropic.cli.ClaudeCliException
import com.example.anthropic.settings.AnthropicSettingsState
import com.example.anthropic.usage.UsageData
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Test
import java.nio.file.Path
import java.time.Duration
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class UsageTrackerTest {
    private val profile = ClaudeProfile("/work")
    private var answer: () -> String = { "Current session: 93% used" }
    private val calls = mutableListOf<List<String>>()
    private val warnings = mutableListOf<UsageData>()
    private var age = Duration.ZERO
    private val cli = ClaudeCli { p, arguments, _ ->
        assertEquals(profile, p)
        calls += arguments
        answer()
    }
    private val tracker = UsageTracker(
        profile, CoroutineScope(Dispatchers.IO), AnthropicSettingsState(), {}, { warnings += it },
        { UsageReader.read(cli, profile, Path.of("/")).let { it.copy(lastUpdated = it.lastUpdated.minus(age)) } }
    )

    @Test
    fun `warns once`() = runBlocking {
        tracker.fetch()
        tracker.fetch()
        assertEquals(93.0, tracker.status.data?.fiveHour?.utilization)
        assertEquals(1, warnings.size)
    }

    @Test
    fun `short failure keeps the last usage`() = runBlocking {
        tracker.fetch()
        answer = { throw ClaudeCliException("timeout") }
        tracker.fetch()
        assertNotNull(tracker.status.data)
        assertNull(tracker.status.error)
    }

    @Test
    fun `old usage gives way to the error`() = runBlocking {
        age = Duration.ofHours(2)
        tracker.fetch()
        answer = { "Estimated cost: 0" }
        tracker.fetch()
        assertNull(tracker.status.data)
        assertNotNull(tracker.status.error)
        Unit
    }

    @Test
    fun `works with versions without safe mode`() = runBlocking {
        answer = {
            if ("--safe-mode" in calls.last()) throw ClaudeCliException("error: unknown option '--safe-mode'")
            "Current session: 5% used"
        }
        tracker.fetch()
        assertEquals(5.0, tracker.status.data?.fiveHour?.utilization)
        assertEquals(2, calls.size)
    }
}
