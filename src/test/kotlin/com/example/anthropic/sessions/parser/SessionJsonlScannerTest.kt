package com.example.anthropic.sessions.parser

import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class SessionJsonlScannerTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private fun parse(vararg lines: String) =
        SessionJsonlScanner.parseSessionFile(
            tmp.newFile("abc.jsonl").apply { writeText(lines.joinToString("\n")) }.toPath()
        )

    private val user =
        """{"isSidechain":false,"type":"user","message":{"role":"user","content":"Fix it"},"cwd":"/p","gitBranch":"main","timestamp":"2026-12-01T10:00:00Z"}"""

    @Test
    fun `reads ai title and keeps the latest one`() {
        val entry = parse(
            user,
            """{"type":"ai-title","aiTitle":"First","sessionId":"abc"}""",
            """{"type":"ai-title","aiTitle":"Second","sessionId":"abc"}"""
        )
        assertEquals("Second", entry?.displayTitle)
    }

    @Test
    fun `custom title wins over a later ai title`() {
        val entry = parse(
            """{"type":"custom-title","customTitle":"Mine","sessionId":"abc"}""",
            user,
            """{"type":"ai-title","aiTitle":"Generated","sessionId":"abc"}"""
        )
        assertEquals("Mine", entry?.displayTitle)
    }

    @Test
    fun `null metadata does not drop the session`() {
        val entry = parse(
            """{"isSidechain":null,"type":"user","message":{"role":"user","content":"Hello"},"cwd":null,"gitBranch":null}"""
        )
        assertNotNull(entry)
        assertEquals("Hello", entry.displayTitle)
    }

    @Test
    fun `meta messages are not used as the first prompt`() {
        val entry = parse(
            """{"type":"user","isMeta":true,"message":{"role":"user","content":"Injected"},"cwd":"/p"}""",
            user
        )
        assertEquals("Fix it", entry?.firstPrompt)
    }

    @Test
    fun `reads cost and pull request`() {
        val entry = parse(
            user,
            """{"type":"cost-state","totalCostUSD":1.5,"totalLinesAdded":10,"totalLinesRemoved":2}""",
            """{"type":"cost-state","totalCostUSD":2.25,"totalLinesAdded":12,"totalLinesRemoved":3}""",
            """{"type":"pr-link","prNumber":8,"prUrl":"https://github.com/o/r/pull/8"}""",
            """{"type":"pr-link","prNumber":9,"prUrl":"file:///etc/passwd"}"""
        )
        assertEquals(2.25, entry?.costUsd)
        assertEquals(12, entry?.linesAdded)
        assertEquals(3, entry?.linesRemoved)
        assertEquals("https://github.com/o/r/pull/8", entry?.pullRequest?.url)
    }
}
