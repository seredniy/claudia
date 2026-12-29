package com.example.anthropic.usage

import org.junit.Test
import java.time.Duration
import java.time.Instant
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class UsageDataTest {
    private val now = Instant.parse("2026-12-29T12:00:00Z")

    @Test
    fun `should calculate time progress of the window`() {
        assertEquals(60.0, UsageWindow(0.0, now.plus(Duration.ofHours(2)), Duration.ofHours(5)).timeProgress(now)!!, 0.1)
        assertEquals(57.14, UsageWindow(0.0, now.plus(Duration.ofDays(3)), Duration.ofDays(7)).timeProgress(now)!!, 0.1)
        assertNull(UsageWindow(0.0, null, Duration.ofHours(5)).timeProgress(now))
    }

    @Test
    fun `reads json output`() {
        val data = assertNotNull(
            UsageOutputParser.parse(
                """{"is_error":false,"result":"You are using your subscription\n\nCurrent session: 7% used · 3h 26m of 5h · resets Dec 29 at 5:10pm (Europe/Warsaw)\nCurrent week (all models): 17.5% used · day 3 of 7 · resets Jan 2, 2027 at 1pm (Europe/Warsaw)\nCurrent week (Fable): 40% used · resets Jan 2 at 1pm (Europe/Warsaw)\n\nLast 24h\n  76%  Run fewer sessions"}""",
                now
            )
        )
        assertEquals(UsageWindow(7.0, Instant.parse("2026-12-29T16:10:00Z"), Duration.ofHours(5)), data.fiveHour)
        val week = Instant.parse("2027-01-02T12:00:00Z")
        assertEquals(UsageWindow(17.5, week, Duration.ofDays(7)), data.sevenDay)
        assertNull(data.sevenDayModel)
        assertEquals(mapOf("Fable" to UsageWindow(40.0, week, Duration.ofDays(7))), data.models)
    }

    @Test
    fun `reads other known wordings`() {
        val data = assertNotNull(
            UsageOutputParser.parse(
                "\u001B[1mSession:\u001B[0m 50% used • resets at Dec 29 at 3pm (UTC)\nWeekly (all models): 8% used\n", now
            )
        )
        assertEquals(Instant.parse("2026-12-29T15:00:00Z"), data.fiveHour?.resetsAt)
        assertEquals(8.0, data.sevenDay?.utilization)
        assertNull(data.sevenDay?.resetsAt)
    }

    @Test
    fun `unknown reset time keeps the percentage`() {
        val data = UsageOutputParser.parse("Current session: 38% used · resets whenever it likes", now)
        assertEquals(38.0, data?.fiveHour?.utilization)
        assertNull(data?.fiveHour?.resetsAt)
    }

    @Test
    fun `tightest model stands for the week when there is no common limit`() {
        val data = UsageOutputParser.parse("Current week (Opus): 12% used\nCurrent week (Fable): 30% used", now)
        assertNull(data?.fiveHour)
        assertEquals(30.0, data?.sevenDay?.utilization)
        assertEquals("Fable", data?.sevenDayModel)
    }

    @Test
    fun `no limits when signed out`() {
        assertNull(UsageOutputParser.parse("""{"result":"Estimated cost:        ${'$'}0.0000\nUsage: 0 input"}""", now))
        assertNull(UsageOutputParser.parse("", now))
    }
}
