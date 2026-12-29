package com.example.anthropic.sessions.live

import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LiveSessionTest {
    @Test
    fun `reads statuses`() {
        val sessions = LiveSession.parse(
            """[
              {"pid":1,"cwd":"/p","kind":"interactive","startedAt":5,"sessionId":"a","name":"A","status":"busy"},
              {"pid":2,"cwd":"/p","kind":"interactive","startedAt":5,"sessionId":"b","status":"waiting","waitingFor":"permission prompt"},
              {"id":"c1","cwd":"/p/.claude/worktrees/x","kind":"background","startedAt":5,"sessionId":"c","status":"idle","state":"blocked"},
              {"id":"d1","cwd":"/p2","kind":"background","startedAt":5,"state":"done"},
              {"id":"e1","cwd":"/p","kind":"background","startedAt":5,"state":"something new"},
              {"id":"no-cwd"}, 7
            ]"""
        )
        assertEquals(
            listOf(LiveStatus.WORKING, LiveStatus.WAITING, LiveStatus.WAITING, LiveStatus.DONE, LiveStatus.IDLE),
            sessions.map { it.status }
        )
        assertEquals("permission prompt", sessions[1].waitingFor)
        assertEquals(listOf(true, true, true, false, false), sessions.map { it.isActive })
        assertTrue(sessions[2].belongsTo("/p"))
        assertFalse(sessions[3].belongsTo("/p"))
    }

    @Test
    fun `reports only new attention and ended work`() {
        fun session(id: String, status: LiveStatus) = LiveSession(id, id, id, "/p", 0, status, null, true)
        val changes = LiveSessionChanges()
        fun update(vararg sessions: LiveSession) = changes.update(sessions.toList()).map { it.sessionId }

        assertEquals(emptyList(), update(session("a", LiveStatus.WAITING), session("b", LiveStatus.WORKING)))
        assertEquals(emptyList(), update(session("a", LiveStatus.WAITING), session("b", LiveStatus.WORKING)))
        assertEquals(listOf("b"), update(session("a", LiveStatus.WORKING), session("b", LiveStatus.DONE)))
        assertEquals(listOf("a"), update(session("a", LiveStatus.WAITING), session("b", LiveStatus.DONE)))
        assertEquals(emptyList(), update(session("a", LiveStatus.IDLE), session("old", LiveStatus.DONE)))
    }
}
