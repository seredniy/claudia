package com.example.anthropic.sessions.ui

import com.example.anthropic.sessions.live.LiveSession
import com.example.anthropic.sessions.live.LiveStatus
import com.example.anthropic.sessions.model.PullRequest
import com.example.anthropic.sessions.model.SessionEntry
import com.example.anthropic.sessions.model.SessionListItem
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import kotlin.test.assertEquals

class SessionListBuilderTest {
    private val today = LocalDate.of(2026, 12, 31)

    private fun saved(id: String, daysAgo: Long, branch: String = "main") = SessionEntry(
        id, "Title $id", "prompt", 1, "", today.minusDays(daysAgo).atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant().toString(),
        branch, "/p", false, "/f", pullRequest = PullRequest(daysAgo.toInt() + 100, "https://x")
    )

    private fun live(id: String, status: LiveStatus, backgroundId: String? = null, running: Boolean = true) =
        LiveSession(id, backgroundId, "Live $id", "/p", 1, status, null, running)

    private fun build(saved: List<SessionEntry>, live: List<LiveSession>, query: String = "", branch: String? = null) =
        SessionListBuilder.build(saved, live, query, branch, today).map {
            when (it) {
                is SessionListItem.Header -> "[${it.title}]"
                is SessionListItem.Session -> it.entry.sessionId + (it.live?.let { live -> ":${live.status}" } ?: "")
            }
        }

    @Test
    fun `active sessions go first and are not repeated`() {
        assertEquals(
            listOf("[Active]", "new:WAITING", "a:WORKING", "[Today]", "b:DONE", "[Yesterday]", "c", "[This Week]", "d", "[Older]", "e"),
            build(
                listOf(saved("a", 0), saved("b", 0), saved("c", 1), saved("d", 2), saved("e", 9)),
                listOf(live("a", LiveStatus.WORKING), live("b", LiveStatus.DONE, "b1"), live("new", LiveStatus.WAITING))
            )
        )
    }

    @Test
    fun `filters by text and branch`() {
        val sessions = listOf(saved("a", 0), saved("b", 9, "feature"))
        assertEquals(listOf("[Older]", "b"), build(sessions, emptyList(), "PR #109"))
        assertEquals(listOf("[Older]", "b"), build(sessions, listOf(live("n", LiveStatus.WORKING)), branch = "feature"))
        assertEquals(listOf("[Active]", "n:WORKING"), build(sessions, listOf(live("n", LiveStatus.WORKING)), "live n"))
        assertEquals(emptyList(), build(sessions, emptyList(), "nothing"))
    }
}
