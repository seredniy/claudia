package com.example.anthropic.tasks

import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class BackgroundTaskTest {
    @Test
    fun `builds arguments`() {
        assertEquals(listOf("--bg", "--", "-x"), BackgroundTask("-x", false, TaskPermissionMode.DEFAULT).arguments)
        assertEquals(
            listOf("--worktree", "--bg", "--permission-mode", "acceptEdits", "--", "do"),
            BackgroundTask("do", true, TaskPermissionMode.ACCEPT_EDITS).arguments
        )
    }

    @Test
    fun `reads the id of the started session`() {
        assertEquals("c9b054b8", BackgroundTask.startedId("Starting background service…\nbackgrounded · c9b054b8 · name\n  claude agents"))
        assertNull(BackgroundTask.startedId("something else"))
    }

    @Test
    fun `drafts the prompt`() {
        assertEquals("\n\n@src/A.kt#L3-7", BackgroundTask.draft("src/A.kt", 3..7, null))
        assertEquals("TODO: cache it\n\n@src/A.php#L3", BackgroundTask.draft("src/A.php", 3..3, "  /* TODO: cache it */"))
        assertEquals("\n\n@src/A.kt#L3", BackgroundTask.draft("src/A.kt", 3..3, "val todoList = 1"))
    }
}
