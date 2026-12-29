package com.example.anthropic

import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.assertEquals

class ClaudePathsTest {
    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun `config dir falls back to home only when the variable is not set`() {
        assertEquals(Path.of("/home/me/.claude"), ClaudePaths.resolveConfigDir(null, "/home/me"))
        assertEquals(Path.of("/home/me/.claude"), ClaudePaths.resolveConfigDir(" ", "/home/me"))
        assertEquals(Path.of("/x/work"), ClaudePaths.resolveConfigDir("/x/work", "/home/me"))
    }

    @Test
    fun `custom profile has its own keychain entry`() {
        assertEquals("Claude Code-credentials", ClaudePaths.keychainService(null))
        // printf %s /home/me/.claude-work | shasum -a 256
        assertEquals("Claude Code-credentials-95e632f0", ClaudePaths.keychainService("/home/me/.claude-work"))
    }

    @Test
    fun `every non alphanumeric character is encoded`() {
        assertEquals("-Users-me--config-my-app-x", ClaudePaths.encodeProjectPath("/Users/me/.config/my.app_x"))
        assertEquals("E--laragon-www", ClaudePaths.encodeProjectPath("E:/laragon/www"))
    }

    @Test
    fun `long names are found by prefix`() {
        val projects = tmp.root.toPath()
        val path = "/" + "a".repeat(250)
        val dir = Files.createDirectory(projects.resolve("-" + "a".repeat(199) + "-1x2y3z"))
        assertEquals(dir, ClaudePaths.findProjectDir(projects, path))
    }

    @Test
    fun `symlinked project resolves to the real directory`() {
        val root = tmp.root.toPath().toRealPath()
        val real = Files.createDirectory(root.resolve("real"))
        val link = Files.createSymbolicLink(root.resolve("link"), real)
        val projects = Files.createDirectory(root.resolve("projects"))
        val dir = Files.createDirectory(projects.resolve(ClaudePaths.encodeProjectPath(real.toString())))
        assertEquals(dir, ClaudePaths.findProjectDir(projects, link.toString()))
    }
}
