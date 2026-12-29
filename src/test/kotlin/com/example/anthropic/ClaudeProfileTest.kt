package com.example.anthropic

import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.assertEquals

class ClaudeProfileTest {
    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun `directory setting is normalized`() {
        assertEquals(null, ClaudeProfile.fromSetting("  ", "/home/me"))
        assertEquals(ClaudeProfile("/home/me/.claude-work"), ClaudeProfile.fromSetting("~/.claude-work/", "/home/me"))
        assertEquals(Path.of("/home/me/.claude-work"), ClaudeProfile("/home/me/.claude-work").configDir)
    }

    @Test
    fun `default directory means the default profile`() {
        assertEquals(ClaudeProfile(null), ClaudeProfile.fromSetting("~/.claude", "/home/me"))
    }

    @Test
    fun `custom profile has its own keychain entry`() {
        assertEquals("Claude Code-credentials", ClaudeProfile(null).keychainService)
        // printf %s /home/me/.claude-work | shasum -a 256
        assertEquals("Claude Code-credentials-95e632f0", ClaudeProfile("/home/me/.claude-work").keychainService)
    }

    @Test
    fun `every non alphanumeric character is encoded`() {
        assertEquals("-Users-me--config-my-app-x", ClaudeProfile.encodeProjectPath("/Users/me/.config/my.app_x"))
        assertEquals("E--laragon-www", ClaudeProfile.encodeProjectPath("E:/laragon/www"))
    }

    @Test
    fun `long names are found by prefix`() {
        val projects = tmp.root.toPath()
        val path = "/" + "a".repeat(250)
        val dir = Files.createDirectory(projects.resolve("-" + "a".repeat(199) + "-1x2y3z"))
        assertEquals(dir, ClaudeProfile.findProjectDir(projects, path))
    }

    @Test
    fun `symlinked project resolves to the real directory`() {
        val root = tmp.root.toPath().toRealPath()
        val real = Files.createDirectory(root.resolve("real"))
        val link = Files.createSymbolicLink(root.resolve("link"), real)
        val projects = Files.createDirectory(root.resolve("projects"))
        val dir = Files.createDirectory(projects.resolve(ClaudeProfile.encodeProjectPath(real.toString())))
        assertEquals(dir, ClaudeProfile.findProjectDir(projects, link.toString()))
    }
}
