package com.example.anthropic.services

import com.example.anthropic.api.AnthropicApiService
import com.example.anthropic.api.models.UsageData
import com.example.anthropic.settings.AnthropicSettingsState
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import java.net.InetAddress
import java.net.InetSocketAddress
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class UsageTrackerTest {
    private lateinit var server: HttpServer
    private var code = 200
    private var requests = 0
    private var authorization: String? = null
    private val warnings = mutableListOf<UsageData>()

    @Before
    fun setUp() {
        server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0)
        server.createContext("/api/oauth/usage") { exchange ->
            requests++
            authorization = exchange.requestHeaders.getFirst("Authorization")
            val body = if (code == 200) {
                """{"five_hour":{"utilization":93.0,"resets_at":"2026-12-29T18:00:00.123456+00:00"},
                    "seven_day":{"utilization":12.0,"resets_at":null},"seven_day_opus":null,
                    "extra_usage":{"is_enabled":false,"utilization":null}}"""
            } else {
                """{"error":"no"}"""
            }.toByteArray()
            exchange.sendResponseHeaders(code, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.start()
    }

    @After
    fun tearDown() = server.stop(0)

    private fun tracker(token: String?) = UsageTracker(
        ClaudeAccount.Token(token), CoroutineScope(Dispatchers.IO), AnthropicSettingsState(), {}, { warnings += it },
        AnthropicApiService("http://127.0.0.1:${server.address.port}")
    )

    @Test
    fun `reads usage and warns once`() = runBlocking {
        val tracker = tracker("project-token")
        tracker.fetch()
        tracker.fetch()

        val data = assertNotNull(tracker.status.data)
        assertEquals("Bearer project-token", authorization)
        assertEquals(93.0, data.fiveHourUtilization)
        assertNotNull(data.fiveHourResetsAt)
        assertNull(data.sevenDayResetsAt)
        assertEquals(1, warnings.size)
    }

    @Test
    fun `rate limit keeps the last usage and is not retried at once`() = runBlocking {
        val tracker = tracker("t")
        tracker.fetch()
        code = 429
        tracker.fetch()
        assertNotNull(tracker.status.data)
        assertEquals(2, requests)
    }

    @Test
    fun `rejected token is reported`() = runBlocking {
        val tracker = tracker("t")
        tracker.fetch()
        code = 401
        tracker.fetch()
        assertNull(tracker.status.data)
        assertNotNull(tracker.status.error)
        Unit
    }

    @Test
    fun `missing token is reported without a request`() = runBlocking {
        val tracker = tracker(null)
        tracker.fetch()
        assertNotNull(tracker.status.error)
        assertEquals(0, requests)
    }
}
