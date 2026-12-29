package com.example.anthropic.terminal

import com.example.anthropic.ClaudeProfile
import com.example.anthropic.terminal.ClaudeCommand.Shell
import org.junit.Test
import kotlin.test.assertEquals

class ClaudeCommandTest {
    @Test
    fun `detects the shell`() {
        assertEquals(Shell.POSIX, ClaudeCommand.shellOf("/bin/zsh", isWindows = false))
        assertEquals(Shell.POSIX, ClaudeCommand.shellOf("", isWindows = false))
        assertEquals(Shell.POSIX, ClaudeCommand.shellOf("C:\\Program Files\\Git\\bin\\bash.exe", isWindows = true))
        assertEquals(Shell.POWERSHELL, ClaudeCommand.shellOf("C:\\x\\PowerShell.exe", isWindows = true))
        assertEquals(Shell.CMD, ClaudeCommand.shellOf("", isWindows = true))
    }

    @Test
    fun `keeps the inherited profile without an override`() {
        assertEquals("env -u CLAUDECODE claude", ClaudeCommand.build("claude", Shell.POSIX, null))
        assertEquals("set \"CLAUDECODE=\" && claude", ClaudeCommand.build("claude", Shell.CMD, null))
    }

    @Test
    fun `sets a custom profile`() {
        val profile = ClaudeProfile("/a b/it's")
        assertEquals(
            "env -u CLAUDECODE CLAUDE_CONFIG_DIR='/a b/it'\\''s' claude",
            ClaudeCommand.build("claude", Shell.POSIX, profile)
        )
        assertEquals(
            "Remove-Item Env:CLAUDECODE -ErrorAction SilentlyContinue; \$env:CLAUDE_CONFIG_DIR = '/a b/it''s'; claude",
            ClaudeCommand.build("claude", Shell.POWERSHELL, profile)
        )
    }

    @Test
    fun `default profile clears the inherited directory`() {
        assertEquals(
            "env -u CLAUDECODE -u CLAUDE_CONFIG_DIR claude",
            ClaudeCommand.build("claude", Shell.POSIX, ClaudeProfile(null))
        )
    }
}
