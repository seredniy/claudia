package com.example.anthropic.cli

import com.example.anthropic.ClaudeProfile
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import kotlin.test.assertEquals

class ClaudeCliTest {
    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun `environment selects the profile`() {
        val parent = mapOf("PATH" to "/bin", "CLAUDECODE" to "1", "CLAUDE_CONFIG_DIR" to "/other")
        assertEquals(mapOf("PATH" to "/bin"), ClaudeCli.environment(parent, ClaudeProfile(null)))
        assertEquals(
            mapOf("PATH" to "/bin", "CLAUDE_CONFIG_DIR" to "/work"),
            ClaudeCli.environment(parent, ClaudeProfile("/work"))
        )
    }

    @Test
    fun `finds the executable in path before the default location`() {
        val home = tmp.newFolder("home")
        fun install(directory: File) = directory.apply { mkdirs() }.resolve("claude").apply {
            writeText("")
            setExecutable(true)
        }.toPath()

        val default = install(home.resolve(".local/bin"))
        assertEquals(default, ClaudeCli.find("/no/such/dir", home.path, isWindows = false))
        val inPath = install(tmp.root.resolve("bin"))
        assertEquals(inPath, ClaudeCli.find("/no${File.pathSeparator}${inPath.parent}", home.path, isWindows = false))
    }
}
